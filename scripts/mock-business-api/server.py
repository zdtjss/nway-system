#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""nway-system 联调用的模拟业务接口服务（ECCP 登录额外依赖 pymysql、redis）。

用途：
1. 提供 AI 意图识别后要调用的业务 REST 接口：POST 保存、GET 查询、GET 列表、PUT 更新、DELETE 删除；
2. 数据落在本地 SQLite，字段覆盖整数、小数、字符串、数组、对象、布尔、日期、日期时间、NULL；
3. /portal/user/login 按 eccp-portal2 LoginController#login 的逻辑校验账号密码：
   OAM 校验、MySQL 读取用户资料、Redis 写入 eccpToken；
4. eccp-portal2 其余接口转发至 https://tkegw-test.shinhoglobal.com/eccp-portal2/portal。

运行：
    python server.py --port 8085
    python server.py --port 8085 --reset          # 重建数据库并写入演示数据
    python server.py --help
"""

from __future__ import annotations

import argparse
import hashlib
import html
import json
import re
import secrets
import sys
import time
import traceback
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass, field
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Pattern, Tuple

import handlers
import store as db
from store import ApiError

MAX_BODY_BYTES = 2 * 1024 * 1024


@dataclass
class Context:
    method: str
    path: str
    query: Dict[str, str]
    body: Any
    headers: Dict[str, str]
    params: Dict[str, str]
    remote: str
    config: argparse.Namespace


@dataclass
class RawResponse:
    status: int
    content_type: str
    body: bytes
    cache_control: str = "public, max-age=300"


@dataclass
class Route:
    method: str
    pattern: Pattern[str]
    handler: Callable[[Context], Any]
    description: str
    catalog_path: str
    params: Tuple[str, ...] = field(default_factory=tuple)


def _route(method: str, pattern: str, handler: Callable[[Context], Any],
           description: str, catalog_path: str) -> Route:
    compiled = re.compile(pattern)
    params = tuple(compiled.groupindex.keys())
    return Route(method.upper(), compiled, handler, description, catalog_path, params)


ROUTES: List[Route] = [
    _route("GET", r"^/api/health$", handlers.health, "健康检查（含数据库统计、当前日期/时间）", "/api/health"),
    _route("GET", r"^/api/departments$", handlers.list_departments, "部门列表（整数/小数/日期时间）", "/api/departments"),

    _route("GET", r"^/api/employees$", handlers.list_employees, "员工列表：分页、关键词、部门、在职状态", "/api/employees"),
    _route("POST", r"^/api/employees$", handlers.create_employee, "新增员工（POST 保存）", "/api/employees"),
    _route("GET", r"^/api/employees/(?P<emp_id>[^/]+)$", handlers.get_employee, "员工详情（含技能数组、地址对象、近期考勤）", "/api/employees/{empId}"),
    _route("PUT", r"^/api/employees/(?P<emp_id>[^/]+)$", handlers.update_employee, "更新员工（PUT 局部更新）", "/api/employees/{empId}"),
    _route("DELETE", r"^/api/employees/(?P<emp_id>[^/]+)$", handlers.delete_employee, "删除员工（软删除，active=false）", "/api/employees/{empId}"),

    _route("GET", r"^/api/customers$", handlers.list_customers, "客户列表：分页、关键词、等级、启用状态", "/api/customers"),
    _route("POST", r"^/api/customers$", handlers.create_customer, "新增客户（POST 保存，自动生成客户编码）", "/api/customers"),
    _route("GET", r"^/api/customers/(?P<key>[^/]+)$", handlers.get_customer, "客户详情（支持 id / customerCode / name，含近期订单）", "/api/customers/{idOrCode}"),
    _route("PUT", r"^/api/customers/(?P<key>[^/]+)$", handlers.update_customer, "更新客户（PUT 局部更新）", "/api/customers/{idOrCode}"),
    _route("DELETE", r"^/api/customers/(?P<key>[^/]+)$", handlers.delete_customer, "删除客户（软删除）", "/api/customers/{idOrCode}"),

    _route("GET", r"^/api/orders$", handlers.list_orders, "订单列表：分页、状态、客户、日期区间、金额区间 + 汇总", "/api/orders"),
    _route("POST", r"^/api/orders$", handlers.create_order, "创建订单（items 数组，自动计算金额）", "/api/orders"),
    _route("GET", r"^/api/orders/(?P<order_no>[^/]+)$", handlers.get_order, "订单详情（含 items 数组与 payments 数组）", "/api/orders/{orderNo}"),
    _route("POST", r"^/api/orders/(?P<order_no>[^/]+)/submit$", handlers.submit_order, "提交订单：DRAFT → SUBMITTED", "/api/orders/{orderNo}/submit"),
    _route("POST", r"^/api/orders/(?P<order_no>[^/]+)/pay$", handlers.pay_order, "订单支付（支持分批，付清后状态变 PAID）", "/api/orders/{orderNo}/pay"),
    _route("DELETE", r"^/api/orders/(?P<order_no>[^/]+)$", handlers.delete_order, "删除订单（仅 DRAFT / CANCELLED）", "/api/orders/{orderNo}"),

    _route("GET", r"^/api/attendance$", handlers.list_attendance, "考勤列表：员工、月份/日期区间、状态 + 工时汇总", "/api/attendance"),
    _route("POST", r"^/api/attendance$", handlers.create_attendance, "保存考勤（自动计算工时与迟到分钟）", "/api/attendance"),

    _route("GET", r"^/api/projects$", handlers.list_projects, "项目列表（成员数组、里程碑数组、进度小数）", "/api/projects"),
    _route("GET", r"^/api/projects/(?P<project_code>[^/]+)$", handlers.get_project, "项目详情", "/api/projects/{projectCode}"),

    _route("GET", r"^/api/reports/overview$", handlers.reports_overview, "总览报表：各类计数、金额、月度数组、类型样例", "/api/reports/overview"),
    _route("GET", r"^/api/reports/order-summary$", handlers.reports_order_summary, "订单报表：日期区间、日序列、状态分布、Top 客户/商品", "/api/reports/order-summary"),

    _route("GET", r"^/api/options/(?P<kind>[^/]+)$", handlers.options, "候选值字典：customer-level/order-status/departments/employees 等", "/api/options/{kind}"),
    _route("POST", r"^/api/echo$", handlers.echo, "回显请求（排查 AI 实际传参、Header、时间戳）", "/api/echo"),
    _route("GET", r"^/api/requests$", handlers.request_logs, "最近请求日志（AI 调用了哪些接口一目了然）", "/api/requests"),

    _route("POST", r"^/eccp-portal2/portal/user/login$", handlers.login,
           "ECCP 登录（nway-system 外部身份认证）", "/eccp-portal2/portal/user/login"),
    _route("POST", r"^/portal/user/login$", handlers.login, "ECCP 登录（省略 context-path 的别名）", "/portal/user/login"),
    _route("POST", r"^/eccp-portal2/portal/user/nwayChangePassword$", handlers.change_password,
           "ECCP 自助改密（旧密码校验）", "/eccp-portal2/portal/user/nwayChangePassword"),
    _route("POST", r"^/portal/user/nwayChangePassword$", handlers.change_password,
           "ECCP 自助改密别名", "/portal/user/nwayChangePassword"),
]


# ============================================================ eccp-portal2 转发

PORTAL_PROXY_ORIGIN = "https://tkegw-test.shinhoglobal.com"
PORTAL_CONTEXT_PATH = "/eccp-portal2"

_HOP_BY_HOP_HEADERS = {
    "host", "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
    "te", "trailer", "transfer-encoding", "upgrade", "content-length", "accept-encoding",
}


def _portal_proxy_path(path: str) -> Optional[str]:
    """登录以外的 ECCP 接口：/eccp-portal2/** 原样转发，/portal/** 补全 context-path。"""
    if path == PORTAL_CONTEXT_PATH or path.startswith(PORTAL_CONTEXT_PATH + "/"):
        return path
    if path.startswith("/portal/"):
        return PORTAL_CONTEXT_PATH + path
    return None


def _proxy_portal(ctx: Context) -> RawResponse:
    target_path = _portal_proxy_path(ctx.path) or ctx.path
    query = urllib.parse.urlencode(ctx.query)
    url = PORTAL_PROXY_ORIGIN + target_path + (f"?{query}" if query else "")

    data = None
    if ctx.method not in ("GET", "HEAD") and ctx.body is not None:
        content_type = (ctx.headers.get("content-type") or "").lower()
        if "application/x-www-form-urlencoded" in content_type and isinstance(ctx.body, dict):
            data = urllib.parse.urlencode(ctx.body).encode("utf-8")
        elif isinstance(ctx.body, (dict, list)):
            data = json.dumps(ctx.body, ensure_ascii=False).encode("utf-8")
        elif "application/json" in content_type:
            # JSON 标量（如 /portal/user/validate 的字符串 body）需要保留引号
            data = json.dumps(ctx.body, ensure_ascii=False).encode("utf-8")
        else:
            data = str(ctx.body).encode("utf-8")

    headers = {
        key: value
        for key, value in ctx.headers.items()
        if key.lower() not in _HOP_BY_HOP_HEADERS
    }
    request = urllib.request.Request(url, data=data, method=ctx.method, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            return RawResponse(
                response.status,
                response.headers.get("Content-Type") or "application/json; charset=utf-8",
                response.read(),
                cache_control="no-store",
            )
    except urllib.error.HTTPError as exc:
        return RawResponse(
            exc.code,
            exc.headers.get("Content-Type") or "application/json; charset=utf-8",
            exc.read(),
            cache_control="no-store",
        )
    except Exception as exc:
        raise ApiError(502, f"转发 ECCP 接口失败：{exc}", http_status=502) from exc


def _trace_id() -> str:
    return secrets.token_hex(6)


def _ok(data: Any) -> Dict[str, Any]:
    current = datetime.now()
    return {
        "code": 200,
        "msg": "success",
        "data": data,
        "timestamp": current.strftime("%Y-%m-%d %H:%M:%S"),
        "date": current.date().isoformat(),
        "traceId": _trace_id(),
    }


def _fail(code: int, message: str) -> Dict[str, Any]:
    current = datetime.now()
    return {
        "code": code,
        "msg": message,
        "data": None,
        "timestamp": current.strftime("%Y-%m-%d %H:%M:%S"),
        "date": current.date().isoformat(),
        "traceId": _trace_id(),
    }


def _sanitize_preview(raw: bytes) -> str:
    if not raw:
        return ""
    text = raw.decode("utf-8", "replace")
    if not text:
        return ""
    try:
        parsed = json.loads(text)
    except Exception:
        return text[:300]
    if isinstance(parsed, dict):
        for key in list(parsed.keys()):
            lowered = str(key).lower()
            if any(token in lowered for token in ("password", "secret", "token", "authorization")):
                parsed[key] = "***"
    return json.dumps(parsed, ensure_ascii=False)[:500]


def _avatar_svg(name: str) -> bytes:
    name = (name or "?").strip() or "?"
    initial = html.escape(name[0].upper())
    digest = hashlib.md5(name.encode("utf-8")).hexdigest()
    hue = int(digest[:4], 16) % 360
    svg = f"""<svg xmlns="http://www.w3.org/2000/svg" width="96" height="96" viewBox="0 0 96 96">
  <defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1">
    <stop offset="0%" stop-color="hsl({hue},62%,52%)"/>
    <stop offset="100%" stop-color="hsl({(hue + 32) % 360},62%,38%)"/>
  </linearGradient></defs>
  <rect width="96" height="96" rx="20" fill="url(#g)"/>
  <text x="48" y="60" font-size="42" font-family="Microsoft YaHei, PingFang SC, sans-serif"
        font-weight="600" fill="#ffffff" text-anchor="middle">{initial}</text>
</svg>"""
    return svg.encode("utf-8")


class MockHTTPServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, address: Tuple[str, int], handler, config: argparse.Namespace):
        self.config = config
        super().__init__(address, handler)

    def handle_error(self, request, client_address):
        # 客户端主动断开（curl/Invoke-RestMethod 关闭 keep-alive）不打印堆栈
        exc = sys.exc_info()[1]
        if isinstance(exc, (ConnectionResetError, BrokenPipeError)):
            return
        super().handle_error(request, client_address)


class Handler(BaseHTTPRequestHandler):
    server_version = "nway-mock-business/1.0"
    protocol_version = "HTTP/1.1"

    # ---------------------------------------------------------- HTTP 方法

    def do_GET(self):
        self._handle("GET")

    def do_POST(self):
        self._handle("POST")

    def do_PUT(self):
        self._handle("PUT")

    def do_DELETE(self):
        self._handle("DELETE")

    def do_OPTIONS(self):
        self.send_response(204)
        self._cors()
        self.send_header("Content-Length", "0")
        self.end_headers()

    def log_message(self, fmt, *args):
        # 默认访问日志噪音较大，统一由 _print_access 输出
        return

    # ---------------------------------------------------------- 请求主流程

    def _handle(self, method: str) -> None:
        started = time.perf_counter()
        status = 200
        code: Optional[int] = None
        response_preview = ""
        raw_body = b""
        parsed_path = ""
        try:
            split = urllib.parse.urlsplit(self.path)
            path = urllib.parse.unquote(split.path or "/")
            parsed_path = self.path
            query = {
                key: values[-1]
                for key, values in urllib.parse.parse_qs(
                    split.query, keep_blank_values=True
                ).items()
            }
            raw_body = self._read_body()
            body = self._parse_body(raw_body)
            headers = {key.lower(): value for key, value in self.headers.items()}
            remote = self.client_address[0] if self.client_address else ""
            ctx = Context(
                method=method,
                path=path,
                query=query,
                body=body,
                headers=headers,
                params={},
                remote=remote,
                config=self.server.config,
            )

            if method == "GET" and re.match(r"^/api/avatars/(?P<emp_id>[^/]+)\.svg$", path):
                match = re.match(r"^/api/avatars/(?P<emp_id>[^/]+)\.svg$", path)
                emp_id = urllib.parse.unquote(match.group("emp_id"))
                try:
                    name = db.get_employee(emp_id)["name"]
                except ApiError:
                    name = emp_id
                payload = _avatar_svg(name)
                self._send_raw(200, "image/svg+xml; charset=utf-8", payload)
                status = 200
                code = 200
                response_preview = f"<svg avatar for {emp_id}>"
            else:
                route = self._match(method, path)
                if route is None:
                    if _portal_proxy_path(path) is None:
                        raise ApiError(404, f"接口不存在：{method} {path}", http_status=404)
                    result = _proxy_portal(ctx)
                else:
                    ctx.params = {
                        key: urllib.parse.unquote(value)
                        for key, value in route.pattern.match(path).groupdict().items()
                    }
                    result = route.handler(ctx)
                if isinstance(result, RawResponse):
                    self._send_raw(
                        result.status, result.content_type, result.body,
                        cache_control=result.cache_control,
                    )
                    status = result.status
                    code = 200
                    response_preview = "<raw response>"
                else:
                    envelope = _ok(result)
                    response_preview = self._send_json(200, envelope)
                    status = 200
                    code = 200

        except ApiError as exc:
            envelope = _fail(exc.code, exc.message)
            response_preview = self._send_json(exc.http_status, envelope)
            status = exc.http_status
            code = exc.code
        except (BrokenPipeError, ConnectionResetError):
            return
        except Exception:
            if not self.server.config.quiet:
                traceback.print_exc()
            envelope = _fail(500, "服务器内部错误")
            response_preview = self._send_json(500, envelope)
            status = 500
            code = 500
        finally:
            latency_ms = int((time.perf_counter() - started) * 1000)
            if method != "OPTIONS":
                try:
                    db.insert_request_log(
                        method, parsed_path or self.path, status, code, latency_ms,
                        self.client_address[0] if self.client_address else "",
                        _sanitize_preview(raw_body), response_preview,
                    )
                except Exception:
                    pass
                self._print_access(method, parsed_path or self.path, status, code, latency_ms)

    def _match(self, method: str, path: str) -> Optional[Route]:
        for route in ROUTES:
            if route.method == method and route.pattern.match(path):
                return route
        return None

    def _read_body(self) -> bytes:
        transfer = (self.headers.get("Transfer-Encoding") or "").lower()
        if "chunked" in transfer:
            return self._read_chunked()
        length_header = self.headers.get("Content-Length")
        if not length_header:
            return b""
        try:
            length = int(length_header)
        except ValueError:
            raise ApiError(400, "Content-Length 非法", http_status=400)
        if length < 0 or length > MAX_BODY_BYTES:
            raise ApiError(413, f"请求体过大（上限 {MAX_BODY_BYTES} 字节）", http_status=413)
        return self.rfile.read(length) if length else b""

    def _read_chunked(self) -> bytes:
        chunks: List[bytes] = []
        total = 0
        while True:
            line = self.rfile.readline(128).strip()
            if not line:
                break
            try:
                size = int(line.split(b";")[0], 16)
            except ValueError:
                raise ApiError(400, "分块请求体格式非法", http_status=400)
            if size == 0:
                self.rfile.readline()
                break
            total += size
            if total > MAX_BODY_BYTES:
                raise ApiError(413, f"请求体过大（上限 {MAX_BODY_BYTES} 字节）", http_status=413)
            chunks.append(self.rfile.read(size))
            self.rfile.read(2)
        return b"".join(chunks)

    def _parse_body(self, raw: bytes) -> Any:
        if not raw:
            return None
        text = raw.decode("utf-8", "replace")
        content_type = (self.headers.get("Content-Type") or "").lower()
        if "application/x-www-form-urlencoded" in content_type:
            return {
                key: values[-1]
                for key, values in urllib.parse.parse_qs(text, keep_blank_values=True).items()
            }
        if "application/json" in content_type or text.lstrip().startswith(("{", "[")):
            try:
                return json.loads(text)
            except json.JSONDecodeError as exc:
                raise ApiError(400, f"JSON 解析失败：{exc.msg}", http_status=400)
        return text

    # ---------------------------------------------------------- 响应

    def _cors(self) -> None:
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS")
        self.send_header(
            "Access-Control-Allow-Headers",
            "Content-Type, Authorization, X-Nway-Token, X-Work-Tenant",
        )
        self.send_header("Access-Control-Max-Age", "86400")

    def _send_json(self, status: int, payload: Dict[str, Any]) -> str:
        raw = json.dumps(payload, ensure_ascii=False, default=str).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        if payload.get("traceId"):
            self.send_header("X-Trace-Id", str(payload["traceId"]))
        self._cors()
        self.end_headers()
        self.wfile.write(raw)
        return raw.decode("utf-8")

    def _send_raw(self, status: int, content_type: str, payload: bytes,
                  cache_control: str = "public, max-age=300") -> None:
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(payload)))
        self.send_header("Cache-Control", cache_control)
        self._cors()
        self.end_headers()
        self.wfile.write(payload)

    def _print_access(self, method: str, path: str, status: int,
                      code: Optional[int], latency_ms: int) -> None:
        if self.server.config.quiet:
            return
        stamp = datetime.now().strftime("%H:%M:%S")
        print(f"[{stamp}] {method:<6} {path} -> HTTP {status} code={code} {latency_ms}ms", flush=True)


# ============================================================ 根路径：接口目录


def _root_info(ctx: Context) -> Dict[str, Any]:
    port = ctx.config.port
    endpoints = []
    seen = set()
    for route in ROUTES:
        if route.catalog_path.startswith("/portal/"):
            continue
        key = (route.method, route.catalog_path)
        if key in seen:
            continue
        seen.add(key)
        endpoints.append({
            "method": route.method,
            "path": route.catalog_path,
            "description": route.description,
        })
    return {
        "service": "nway mock business api",
        "version": "1.0.0",
        "serverTime": datetime.now().strftime("%Y-%m-%d %H:%M:%S"),
        "sqlite": str(db.DB_PATH),
        "endpoints": endpoints,
        "eccpLogin": "使用 ECCP 测试环境账号登录（OAM 校验，用户资料取 eccp_portal 库）",
        "eccpProxy": f"{PORTAL_PROXY_ORIGIN}{PORTAL_CONTEXT_PATH}/portal",
        "nwayConfig": {
            "externalAuth": {
                "baseUrl": f"http://localhost:{port}/eccp-portal2",
                "loginPath": "/portal/user/login",
                "changePasswordPath": "/portal/user/nwayChangePassword",
                "token": ctx.config.auth_token or "(未启用校验)",
            },
            "aiInterfaceAppBaseUrl": f"http://localhost:{port}",
            "aiInterfaceResponseMapping": {
                "codePath": "$.code",
                "successCodes": [200],
                "messagePath": "$.msg",
                "dataPath": "$.data",
            },
        },
    }


def _register_root_route() -> None:
    ROUTES.insert(0, _route(
        "GET", r"^/$", _root_info,
        "接口目录与 nway-system 对接参数", "/",
    ))


_register_root_route()


# ============================================================ 启动


def _banner(config: argparse.Namespace) -> None:
    base = f"http://{config.host}:{config.port}"
    print("=" * 78)
    print(" nway 模拟业务接口服务（AI 意图识别后的调用目标 + ECCP 外部认证）")
    print("=" * 78)
    print(f"  监听地址     : {base}")
    print(f"  接口目录     : GET {base}/")
    print(f"  健康检查     : GET {base}/api/health")
    print(f"  SQLite       : {db.DB_PATH}")
    print(f"  X-Nway-Token : {config.auth_token or '(未启用校验)'}")
    print("")
    print("  业务接口示例：")
    print(f"    GET    {base}/api/employees?page=1&size=5")
    print(f"    GET    {base}/api/customers?level=STRATEGIC")
    print(f"    GET    {base}/api/orders?status=PAID&startDate=2026-01-01")
    print(f"    POST   {base}/api/orders                       # 创建订单")
    print(f"    PUT    {base}/api/customers/CUS-2026-001        # 更新客户")
    print(f"    DELETE {base}/api/customers/CUS-2026-001        # 软删除客户")
    print(f"    GET    {base}/api/reports/overview")
    print(f"    POST   {base}/api/echo                         # 查看 AI 实际传参")
    print("")
    print("  ECCP 外部认证：")
    print(f"    POST   {base}/eccp-portal2/portal/user/login")
    print(f"    POST   {base}/eccp-portal2/portal/user/nwayChangePassword")
    print("    登录校验：ECCP 测试环境 OAM（账号密码与测试环境一致）")
    print(f"    其他接口：{PORTAL_PROXY_ORIGIN}{PORTAL_CONTEXT_PATH}/portal")
    print("=" * 78, flush=True)


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description="nway 模拟业务接口服务：SQLite + REST CRUD + ECCP 登录",
    )
    parser.add_argument("--host", default="127.0.0.1", help="监听地址，默认 127.0.0.1")
    parser.add_argument("--port", type=int, default=8085, help="监听端口，默认 8085")
    parser.add_argument("--db", default=str(db.APP_DIR / "mock_business.db"),
                        help="SQLite 文件路径，默认脚本目录下 mock_business.db")
    parser.add_argument("--reset", action="store_true", help="删除旧库并重新写入种子数据")
    parser.add_argument("--auth-token", default="X-Nway-Token",
                        help="ECCP 登录接口校验的 X-Nway-Token 值；传空字符串关闭校验")
    parser.add_argument("--quiet", action="store_true", help="不打印每次请求的访问日志")
    config = parser.parse_args(argv)

    db.DB_PATH = Path(config.db).expanduser().resolve()
    try:
        db.init_db(reset=config.reset)
    except Exception as exc:
        print(f"[FAIL] 初始化 SQLite 失败：{exc}", file=sys.stderr)
        return 1

    try:
        httpd = MockHTTPServer((config.host, config.port), Handler, config)
    except OSError as exc:
        print(f"[FAIL] 无法监听 {config.host}:{config.port}：{exc}", file=sys.stderr)
        print("       端口被占用时可用 --port 指定其他端口。", file=sys.stderr)
        return 1

    _banner(config)
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        print("\n已停止。", flush=True)
    finally:
        httpd.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
