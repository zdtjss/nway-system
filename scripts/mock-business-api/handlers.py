#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""业务接口处理器：AI 意图识别后调用的那套 REST 接口 + ECCP 登录接口。"""

from __future__ import annotations

import json
import os
import urllib.request
import uuid
from datetime import datetime
from typing import Any, Dict, List, Optional

import store as db
from store import ApiError, now_text, today_text, weekday_cn


# ============================================================ 参数解析


def _body(ctx) -> Dict[str, Any]:
    if ctx.body is None or ctx.body == "":
        return {}
    if not isinstance(ctx.body, dict):
        raise ApiError(400, "请求体必须是 JSON 对象")
    return ctx.body


def _q(ctx, name: str, default: Optional[str] = None) -> Optional[str]:
    value = ctx.query.get(name)
    return value if value not in (None, "") else default


def _q_int(ctx, name: str, default: Optional[int] = None) -> Optional[int]:
    value = ctx.query.get(name)
    if value in (None, ""):
        return default
    try:
        return int(value)
    except ValueError:
        raise ApiError(400, f"{name} 必须是整数")


def _q_float(ctx, name: str, default: Optional[float] = None) -> Optional[float]:
    value = ctx.query.get(name)
    if value in (None, ""):
        return default
    try:
        return float(value)
    except ValueError:
        raise ApiError(400, f"{name} 必须是数字")


def _q_bool(ctx, name: str) -> Optional[bool]:
    value = ctx.query.get(name)
    if value in (None, ""):
        return None
    return str(value).strip().lower() in ("1", "true", "yes", "y", "on")


def _b_int(payload: Dict[str, Any], name: str, default: Optional[int] = None) -> Optional[int]:
    value = payload.get(name)
    if value in (None, ""):
        return default
    try:
        return int(value)
    except (TypeError, ValueError):
        raise ApiError(400, f"{name} 必须是整数")


def _b_float(payload: Dict[str, Any], name: str, default: Optional[float] = None) -> Optional[float]:
    value = payload.get(name)
    if value in (None, ""):
        return default
    try:
        return float(value)
    except (TypeError, ValueError):
        raise ApiError(400, f"{name} 必须是数字")


# ============================================================ 公共


def health(ctx) -> Dict[str, Any]:
    current = datetime.now()
    return {
        "status": "UP",
        "database": "UP",
        **db.db_stats(),
        "serverTime": current.strftime("%Y-%m-%d %H:%M:%S"),
        "serverDate": current.date().isoformat(),
        "weekday": weekday_cn(current.date()),
        "epochMillis": int(current.timestamp() * 1000),
    }


def list_departments(ctx) -> Dict[str, Any]:
    with db.connection() as conn:
        rows = conn.execute(
            "SELECT code, name, manager_emp_id, headcount, budget, created_at "
            "FROM department ORDER BY code"
        ).fetchall()
    data = [
        {
            "code": row["code"],
            "name": row["name"],
            "managerEmpId": row["manager_emp_id"],
            "headcount": row["headcount"],
            "budget": round(row["budget"], 2),
            "createdAt": row["created_at"],
        }
        for row in rows
    ]
    return {
        "total": len(data),
        "list": data,
        "summary": {
            "headcount": sum(item["headcount"] for item in data),
            "budget": round(sum(item["budget"] for item in data), 2),
        },
    }


def echo(ctx) -> Dict[str, Any]:
    safe_headers = {}
    for key, value in ctx.headers.items():
        lowered = key.lower()
        safe_headers[lowered] = "***" if lowered in (
            "authorization", "x-nway-token", "cookie"
        ) else value
    current = datetime.now()
    return {
        "method": ctx.method,
        "path": ctx.path,
        "query": ctx.query,
        "headers": safe_headers,
        "body": ctx.body,
        "remote": ctx.remote,
        "receivedAt": current.strftime("%Y-%m-%d %H:%M:%S"),
        "receivedDate": current.date().isoformat(),
        "epochMillis": int(current.timestamp() * 1000),
        "typeSamples": {
            "integer": 42,
            "decimal": 12345.67,
            "string": "模拟字符串",
            "array": [1, "two", 3.0, True],
            "object": {"nested": {"key": "value"}, "enabled": True},
            "date": current.date().isoformat(),
            "time": current.strftime("%H:%M:%S"),
            "datetime": current.strftime("%Y-%m-%d %H:%M:%S"),
            "nullValue": None,
        },
    }


# ============================================================ 员工


def list_employees(ctx) -> Dict[str, Any]:
    return db.list_employees(
        keyword=_q(ctx, "keyword"),
        dept_code=_q(ctx, "deptCode"),
        active=_q_bool(ctx, "active"),
        page=_q_int(ctx, "page", 1),
        size=_q_int(ctx, "size", 10),
    )


def get_employee(ctx) -> Dict[str, Any]:
    return db.get_employee(ctx.params["emp_id"])


def create_employee(ctx) -> Dict[str, Any]:
    return db.create_employee(_body(ctx))


def update_employee(ctx) -> Dict[str, Any]:
    return db.update_employee(ctx.params["emp_id"], _body(ctx))


def delete_employee(ctx) -> Dict[str, Any]:
    return db.delete_employee(ctx.params["emp_id"])


# ============================================================ 客户


def list_customers(ctx) -> Dict[str, Any]:
    return db.list_customers(
        keyword=_q(ctx, "keyword"),
        level=_q(ctx, "level"),
        active=_q_bool(ctx, "active"),
        page=_q_int(ctx, "page", 1),
        size=_q_int(ctx, "size", 10),
    )


def get_customer(ctx) -> Dict[str, Any]:
    return db.get_customer(ctx.params["key"])


def create_customer(ctx) -> Dict[str, Any]:
    return db.create_customer(_body(ctx))


def update_customer(ctx) -> Dict[str, Any]:
    return db.update_customer(ctx.params["key"], _body(ctx))


def delete_customer(ctx) -> Dict[str, Any]:
    return db.delete_customer(ctx.params["key"])


# ============================================================ 订单


def list_orders(ctx) -> Dict[str, Any]:
    return db.list_orders(
        keyword=_q(ctx, "keyword"),
        status=_q(ctx, "status"),
        customer_id=_q_int(ctx, "customerId"),
        start_date=_q(ctx, "startDate"),
        end_date=_q(ctx, "endDate"),
        min_amount=_q_float(ctx, "minAmount"),
        max_amount=_q_float(ctx, "maxAmount"),
        page=_q_int(ctx, "page", 1),
        size=_q_int(ctx, "size", 10),
    )


def get_order(ctx) -> Dict[str, Any]:
    return db.get_order(ctx.params["order_no"])


def create_order(ctx) -> Dict[str, Any]:
    return db.create_order(_body(ctx))


def submit_order(ctx) -> Dict[str, Any]:
    return db.submit_order(ctx.params["order_no"])


def pay_order(ctx) -> Dict[str, Any]:
    return db.pay_order(ctx.params["order_no"], _body(ctx))


def delete_order(ctx) -> Dict[str, Any]:
    return db.delete_order(ctx.params["order_no"])


# ============================================================ 考勤


def list_attendance(ctx) -> Dict[str, Any]:
    return db.list_attendance(
        emp_id=_q(ctx, "empId"),
        month=_q(ctx, "month"),
        start_date=_q(ctx, "startDate"),
        end_date=_q(ctx, "endDate"),
        status=_q(ctx, "status"),
        page=_q_int(ctx, "page", 1),
        size=_q_int(ctx, "size", 10),
    )


def create_attendance(ctx) -> Dict[str, Any]:
    return db.create_attendance(_body(ctx))


# ============================================================ 项目


def list_projects(ctx) -> Dict[str, Any]:
    return db.list_projects(
        keyword=_q(ctx, "keyword"),
        status=_q(ctx, "status"),
        owner_emp_id=_q(ctx, "ownerEmpId"),
        page=_q_int(ctx, "page", 1),
        size=_q_int(ctx, "size", 10),
    )


def get_project(ctx) -> Dict[str, Any]:
    return db.get_project(ctx.params["project_code"])


# ============================================================ 报表与选项


def reports_overview(ctx) -> Dict[str, Any]:
    return db.overview()


def reports_order_summary(ctx) -> Dict[str, Any]:
    return db.order_summary(_q(ctx, "startDate"), _q(ctx, "endDate"))


def options(ctx) -> List[Dict[str, Any]]:
    return db.get_options(ctx.params["kind"])


def request_logs(ctx) -> Dict[str, Any]:
    rows = db.list_request_logs(_q_int(ctx, "limit", 20))
    return {"total": len(rows), "list": rows}


# ============================================================ ECCP 外部认证

# 对应 eccp-portal2-service application-test.yml 中的测试环境资源
_ECCP_MYSQL = {
    "host": os.environ.get("ECCP_MYSQL_HOST", "rds24-eccp-dev.shinho.cn"),
    "port": int(os.environ.get("ECCP_MYSQL_PORT", "3306")),
    "user": os.environ.get("ECCP_MYSQL_USER", "eccp_portal"),
    "password": os.environ.get("ECCP_MYSQL_PASSWORD", "eccp#portal20190704"),
    "database": os.environ.get("ECCP_MYSQL_DATABASE", "eccp_portal"),
    "charset": "utf8mb4",
}
_ECCP_REDIS = {
    "host": os.environ.get("ECCP_REDIS_HOST", "redis15-eccp-dev.shinho.cn"),
    "port": int(os.environ.get("ECCP_REDIS_PORT", "6379")),
    "password": os.environ.get("ECCP_REDIS_PASSWORD") or None,
    "db": int(os.environ.get("ECCP_REDIS_DB", "0")),
}
_ECCP_OAM_LOGIN_URL = os.environ.get(
    "ECCP_OAM_LOGIN_URL", "https://tkegw-test.shinhoglobal.com/eccp-oam/oauth/login"
)
_ECCP_S3_DOWNLOAD = os.environ.get(
    "ECCP_S3_DOWNLOAD", "https://tkegw-test.shinhoglobal.com/eccp-bff/attach/download?key="
)
# 与 com.shinho.common.utils.JedisUtil.TOKEN_EXPIRE 保持一致
_ECCP_TOKEN_EXPIRE = 60 * 60 * 2
_ECCP_CLIENT_ID = "eccpmobile"


def _require_internal_token(ctx) -> None:
    expected = getattr(ctx.config, "auth_token", "")
    if not expected:
        return
    actual = ctx.headers.get("x-nway-token", "")
    if actual != expected:
        raise ApiError(1015, "内部调用凭据无效（请求头 X-Nway-Token）")


def _eccp_mysql():
    try:
        import pymysql
    except ImportError as exc:
        raise ApiError(500, "登录功能依赖 pymysql，请先执行 pip install pymysql") from exc
    return pymysql.connect(
        **_ECCP_MYSQL,
        connect_timeout=5,
        read_timeout=10,
        cursorclass=pymysql.cursors.DictCursor,
    )


def _eccp_redis():
    try:
        import redis
    except ImportError as exc:
        raise ApiError(500, "登录功能依赖 redis，请先执行 pip install redis") from exc
    return redis.Redis(
        **_ECCP_REDIS, socket_connect_timeout=5, socket_timeout=10
    )


def _oam_login(username: str, password: str) -> Dict[str, Any]:
    """调用 ECCP OAM /oauth/login 校验账号密码，对齐 OamGainTokenInterface#login。

    注意：测试环境部署的 eccp-oam 服务按 client_id（下划线）反序列化客户端标识，
    传 clientId 会被解析为空，导致 OAM 返回 invalid_client 并被上层误报为用户名或密码错误。
    """
    request = urllib.request.Request(
        _ECCP_OAM_LOGIN_URL,
        data=json.dumps(
            {"username": username, "password": password, "client_id": _ECCP_CLIENT_ID},
            ensure_ascii=False,
        ).encode("utf-8"),
        method="POST",
        headers={"Content-Type": "application/json"},
    )
    try:
        with urllib.request.urlopen(request, timeout=15) as response:
            body = json.loads(response.read().decode("utf-8", "replace"))
    except Exception as exc:
        raise ApiError(1015, f"统一认证服务不可用：{exc}") from exc

    data = body.get("data") if isinstance(body, dict) else None
    if (
        not isinstance(body, dict)
        or body.get("code") != 200
        or not isinstance(data, dict)
        or data.get("error")
    ):
        raise ApiError(1017, "用户名密码错误或该用户已被锁定/失效")
    return data


def _employee_profile(username: str) -> Dict[str, Any]:
    """对齐 UserRepository#get：按 EMPUID 从 employee 表读取用户资料。"""
    conn = _eccp_mysql()
    try:
        with conn.cursor() as cursor:
            cursor.execute(
                "SELECT EMPID AS empid, CNNAME AS cnname, DISPLAYNAME AS displayname, "
                "EMAIL AS email, MOBILEPHONE AS mobilephone, USERIMGURL AS userimgurl, "
                "RECRUDAY AS recruday "
                "FROM employee WHERE EMPUID = %s LIMIT 1",
                (username,),
            )
            return cursor.fetchone() or {}
    finally:
        conn.close()


def _save_mobile_login_info(payload: Dict[str, Any], user_id: str) -> None:
    """对齐 MobileLoginInfoMapper#saveInfo。"""
    conn = _eccp_mysql()
    try:
        with conn.cursor() as cursor:
            cursor.execute(
                "INSERT INTO eccp_mobile_login_info"
                "(userid, mobiletype, address, longitude, latitude, ip) "
                "VALUES (%s, %s, %s, %s, %s, %s)",
                (
                    user_id,
                    payload.get("mobiletype"),
                    payload.get("address"),
                    payload.get("longitude"),
                    payload.get("latitude"),
                    payload.get("ip"),
                ),
            )
        conn.commit()
    finally:
        conn.close()


def _store_token(token: str, oam_data: Dict[str, Any], user_id: str, user_name: str) -> None:
    """对齐 JedisUtil#setCurrentService：Gson 结构写入当前服务 Redis 库。"""
    token_data = {key: value for key, value in oam_data.items() if value is not None}
    token_data["user_id"] = token_data.get("user_id") or user_id
    token_data["user_name"] = user_name
    token_data.setdefault("expires_date", 0)

    client = _eccp_redis()
    try:
        client.set(token, json.dumps(token_data, ensure_ascii=False), ex=_ECCP_TOKEN_EXPIRE)
    finally:
        client.close()


def login(ctx) -> Dict[str, Any]:
    """对齐 eccp-portal2 LoginController#login：OAM 校验账号密码，返回 LoginUserVo。"""
    _require_internal_token(ctx)
    payload = _body(ctx)
    username = str(payload.get("username") or "").strip()
    password = str(payload.get("password") or "")
    if not username or not password:
        raise ApiError(1015, "username 和 password 不能为空")

    oam_data = _oam_login(username, password)
    profile = _employee_profile(username)
    cnname = str(profile.get("cnname") or oam_data.get("user_name") or "")

    token = uuid.uuid4().hex + "_" + username
    _store_token(token, oam_data, str(oam_data.get("user_id") or username), cnname)

    if payload.get("mobiletype") not in (None, ""):
        _save_mobile_login_info(payload, username)

    avatar = ""
    if profile.get("userimgurl"):
        avatar = _ECCP_S3_DOWNLOAD + str(profile["userimgurl"])
    current = datetime.now()
    return {
        "access_token": token,
        "user_id": username,
        "user_name": cnname,
        "empid": str(profile.get("empid") or username),
        "cnname": cnname,
        "displayname": str(profile.get("displayname") or cnname),
        "email": str(profile.get("email") or ""),
        "mobile": str(profile.get("mobilephone") or ""),
        "mobilephone": str(profile.get("mobilephone") or ""),
        "avatar": avatar,
        "userimgurl": avatar,
        "joinedDate": str(profile.get("recruday") or ""),
        "serverTime": current.strftime("%Y-%m-%d %H:%M:%S"),
        "serverDate": current.date().isoformat(),
    }


def change_password(ctx) -> Dict[str, Any]:
    """对齐 ExternalAuthClient#changePassword：username / oldPassword / newPassword。"""
    _require_internal_token(ctx)
    payload = _body(ctx)
    username = str(payload.get("username") or "").strip()
    old_password = str(payload.get("oldPassword") or "")
    new_password = str(payload.get("newPassword") or "")
    if not username or not old_password or not new_password:
        raise ApiError(1015, "username、oldPassword、newPassword 不能为空")
    user = db.find_user(username)
    if user is None or not db.verify_password(old_password, user["password_salt"], user["password_hash"]):
        db.insert_auth_log(username, False, "旧密码错误", ctx.remote)
        raise ApiError(1017, "用户名或旧密码错误")
    if len(new_password) < 8:
        raise ApiError(400, "新密码长度不能少于 8 位")
    if new_password.lower() == "shinho123":
        raise ApiError(400, "密码禁止使用 Shinho123，请修改")
    if new_password == old_password:
        raise ApiError(400, "新密码不能与旧密码相同")
    db.update_user_password(username, new_password)
    db.insert_auth_log(username, True, "修改密码", ctx.remote)
    return {
        "username": username,
        "changed": True,
        "changedAt": now_text(),
    }
