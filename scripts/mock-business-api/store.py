#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""SQLite 存储层：建表、种子数据、查询与序列化。

模拟业务库覆盖常见字段类型：整数、小数、字符串、数组、对象、布尔、日期、日期时间、空值。
"""

from __future__ import annotations

import hashlib
import hmac
import json
import random
import secrets
import sqlite3
from contextlib import contextmanager
from datetime import date, datetime, time as dt_time, timedelta
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

APP_DIR = Path(__file__).resolve().parent
DB_PATH = APP_DIR / "mock_business.db"

PBKDF2_ITERATIONS = 120_000


class ApiError(Exception):
    """业务异常：code 写入响应体，http_status 控制 HTTP 状态码（默认 200）。"""

    def __init__(self, code: int, message: str, http_status: int = 200):
        super().__init__(message)
        self.code = code
        self.message = message
        self.http_status = http_status


# ============================================================ 通用工具


def now_dt() -> datetime:
    return datetime.now()


def now_text() -> str:
    return now_dt().strftime("%Y-%m-%d %H:%M:%S")


def today_text() -> str:
    return date.today().isoformat()


def weekday_cn(value: date) -> str:
    return ["星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日"][value.weekday()]


def parse_date(value: Any, field: str = "日期") -> date:
    try:
        return datetime.strptime(str(value).strip(), "%Y-%m-%d").date()
    except Exception:
        raise ApiError(400, f"{field} 格式应为 YYYY-MM-DD：{value}")


def json_text(value: Any) -> str:
    return json.dumps(value, ensure_ascii=False)


def json_value(text: Any, default: Any = None) -> Any:
    if text is None or text == "":
        return default
    if isinstance(text, (list, dict)):
        return text
    try:
        return json.loads(text)
    except Exception:
        return default


def hash_password(password: str, salt: Optional[str] = None) -> Tuple[str, str]:
    salt = salt or secrets.token_hex(16)
    digest = hashlib.pbkdf2_hmac(
        "sha256", password.encode("utf-8"), salt.encode("utf-8"), PBKDF2_ITERATIONS
    )
    return salt, digest.hex()


def verify_password(password: str, salt: str, expected: str) -> bool:
    _, actual = hash_password(password, salt)
    return hmac.compare_digest(actual, expected)


@contextmanager
def connection():
    conn = sqlite3.connect(DB_PATH, timeout=15)
    conn.row_factory = sqlite3.Row
    try:
        yield conn
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


# ============================================================ 建表


SCHEMA = """
CREATE TABLE IF NOT EXISTS department (
  code TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  manager_emp_id TEXT,
  headcount INTEGER NOT NULL DEFAULT 0,
  budget REAL NOT NULL DEFAULT 0,
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS employee (
  emp_id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  gender TEXT,
  age INTEGER,
  salary REAL,
  hire_date TEXT,
  check_in_time TEXT,
  skills TEXT,
  tags TEXT,
  dept_code TEXT,
  dept_name TEXT,
  position TEXT,
  manager_emp_id TEXT,
  active INTEGER NOT NULL DEFAULT 1,
  address TEXT,
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS customer (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  customer_code TEXT NOT NULL UNIQUE,
  name TEXT NOT NULL,
  level TEXT NOT NULL DEFAULT 'NORMAL',
  contact_name TEXT,
  contact_phone TEXT,
  email TEXT,
  tags TEXT,
  address TEXT,
  credit_limit REAL NOT NULL DEFAULT 0,
  order_count INTEGER NOT NULL DEFAULT 0,
  total_amount REAL NOT NULL DEFAULT 0,
  registered_date TEXT,
  active INTEGER NOT NULL DEFAULT 1,
  remark TEXT,
  deleted INTEGER NOT NULL DEFAULT 0,
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS sales_order (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  order_no TEXT NOT NULL UNIQUE,
  customer_id INTEGER,
  customer_name TEXT,
  order_date TEXT NOT NULL,
  delivery_date TEXT,
  status TEXT NOT NULL DEFAULT 'DRAFT',
  amount REAL NOT NULL DEFAULT 0,
  quantity INTEGER NOT NULL DEFAULT 0,
  items TEXT,
  tags TEXT,
  remark TEXT,
  created_by TEXT,
  paid INTEGER NOT NULL DEFAULT 0,
  paid_at TEXT,
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS payment_record (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  order_no TEXT NOT NULL,
  amount REAL NOT NULL,
  pay_method TEXT,
  transaction_no TEXT,
  pay_time TEXT NOT NULL,
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS attendance (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  emp_id TEXT NOT NULL,
  work_date TEXT NOT NULL,
  check_in TEXT,
  check_out TEXT,
  work_hours REAL,
  late_minutes INTEGER NOT NULL DEFAULT 0,
  status TEXT NOT NULL DEFAULT 'NORMAL',
  location TEXT,
  remark TEXT,
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS project (
  project_code TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  owner_emp_id TEXT,
  start_date TEXT,
  end_date TEXT,
  progress REAL NOT NULL DEFAULT 0,
  budget REAL NOT NULL DEFAULT 0,
  members TEXT,
  milestones TEXT,
  status TEXT NOT NULL DEFAULT 'RUNNING',
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS mock_user (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  username TEXT NOT NULL UNIQUE COLLATE NOCASE,
  emp_id TEXT NOT NULL UNIQUE,
  display_name TEXT NOT NULL,
  email TEXT,
  mobile TEXT,
  avatar TEXT,
  dept_code TEXT,
  dept_name TEXT,
  position TEXT,
  status TEXT NOT NULL DEFAULT 'ACTIVE',
  password_salt TEXT NOT NULL,
  password_hash TEXT NOT NULL,
  joined_date TEXT,
  last_login_at TEXT,
  login_count INTEGER NOT NULL DEFAULT 0,
  created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS auth_log (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  ts TEXT NOT NULL,
  username TEXT,
  success INTEGER NOT NULL,
  reason TEXT,
  remote TEXT
);

CREATE TABLE IF NOT EXISTS request_log (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  ts TEXT NOT NULL,
  method TEXT NOT NULL,
  path TEXT NOT NULL,
  status INTEGER NOT NULL,
  code INTEGER,
  latency_ms INTEGER,
  remote TEXT,
  request_body TEXT,
  response_preview TEXT
);

CREATE INDEX IF NOT EXISTS idx_employee_dept ON employee(dept_code);
CREATE INDEX IF NOT EXISTS idx_customer_name ON customer(name);
CREATE INDEX IF NOT EXISTS idx_order_customer ON sales_order(customer_id);
CREATE INDEX IF NOT EXISTS idx_order_date ON sales_order(order_date);
CREATE INDEX IF NOT EXISTS idx_attendance_emp_date ON attendance(emp_id, work_date);
CREATE INDEX IF NOT EXISTS idx_payment_order ON payment_record(order_no);
CREATE INDEX IF NOT EXISTS idx_request_log_ts ON request_log(ts);
"""


PRODUCTS = [
    ("SKU-1001", "工业传感器 A1", "电子元件", 1280.00),
    ("SKU-1002", "伺服电机 M2", "机械配件", 3560.50),
    ("SKU-1003", "控制主板 C3", "电子元件", 890.00),
    ("SKU-1004", "精密导轨 R4", "机械配件", 452.25),
    ("SKU-1005", "数据采集网关 G5", "网络设备", 2100.00),
    ("SKU-1006", "工业交换机 S6", "网络设备", 1580.80),
]

ORDER_STATUSES = [
    "PAID", "PAID", "COMPLETED", "SUBMITTED",
    "SHIPPED", "PAID", "DRAFT", "COMPLETED",
    "SUBMITTED", "CANCELLED", "PAID", "SHIPPED",
    "COMPLETED", "SUBMITTED", "DRAFT", "CANCELLED",
]


def _last_workdays(end: date, count: int) -> List[date]:
    days: List[date] = []
    cursor = end
    while len(days) < count:
        if cursor.weekday() < 5:
            days.append(cursor)
        cursor -= timedelta(days=1)
    return list(reversed(days))


def _seed(conn: sqlite3.Connection) -> None:
    """首次启动写入演示数据；日期相对今天生成，保证数据始终“新鲜”。"""
    rng = random.Random(20261123)
    now = now_text()
    today = date.today()

    departments = [
        ("D01", "研发中心", "1005", 5, 8_000_000.00, "2014-01-06"),
        ("D02", "销售中心", "2002", 2, 5_200_000.00, "2014-03-18"),
        ("D03", "人力资源部", "3001", 1, 1_800_000.00, "2014-01-06"),
        ("D04", "财务部", "4001", 1, 2_400_000.00, "2014-01-06"),
    ]
    conn.executemany(
        "INSERT INTO department(code, name, manager_emp_id, headcount, budget, created_at) "
        "VALUES (?, ?, ?, ?, ?, ?)",
        departments,
    )

    def address(district: str, detail: str) -> str:
        return json_text({
            "province": "上海市",
            "city": "上海市",
            "district": district,
            "detail": detail,
            "zipCode": "201203",
        })

    employees = [
        ("1001", "张伟", "M", 32, 18500.50, "2019-05-27", f"{today} 08:52:13",
         json_text(["Java", "Spring Boot", "SQL", "Redis"]), json_text(["后端", "核心系统"]),
         "D01", "研发中心", "高级后端工程师", "1005", 1, address("浦东新区", "张江路 88 号"),
         "2019-05-27 09:00:00", now),
        ("1002", "李娜", "F", 28, 15200.00, "2021-03-15", f"{today} 09:03:47",
         json_text(["Vue 3", "TypeScript", "Figma"]), json_text(["前端", "设计"]),
         "D01", "研发中心", "前端工程师", "1005", 1, address("徐汇区", "漕溪北路 18 号"),
         "2021-03-15 09:00:00", now),
        ("1003", "王强", "M", 35, 21800.00, "2017-08-01", f"{today} 08:45:02",
         json_text(["项目管理", "PMP", "风险控制"]), json_text(["PM", "交付"]),
         "D01", "研发中心", "项目经理", "1005", 1, address("闵行区", "申长路 66 号"),
         "2017-08-01 09:00:00", now),
        ("1004", "刘洋", "M", 30, 13600.00, "2020-11-09", f"{today} 08:58:31",
         json_text(["MySQL", "Kafka", "Docker"]), json_text(["中间件", "运维"]),
         "D01", "研发中心", "后端工程师", "1001", 1, address("杨浦区", "国定路 400 号"),
         "2020-11-09 09:00:00", now),
        ("1005", "陈静", "F", 40, 32000.00, "2014-02-20", f"{today} 08:40:18",
         json_text(["组织管理", "预算管理", "技术规划"]), json_text(["管理层"]),
         "D01", "研发中心", "研发总监", None, 1, address("静安区", "南京西路 1266 号"),
         "2014-02-20 09:00:00", now),
        ("2001", "赵敏", "F", 26, 9800.00, "2022-07-04", f"{today} 09:12:05",
         json_text(["客户拓展", "CRM", "商务谈判"]), json_text(["销售"]),
         "D02", "销售中心", "客户经理", "2002", 1, address("黄浦区", "淮海中路 222 号"),
         "2022-07-04 09:00:00", now),
        ("2002", "孙磊", "M", 31, 12500.00, "2019-09-23", f"{today} 08:55:44",
         json_text(["渠道管理", "合同评审"]), json_text(["销售", "大客户"]),
         "D02", "销售中心", "销售主管", None, 1, address("长宁区", "仙霞路 99 号"),
         "2019-09-23 09:00:00", now),
        ("3001", "周婷", "F", 29, 11000.00, "2020-06-18", f"{today} 08:49:59",
         json_text(["招聘", "培训", "绩效"]), json_text(["HR"]),
         "D03", "人力资源部", "HRBP", None, 1, address("普陀区", "中江路 889 号"),
         "2020-06-18 09:00:00", now),
        ("4001", "吴昊", "M", 33, 14800.00, "2018-12-11", f"{today} 08:47:23",
         json_text(["财务分析", "税务", "成本控制"]), json_text(["财务"]),
         "D04", "财务部", "财务主管", None, 1, address("浦东新区", "世纪大道 100 号"),
         "2018-12-11 09:00:00", now),
    ]
    conn.executemany(
        "INSERT INTO employee(emp_id, name, gender, age, salary, hire_date, check_in_time, skills, "
        "tags, dept_code, dept_name, position, manager_emp_id, active, address, created_at, updated_at) "
        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        employees,
    )

    customer_seeds = [
        ("CUS-2026-001", "上海欣和贸易有限公司", "STRATEGIC", "王海", "13800138001",
         "wanghai@xinhe.example", ["年度框架", "华东"], "浦东新区", "自贸区张江片区 12 号",
         500000.00, (today - timedelta(days=420)).isoformat(), 1, "年度框架客户，回款良好"),
        ("CUS-2026-002", "苏州云启科技有限公司", "KEY", "陈晓", "13800138002",
         "chenxiao@yunqi.example", ["云服务", "成长型"], "工业园区", "星湖街 328 号",
         300000.00, (today - timedelta(days=300)).isoformat(), 1, None),
        ("CUS-2026-003", "杭州明远医疗器械有限公司", "NORMAL", "林静", "13800138003",
         "linjing@mingyuan.example", ["医疗", "合规"], "滨江区", "江南大道 588 号",
         120000.00, (today - timedelta(days=260)).isoformat(), 1, None),
        ("CUS-2026-004", "南京智造装备股份有限公司", "KEY", "周斌", "13800138004",
         "zhoubin@zhizao.example", ["智能制造", "招投标"], "江宁区", "胜利路 66 号",
         450000.00, (today - timedelta(days=520)).isoformat(), 1, "需要季度回访"),
        ("CUS-2026-005", "无锡恒泰精密制造有限公司", "NORMAL", "徐婷", "13800138005",
         "xuting@hengtai.example", ["精密加工"], "新吴区", "长江路 18 号",
         80000.00, (today - timedelta(days=180)).isoformat(), 1, None),
        ("CUS-2026-006", "合肥新能材料有限公司", "STRATEGIC", "郑凯", "13800138006",
         "zhengkai@xinneng.example", ["新能源", "战略合作"], "蜀山区", "望江路 199 号",
         800000.00, (today - timedelta(days=600)).isoformat(), 1, "战略客户，月度对账"),
        ("CUS-2026-007", "宁波海川供应链有限公司", "NORMAL", "冯磊", "13800138007",
         "fenglei@haichuan.example", ["供应链"], "北仑区", "海港路 8 号",
         60000.00, (today - timedelta(days=720)).isoformat(), 0, "已暂停合作"),
        ("CUS-2026-008", "常州华辰电子有限公司", "KEY", "蒋丽", "13800138008",
         "jiangli@huachen.example", ["电子制造", "出口"], "武进区", "龙江路 77 号",
         260000.00, (today - timedelta(days=200)).isoformat(), 1, None),
    ]
    for row in customer_seeds:
        city_map = {
            "CUS-2026-001": ("上海市", "上海市"),
            "CUS-2026-002": ("江苏省", "苏州市"),
            "CUS-2026-003": ("浙江省", "杭州市"),
            "CUS-2026-004": ("江苏省", "南京市"),
            "CUS-2026-005": ("江苏省", "无锡市"),
            "CUS-2026-006": ("安徽省", "合肥市"),
            "CUS-2026-007": ("浙江省", "宁波市"),
            "CUS-2026-008": ("江苏省", "常州市"),
        }
        province, city = city_map.get(row[0], ("江苏省", "苏州市"))
        conn.execute(
            "INSERT INTO customer(customer_code, name, level, contact_name, contact_phone, email, tags, "
            "address, credit_limit, registered_date, active, remark, created_at, updated_at) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (
                row[0], row[1], row[2], row[3], row[4], row[5], json_text(row[6]),
                json_text({
                    "province": province,
                    "city": city,
                    "district": row[7],
                    "detail": row[8],
                    "zipCode": "215000",
                }),
                row[9], row[10], row[11], row[12], now, now,
            ),
        )

    customer_rows = conn.execute(
        "SELECT id, customer_code, name FROM customer ORDER BY id"
    ).fetchall()

    payment_rows: List[Tuple[Any, ...]] = []
    for index in range(16):
        customer = customer_rows[index % 6]
        order_day = today - timedelta(days=45 - index * 2)
        status = ORDER_STATUSES[index]
        chosen = rng.sample(PRODUCTS, rng.randint(1, 3))
        items = []
        for sku, name, category, price in chosen:
            qty = rng.randint(1, 6)
            items.append({
                "sku": sku,
                "name": name,
                "category": category,
                "qty": qty,
                "price": price,
                "amount": round(qty * price, 2),
            })
        amount = round(sum(item["amount"] for item in items), 2)
        quantity = sum(item["qty"] for item in items)
        created = datetime.combine(
            order_day,
            dt_time(hour=rng.randint(9, 17), minute=rng.randint(0, 59), second=rng.randint(0, 59)),
        )
        delivery = order_day + timedelta(days=rng.randint(5, 15))
        paid = status in ("PAID", "COMPLETED")
        paid_at = (
            (created + timedelta(days=rng.randint(1, 3))).strftime("%Y-%m-%d %H:%M:%S")
            if paid else None
        )
        tags = rng.sample(["重点客户", "框架协议", "加急", "线上", "线下", "年度采购"], k=rng.randint(0, 2))
        order_no = f"SO{order_day:%Y%m%d}{index + 1:04d}"
        conn.execute(
            "INSERT INTO sales_order(order_no, customer_id, customer_name, order_date, delivery_date, "
            "status, amount, quantity, items, tags, remark, created_by, paid, paid_at, created_at, updated_at) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (
                order_no, customer["id"], customer["name"], order_day.isoformat(), delivery.isoformat(),
                status, amount, quantity, json_text(items), json_text(tags),
                "演示订单" if index % 4 == 0 else None,
                rng.choice(["2001", "2002", "1001"]), 1 if paid else 0, paid_at,
                created.strftime("%Y-%m-%d %H:%M:%S"), created.strftime("%Y-%m-%d %H:%M:%S"),
            ),
        )
        if paid:
            payment_rows.append((
                order_no, amount, rng.choice(["BANK_TRANSFER", "ALIPAY", "WECHAT"]),
                f"TX{order_day:%Y%m%d}{index + 1:04d}",
                paid_at, paid_at,
            ))

    if payment_rows:
        conn.executemany(
            "INSERT INTO payment_record(order_no, amount, pay_method, transaction_no, pay_time, created_at) "
            "VALUES (?, ?, ?, ?, ?, ?)",
            payment_rows,
        )

    conn.execute(
        "UPDATE customer SET "
        "order_count = (SELECT COUNT(*) FROM sales_order o WHERE o.customer_id = customer.id "
        "AND o.status <> 'CANCELLED'), "
        "total_amount = COALESCE((SELECT SUM(o.amount) FROM sales_order o "
        "WHERE o.customer_id = customer.id AND o.status <> 'CANCELLED'), 0)"
    )

    attendance_rows: List[Tuple[Any, ...]] = []
    for emp_id in ("1001", "1002", "1003", "1004", "2001", "3001"):
        for work_day in _last_workdays(today, 7):
            if rng.random() < 0.08:
                attendance_rows.append((
                    emp_id, work_day.isoformat(), None, None, None, 0, "LEAVE", "上海总部",
                    "年假", now,
                ))
                continue
            check_in = datetime.combine(
                work_day, dt_time(hour=8, minute=rng.randint(35, 59), second=rng.randint(0, 59))
            )
            if rng.random() < 0.35:
                check_in = datetime.combine(
                    work_day, dt_time(hour=9, minute=rng.randint(1, 28), second=rng.randint(0, 59))
                )
            check_out = datetime.combine(
                work_day, dt_time(hour=rng.randint(18, 19), minute=rng.randint(0, 59), second=rng.randint(0, 59))
            )
            late_minutes = max(0, int((check_in - check_in.replace(hour=9, minute=0, second=0)).total_seconds() // 60))
            work_hours = round((check_out - check_in).total_seconds() / 3600, 2)
            attendance_rows.append((
                emp_id, work_day.isoformat(), check_in.strftime("%Y-%m-%d %H:%M:%S"),
                check_out.strftime("%Y-%m-%d %H:%M:%S"), work_hours, late_minutes,
                "LATE" if late_minutes > 0 else "NORMAL", "上海总部", None, now,
            ))
    conn.executemany(
        "INSERT INTO attendance(emp_id, work_date, check_in, check_out, work_hours, late_minutes, "
        "status, location, remark, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        attendance_rows,
    )

    def milestone(name: str, offset: int, done: bool) -> Dict[str, Any]:
        return {"name": name, "date": (today + timedelta(days=offset)).isoformat(), "done": done}

    projects = [
        (
            "PRJ-2026-001", "智能质检平台", "1003",
            (today - timedelta(days=90)).isoformat(), (today + timedelta(days=90)).isoformat(),
            62.5, 1_850_000.00,
            json_text([
                {"empId": "1003", "name": "王强", "role": "项目经理"},
                {"empId": "1001", "name": "张伟", "role": "后端负责人"},
                {"empId": "1002", "name": "李娜", "role": "前端负责人"},
            ]),
            json_text([
                milestone("需求评审", -75, True),
                milestone("一期联调", -10, True),
                milestone("试运行", 30, False),
                milestone("验收上线", 85, False),
            ]),
            "RUNNING", now, now,
        ),
        (
            "PRJ-2026-002", "供应链协同系统", "1005",
            (today - timedelta(days=55)).isoformat(), (today + timedelta(days=140)).isoformat(),
            38.0, 2_600_000.00,
            json_text([
                {"empId": "1005", "name": "陈静", "role": "项目总监"},
                {"empId": "1004", "name": "刘洋", "role": "后端工程师"},
                {"empId": "2002", "name": "孙磊", "role": "业务负责人"},
            ]),
            json_text([
                milestone("立项", -50, True),
                milestone("方案设计", 10, False),
                milestone("开发完成", 90, False),
            ]),
            "RUNNING", now, now,
        ),
        (
            "PRJ-2026-003", "移动办公升级", "1002",
            (today - timedelta(days=120)).isoformat(), (today + timedelta(days=20)).isoformat(),
            85.0, 900_000.00,
            json_text([
                {"empId": "1002", "name": "李娜", "role": "前端负责人"},
                {"empId": "1004", "name": "刘洋", "role": "后端工程师"},
            ]),
            json_text([
                milestone("UI 定稿", -80, True),
                milestone("灰度发布", -5, True),
                milestone("全量发布", 15, False),
            ]),
            "RUNNING", now, now,
        ),
        (
            "PRJ-2026-004", "数据中台一期", "1001",
            (today - timedelta(days=240)).isoformat(), (today - timedelta(days=30)).isoformat(),
            100.0, 3_200_000.00,
            json_text([
                {"empId": "1001", "name": "张伟", "role": "技术负责人"},
                {"empId": "1003", "name": "王强", "role": "项目经理"},
            ]),
            json_text([
                milestone("数据接入", -180, True),
                milestone("指标开发", -90, True),
                milestone("验收", -35, True),
            ]),
            "DONE", now, now,
        ),
    ]
    conn.executemany(
        "INSERT INTO project(project_code, name, owner_emp_id, start_date, end_date, progress, budget, "
        "members, milestones, status, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        projects,
    )

    user_seeds = [
        ("1001", "1001", "张伟", "zhang.wei@shinho.example", "13800138001",
         "D01", "研发中心", "高级后端工程师", "2019-05-27", "ACTIVE"),
        ("1002", "1002", "李娜", "li.na@shinho.example", "13800138002",
         "D01", "研发中心", "前端工程师", "2021-03-15", "ACTIVE"),
        ("3001", "3001", "周婷", "zhou.ting@shinho.example", "13800138003",
         "D03", "人力资源部", "HRBP", "2020-06-18", "ACTIVE"),
        ("locked", "9999", "锁定演示账号", "locked@shinho.example", "13800139999",
         "D03", "人力资源部", "演示账号", "2023-01-01", "LOCKED"),
    ]
    for username, emp_id, display, email, mobile, dept_code, dept_name, position, joined, status in user_seeds:
        salt, password_hash = hash_password("Nway@2026")
        conn.execute(
            "INSERT INTO mock_user(username, emp_id, display_name, email, mobile, avatar, dept_code, "
            "dept_name, position, status, password_salt, password_hash, joined_date, login_count, created_at) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?)",
            (
                username, emp_id, display, email, mobile, f"/api/avatars/{emp_id}.svg",
                dept_code, dept_name, position, status, salt, password_hash, joined, now,
            ),
        )

    conn.execute(
        "UPDATE department SET headcount = ("
        "SELECT COUNT(*) FROM employee e WHERE e.dept_code = department.code AND e.active = 1)"
    )


def init_db(reset: bool = False) -> None:
    if reset:
        for suffix in ("", "-wal", "-shm"):
            candidate = Path(str(DB_PATH) + suffix)
            if candidate.exists():
                candidate.unlink()
    DB_PATH.parent.mkdir(parents=True, exist_ok=True)
    conn = sqlite3.connect(DB_PATH)
    conn.row_factory = sqlite3.Row
    try:
        conn.execute("PRAGMA journal_mode=WAL")
        conn.execute("PRAGMA foreign_keys=ON")
        conn.executescript(SCHEMA)
        if conn.execute("SELECT COUNT(*) FROM employee").fetchone()[0] == 0:
            _seed(conn)
        conn.commit()
    finally:
        conn.close()


# ============================================================ 序列化


def _employee_dict(row: sqlite3.Row) -> Dict[str, Any]:
    return {
        "empId": row["emp_id"],
        "name": row["name"],
        "gender": row["gender"],
        "age": row["age"],
        "salary": round(row["salary"], 2) if row["salary"] is not None else None,
        "hireDate": row["hire_date"],
        "checkInTime": row["check_in_time"],
        "skills": json_value(row["skills"], []),
        "tags": json_value(row["tags"], []),
        "deptCode": row["dept_code"],
        "deptName": row["dept_name"],
        "position": row["position"],
        "managerEmpId": row["manager_emp_id"],
        "active": bool(row["active"]),
        "address": json_value(row["address"], {}),
        "createdAt": row["created_at"],
        "updatedAt": row["updated_at"],
    }


def _customer_dict(row: sqlite3.Row) -> Dict[str, Any]:
    return {
        "id": row["id"],
        "customerCode": row["customer_code"],
        "name": row["name"],
        "level": row["level"],
        "contactName": row["contact_name"],
        "contactPhone": row["contact_phone"],
        "email": row["email"],
        "tags": json_value(row["tags"], []),
        "address": json_value(row["address"], {}),
        "creditLimit": round(row["credit_limit"], 2) if row["credit_limit"] is not None else 0,
        "orderCount": row["order_count"],
        "totalAmount": round(row["total_amount"], 2) if row["total_amount"] is not None else 0,
        "registeredDate": row["registered_date"],
        "active": bool(row["active"]),
        "remark": row["remark"],
        "createdAt": row["created_at"],
        "updatedAt": row["updated_at"],
    }


def _order_dict(row: sqlite3.Row, conn: Optional[sqlite3.Connection] = None) -> Dict[str, Any]:
    items = json_value(row["items"], [])
    amount = round(row["amount"], 2)
    payments: List[Dict[str, Any]] = []
    if conn is not None:
        payments = [
            {
                "id": pay["id"],
                "amount": round(pay["amount"], 2),
                "payMethod": pay["pay_method"],
                "transactionNo": pay["transaction_no"],
                "payTime": pay["pay_time"],
            }
            for pay in conn.execute(
                "SELECT * FROM payment_record WHERE order_no = ? ORDER BY pay_time",
                (row["order_no"],),
            ).fetchall()
        ]
    paid_amount = round(sum(pay["amount"] for pay in payments), 2) if payments else (
        amount if row["paid"] else 0.0
    )
    data = {
        "orderNo": row["order_no"],
        "customerId": row["customer_id"],
        "customerName": row["customer_name"],
        "orderDate": row["order_date"],
        "deliveryDate": row["delivery_date"],
        "status": row["status"],
        "amount": amount,
        "quantity": row["quantity"],
        "items": items,
        "itemCount": len(items),
        "tags": json_value(row["tags"], []),
        "remark": row["remark"],
        "createdBy": row["created_by"],
        "paid": bool(row["paid"]),
        "paidAt": row["paid_at"],
        "paidAmount": paid_amount,
        "remainingAmount": round(max(0.0, amount - paid_amount), 2),
        "createdAt": row["created_at"],
        "updatedAt": row["updated_at"],
    }
    if row["delivery_date"]:
        overdue_days = (date.today() - parse_date(row["delivery_date"])).days
        data["overdue"] = overdue_days > 0 and row["status"] not in ("COMPLETED", "CANCELLED", "PAID")
        data["overdueDays"] = max(0, overdue_days) if data["overdue"] else 0
    if conn is not None:
        data["payments"] = payments
    return data


def _attendance_dict(row: sqlite3.Row) -> Dict[str, Any]:
    return {
        "id": row["id"],
        "empId": row["emp_id"],
        "employeeName": row["employee_name"] if "employee_name" in row.keys() else None,
        "workDate": row["work_date"],
        "checkIn": row["check_in"],
        "checkOut": row["check_out"],
        "workHours": round(row["work_hours"], 2) if row["work_hours"] is not None else None,
        "lateMinutes": row["late_minutes"],
        "status": row["status"],
        "location": row["location"],
        "remark": row["remark"],
        "createdAt": row["created_at"],
    }


def _project_dict(row: sqlite3.Row) -> Dict[str, Any]:
    data = {
        "projectCode": row["project_code"],
        "name": row["name"],
        "ownerEmpId": row["owner_emp_id"],
        "startDate": row["start_date"],
        "endDate": row["end_date"],
        "progress": round(row["progress"], 2),
        "budget": round(row["budget"], 2),
        "members": json_value(row["members"], []),
        "milestones": json_value(row["milestones"], []),
        "status": row["status"],
        "createdAt": row["created_at"],
        "updatedAt": row["updated_at"],
    }
    if row["end_date"]:
        data["daysLeft"] = (parse_date(row["end_date"]) - date.today()).days
    return data


def _page(page: int, size: int) -> Tuple[int, int, int, int]:
    page = max(1, int(page or 1))
    size = min(100, max(1, int(size or 10)))
    pages = 0
    return page, size, (page - 1) * size, pages


# ============================================================ 员工


def list_employees(keyword: Optional[str], dept_code: Optional[str], active: Optional[bool],
                   page: int, size: int) -> Dict[str, Any]:
    where = ["1 = 1"]
    params: List[Any] = []
    if keyword:
        where.append("(emp_id LIKE ? OR name LIKE ? OR position LIKE ? OR dept_name LIKE ?)")
        like = f"%{keyword}%"
        params.extend([like, like, like, like])
    if dept_code:
        where.append("dept_code = ?")
        params.append(dept_code)
    if active is not None:
        where.append("active = ?")
        params.append(1 if active else 0)
    clause = " AND ".join(where)
    page, size, offset, _ = _page(page, size)
    with connection() as conn:
        total = conn.execute(f"SELECT COUNT(*) FROM employee WHERE {clause}", params).fetchone()[0]
        rows = conn.execute(
            f"SELECT * FROM employee WHERE {clause} ORDER BY emp_id LIMIT ? OFFSET ?",
            [*params, size, offset],
        ).fetchall()
        summary = conn.execute(
            f"SELECT COUNT(*) AS total, COALESCE(AVG(age), 0) AS avg_age, "
            f"COALESCE(MAX(salary), 0) AS max_salary, COALESCE(SUM(salary), 0) AS total_salary, "
            f"COALESCE(SUM(CASE WHEN active = 1 THEN 1 ELSE 0 END), 0) AS active_count "
            f"FROM employee WHERE {clause}",
            params,
        ).fetchone()
    return {
        "total": total,
        "page": page,
        "size": size,
        "pages": (total + size - 1) // size,
        "list": [_employee_dict(row) for row in rows],
        "summary": {
            "avgAge": round(summary["avg_age"], 1),
            "maxSalary": round(summary["max_salary"], 2),
            "totalSalary": round(summary["total_salary"], 2),
            "activeCount": summary["active_count"],
        },
    }


def get_employee(emp_id: str) -> Dict[str, Any]:
    with connection() as conn:
        row = conn.execute("SELECT * FROM employee WHERE emp_id = ?", (emp_id,)).fetchone()
        if row is None:
            raise ApiError(404, f"员工不存在：{emp_id}")
        data = _employee_dict(row)
        recent = conn.execute(
            "SELECT a.*, e.name AS employee_name FROM attendance a "
            "LEFT JOIN employee e ON e.emp_id = a.emp_id "
            "WHERE a.emp_id = ? ORDER BY a.work_date DESC LIMIT 5",
            (emp_id,),
        ).fetchall()
        data["recentAttendance"] = [_attendance_dict(item) for item in recent]
        data["projectCount"] = conn.execute(
            "SELECT COUNT(*) FROM project WHERE members LIKE ?", (f'%"{emp_id}"%',)
        ).fetchone()[0]
    return data


EMPLOYEE_UPDATE_FIELDS = {
    "name": "name",
    "gender": "gender",
    "age": "age",
    "salary": "salary",
    "hireDate": "hire_date",
    "checkInTime": "check_in_time",
    "deptCode": "dept_code",
    "deptName": "dept_name",
    "position": "position",
    "managerEmpId": "manager_emp_id",
}
EMPLOYEE_JSON_FIELDS = {"skills": "skills", "tags": "tags", "address": "address"}


def _employee_value(field: str, value: Any) -> Any:
    if field in ("age",):
        return int(value)
    if field in ("salary",):
        return float(value)
    if field in ("skills", "tags", "address"):
        return json_text(value)
    if field == "active":
        return 1 if value else 0
    return None if value is None else str(value)


def _refresh_headcount(conn: sqlite3.Connection) -> None:
    conn.execute(
        "UPDATE department SET headcount = ("
        "SELECT COUNT(*) FROM employee e WHERE e.dept_code = department.code AND e.active = 1)"
    )


def create_employee(payload: Dict[str, Any]) -> Dict[str, Any]:
    emp_id = str(payload.get("empId") or "").strip()
    name = str(payload.get("name") or "").strip()
    if not emp_id:
        raise ApiError(400, "empId 不能为空")
    if not name:
        raise ApiError(400, "name 不能为空")
    now = now_text()
    values = {
        "emp_id": emp_id,
        "name": name,
        "gender": payload.get("gender"),
        "age": int(payload["age"]) if payload.get("age") is not None else None,
        "salary": float(payload["salary"]) if payload.get("salary") is not None else None,
        "hire_date": payload.get("hireDate") or today_text(),
        "check_in_time": payload.get("checkInTime") or now,
        "skills": json_text(payload.get("skills") or []),
        "tags": json_text(payload.get("tags") or []),
        "dept_code": payload.get("deptCode"),
        "dept_name": payload.get("deptName"),
        "position": payload.get("position"),
        "manager_emp_id": payload.get("managerEmpId"),
        "active": 0 if payload.get("active") is False else 1,
        "address": json_text(payload.get("address") or {}),
        "created_at": now,
        "updated_at": now,
    }
    with connection() as conn:
        if conn.execute("SELECT 1 FROM employee WHERE emp_id = ?", (emp_id,)).fetchone():
            raise ApiError(409, f"员工已存在：{emp_id}")
        conn.execute(
            "INSERT INTO employee(emp_id, name, gender, age, salary, hire_date, check_in_time, skills, "
            "tags, dept_code, dept_name, position, manager_emp_id, active, address, created_at, updated_at) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            tuple(values.values()),
        )
        _refresh_headcount(conn)
    return get_employee(emp_id)


def update_employee(emp_id: str, payload: Dict[str, Any]) -> Dict[str, Any]:
    sets: List[str] = []
    params: List[Any] = []
    for field, column in EMPLOYEE_UPDATE_FIELDS.items():
        if field in payload:
            sets.append(f"{column} = ?")
            params.append(_employee_value(field, payload[field]))
    for field, column in EMPLOYEE_JSON_FIELDS.items():
        if field in payload:
            sets.append(f"{column} = ?")
            params.append(json_text(payload[field]))
    if "active" in payload:
        sets.append("active = ?")
        params.append(1 if payload["active"] else 0)
    if not sets:
        raise ApiError(400, "没有可更新的字段")
    sets.append("updated_at = ?")
    params.append(now_text())
    params.append(emp_id)
    with connection() as conn:
        if conn.execute("SELECT 1 FROM employee WHERE emp_id = ?", (emp_id,)).fetchone() is None:
            raise ApiError(404, f"员工不存在：{emp_id}")
        conn.execute(f"UPDATE employee SET {', '.join(sets)} WHERE emp_id = ?", params)
        _refresh_headcount(conn)
    return get_employee(emp_id)


def delete_employee(emp_id: str) -> Dict[str, Any]:
    with connection() as conn:
        if conn.execute("SELECT 1 FROM employee WHERE emp_id = ?", (emp_id,)).fetchone() is None:
            raise ApiError(404, f"员工不存在：{emp_id}")
        updated = now_text()
        conn.execute("UPDATE employee SET active = 0, updated_at = ? WHERE emp_id = ?", (updated, emp_id))
        _refresh_headcount(conn)
    return {"empId": emp_id, "active": False, "deleted": True, "updatedAt": updated}


# ============================================================ 客户


def list_customers(keyword: Optional[str], level: Optional[str], active: Optional[bool],
                   page: int, size: int) -> Dict[str, Any]:
    where = ["deleted = 0"]
    params: List[Any] = []
    if keyword:
        where.append("(name LIKE ? OR customer_code LIKE ? OR contact_name LIKE ? OR contact_phone LIKE ?)")
        like = f"%{keyword}%"
        params.extend([like, like, like, like])
    if level:
        where.append("level = ?")
        params.append(level)
    if active is not None:
        where.append("active = ?")
        params.append(1 if active else 0)
    clause = " AND ".join(where)
    page, size, offset, _ = _page(page, size)
    with connection() as conn:
        total = conn.execute(f"SELECT COUNT(*) FROM customer WHERE {clause}", params).fetchone()[0]
        rows = conn.execute(
            f"SELECT * FROM customer WHERE {clause} ORDER BY id LIMIT ? OFFSET ?",
            [*params, size, offset],
        ).fetchall()
        summary = conn.execute(
            f"SELECT COALESCE(SUM(order_count), 0) AS order_count, "
            f"COALESCE(SUM(total_amount), 0) AS total_amount, "
            f"COALESCE(AVG(credit_limit), 0) AS avg_credit "
            f"FROM customer WHERE {clause}",
            params,
        ).fetchone()
        levels = conn.execute(
            f"SELECT level, COUNT(*) AS count FROM customer WHERE {clause} GROUP BY level",
            params,
        ).fetchall()
    return {
        "total": total,
        "page": page,
        "size": size,
        "pages": (total + size - 1) // size,
        "list": [_customer_dict(row) for row in rows],
        "summary": {
            "orderCount": summary["order_count"],
            "totalAmount": round(summary["total_amount"], 2),
            "avgCreditLimit": round(summary["avg_credit"], 2),
            "levelDistribution": [{"level": item["level"], "count": item["count"]} for item in levels],
        },
    }


def _find_customer(conn: sqlite3.Connection, key: str) -> sqlite3.Row:
    key = str(key).strip()
    row = None
    if key.isdigit():
        row = conn.execute(
            "SELECT * FROM customer WHERE id = ? AND deleted = 0", (int(key),)
        ).fetchone()
    if row is None:
        row = conn.execute(
            "SELECT * FROM customer WHERE customer_code = ? AND deleted = 0", (key,)
        ).fetchone()
    if row is None:
        row = conn.execute(
            "SELECT * FROM customer WHERE name = ? AND deleted = 0", (key,)
        ).fetchone()
    if row is None:
        raise ApiError(404, f"客户不存在：{key}")
    return row


def get_customer(key: str) -> Dict[str, Any]:
    with connection() as conn:
        data = _customer_dict(_find_customer(conn, key))
        orders = conn.execute(
            "SELECT order_no, order_date, status, amount, quantity FROM sales_order "
            "WHERE customer_id = ? ORDER BY order_date DESC LIMIT 5",
            (data["id"],),
        ).fetchall()
        data["recentOrders"] = [
            {
                "orderNo": item["order_no"],
                "orderDate": item["order_date"],
                "status": item["status"],
                "amount": round(item["amount"], 2),
                "quantity": item["quantity"],
            }
            for item in orders
        ]
    return data


def _new_customer_code(conn: sqlite3.Connection) -> str:
    prefix = f"CUS-{date.today():%Y%m%d}-"
    for _ in range(20):
        candidate = prefix + f"{secrets.randbelow(9000) + 1000}"
        if conn.execute("SELECT 1 FROM customer WHERE customer_code = ?", (candidate,)).fetchone() is None:
            return candidate
    raise ApiError(500, "生成客户编码失败，请重试")


def create_customer(payload: Dict[str, Any]) -> Dict[str, Any]:
    name = str(payload.get("name") or "").strip()
    if not name:
        raise ApiError(400, "name 不能为空")
    now = now_text()
    with connection() as conn:
        code = str(payload.get("customerCode") or "").strip() or _new_customer_code(conn)
        if conn.execute("SELECT 1 FROM customer WHERE customer_code = ?", (code,)).fetchone():
            raise ApiError(409, f"客户编码已存在：{code}")
        conn.execute(
            "INSERT INTO customer(customer_code, name, level, contact_name, contact_phone, email, tags, "
            "address, credit_limit, registered_date, active, remark, created_at, updated_at) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (
                code, name, payload.get("level") or "NORMAL", payload.get("contactName"),
                payload.get("contactPhone"), payload.get("email"),
                json_text(payload.get("tags") or []),
                json_text(payload.get("address") or {}),
                float(payload.get("creditLimit") or 0),
                payload.get("registeredDate") or today_text(),
                0 if payload.get("active") is False else 1,
                payload.get("remark"), now, now,
            ),
        )
        customer_id = conn.execute("SELECT last_insert_rowid()").fetchone()[0]
    return get_customer(str(customer_id))


CUSTOMER_UPDATE_FIELDS = {
    "name": "name",
    "level": "level",
    "contactName": "contact_name",
    "contactPhone": "contact_phone",
    "email": "email",
    "creditLimit": "credit_limit",
    "registeredDate": "registered_date",
    "remark": "remark",
}


def update_customer(key: str, payload: Dict[str, Any]) -> Dict[str, Any]:
    sets: List[str] = []
    params: List[Any] = []
    for field, column in CUSTOMER_UPDATE_FIELDS.items():
        if field in payload:
            value = payload[field]
            if field == "creditLimit":
                value = float(value or 0)
            elif field != "remark" and value is not None:
                value = str(value)
            sets.append(f"{column} = ?")
            params.append(value)
    for field, column in (("tags", "tags"), ("address", "address")):
        if field in payload:
            sets.append(f"{column} = ?")
            params.append(json_text(payload[field]))
    if "active" in payload:
        sets.append("active = ?")
        params.append(1 if payload["active"] else 0)
    if not sets:
        raise ApiError(400, "没有可更新的字段")
    sets.append("updated_at = ?")
    params.append(now_text())
    params.append(key)
    with connection() as conn:
        if str(key).isdigit():
            row = conn.execute(
                "SELECT id FROM customer WHERE id = ? AND deleted = 0", (int(key),)
            ).fetchone()
        else:
            row = conn.execute(
                "SELECT id FROM customer WHERE customer_code = ? AND deleted = 0", (key,)
            ).fetchone()
        if row is None:
            raise ApiError(404, f"客户不存在：{key}")
        params[-1] = row["id"]
        conn.execute(f"UPDATE customer SET {', '.join(sets)} WHERE id = ?", params)
        if "name" in payload:
            conn.execute(
                "UPDATE sales_order SET customer_name = ?, updated_at = ? WHERE customer_id = ?",
                (str(payload["name"]), now_text(), row["id"]),
            )
        customer_id = row["id"]
    return get_customer(str(customer_id))


def delete_customer(key: str) -> Dict[str, Any]:
    with connection() as conn:
        if str(key).isdigit():
            row = conn.execute(
                "SELECT id FROM customer WHERE id = ? AND deleted = 0", (int(key),)
            ).fetchone()
        else:
            row = conn.execute(
                "SELECT id FROM customer WHERE customer_code = ? AND deleted = 0", (key,)
            ).fetchone()
        if row is None:
            raise ApiError(404, f"客户不存在：{key}")
        updated = now_text()
        conn.execute(
            "UPDATE customer SET deleted = 1, active = 0, updated_at = ? WHERE id = ?",
            (updated, row["id"]),
        )
    return {"id": row["id"], "deleted": True, "updatedAt": updated}


# ============================================================ 订单


def list_orders(keyword: Optional[str], status: Optional[str], customer_id: Optional[int],
                start_date: Optional[str], end_date: Optional[str],
                min_amount: Optional[float], max_amount: Optional[float],
                page: int, size: int) -> Dict[str, Any]:
    where = ["1 = 1"]
    params: List[Any] = []
    if keyword:
        where.append("(order_no LIKE ? OR customer_name LIKE ? OR remark LIKE ?)")
        like = f"%{keyword}%"
        params.extend([like, like, like])
    if status:
        where.append("status = ?")
        params.append(status)
    if customer_id is not None:
        where.append("customer_id = ?")
        params.append(customer_id)
    if start_date:
        parse_date(start_date)
        where.append("order_date >= ?")
        params.append(start_date)
    if end_date:
        parse_date(end_date)
        where.append("order_date <= ?")
        params.append(end_date)
    if min_amount is not None:
        where.append("amount >= ?")
        params.append(min_amount)
    if max_amount is not None:
        where.append("amount <= ?")
        params.append(max_amount)
    clause = " AND ".join(where)
    page, size, offset, _ = _page(page, size)
    with connection() as conn:
        total = conn.execute(f"SELECT COUNT(*) FROM sales_order WHERE {clause}", params).fetchone()[0]
        rows = conn.execute(
            f"SELECT * FROM sales_order WHERE {clause} ORDER BY order_date DESC, order_no DESC "
            f"LIMIT ? OFFSET ?",
            [*params, size, offset],
        ).fetchall()
        summary = conn.execute(
            f"SELECT COUNT(*) AS count, COALESCE(SUM(amount), 0) AS total_amount, "
            f"COALESCE(AVG(amount), 0) AS avg_amount, "
            f"COALESCE(SUM(CASE WHEN paid = 1 THEN amount ELSE 0 END), 0) AS paid_amount, "
            f"COALESCE(SUM(CASE WHEN paid = 0 THEN amount ELSE 0 END), 0) AS unpaid_amount "
            f"FROM sales_order WHERE {clause}",
            params,
        ).fetchone()
        distribution = conn.execute(
            f"SELECT status, COUNT(*) AS count, COALESCE(SUM(amount), 0) AS amount "
            f"FROM sales_order WHERE {clause} GROUP BY status ORDER BY count DESC",
            params,
        ).fetchall()
    return {
        "total": total,
        "page": page,
        "size": size,
        "pages": (total + size - 1) // size,
        "list": [_order_dict(row) for row in rows],
        "summary": {
            "count": summary["count"],
            "totalAmount": round(summary["total_amount"], 2),
            "avgAmount": round(summary["avg_amount"], 2),
            "paidAmount": round(summary["paid_amount"], 2),
            "unpaidAmount": round(summary["unpaid_amount"], 2),
            "statusDistribution": [
                {"status": item["status"], "count": item["count"], "amount": round(item["amount"], 2)}
                for item in distribution
            ],
        },
    }


def get_order(order_no: str) -> Dict[str, Any]:
    with connection() as conn:
        row = conn.execute("SELECT * FROM sales_order WHERE order_no = ?", (order_no,)).fetchone()
        if row is None:
            raise ApiError(404, f"订单不存在：{order_no}")
        return _order_dict(row, conn)


def _new_order_no(conn: sqlite3.Connection) -> str:
    prefix = f"SO{date.today():%Y%m%d}"
    for _ in range(30):
        candidate = prefix + f"{secrets.randbelow(9000) + 1000}"
        if conn.execute("SELECT 1 FROM sales_order WHERE order_no = ?", (candidate,)).fetchone() is None:
            return candidate
    raise ApiError(500, "生成订单号失败，请重试")


def create_order(payload: Dict[str, Any]) -> Dict[str, Any]:
    raw_items = payload.get("items")
    if not isinstance(raw_items, list) or not raw_items:
        raise ApiError(400, "items 不能为空，且必须是数组")
    items: List[Dict[str, Any]] = []
    for raw in raw_items:
        if not isinstance(raw, dict):
            raise ApiError(400, "items 中的每一项必须是对象")
        try:
            qty = int(raw.get("qty") if raw.get("qty") is not None else raw.get("quantity"))
            price = float(raw.get("price"))
        except Exception:
            raise ApiError(400, "items 的 qty/price 必须是数字")
        if qty <= 0:
            raise ApiError(400, "items 的 qty 必须大于 0")
        if price < 0:
            raise ApiError(400, "items 的 price 不能为负数")
        items.append({
            "sku": raw.get("sku") or "",
            "name": raw.get("name") or "",
            "category": raw.get("category") or "",
            "qty": qty,
            "price": round(price, 2),
            "amount": round(qty * price, 2),
        })
    amount = round(sum(item["amount"] for item in items), 2)
    quantity = sum(item["qty"] for item in items)
    now = now_text()
    with connection() as conn:
        customer = None
        if payload.get("customerId") is not None:
            customer = conn.execute(
                "SELECT * FROM customer WHERE id = ? AND deleted = 0",
                (int(payload["customerId"]),),
            ).fetchone()
        elif payload.get("customerCode"):
            customer = conn.execute(
                "SELECT * FROM customer WHERE customer_code = ? AND deleted = 0",
                (str(payload["customerCode"]),),
            ).fetchone()
        elif payload.get("customerName"):
            name = str(payload["customerName"]).strip()
            customer = conn.execute(
                "SELECT * FROM customer WHERE name = ? AND deleted = 0", (name,)
            ).fetchone()
            if customer is None:
                customer = conn.execute(
                    "SELECT * FROM customer WHERE name LIKE ? AND deleted = 0 "
                    "ORDER BY id LIMIT 1",
                    (f"%{name}%",),
                ).fetchone()
        if customer is None:
            raise ApiError(400, "客户不存在，请传 customerId、customerCode 或 customerName")
        order_no = _new_order_no(conn)
        order_date = payload.get("orderDate") or today_text()
        parse_date(order_date, "orderDate")
        delivery_date = payload.get("deliveryDate") or (
            parse_date(order_date) + timedelta(days=7)
        ).isoformat()
        conn.execute(
            "INSERT INTO sales_order(order_no, customer_id, customer_name, order_date, delivery_date, "
            "status, amount, quantity, items, tags, remark, created_by, paid, created_at, updated_at) "
            "VALUES (?, ?, ?, ?, ?, 'DRAFT', ?, ?, ?, ?, ?, ?, 0, ?, ?)",
            (
                order_no, customer["id"], customer["name"], order_date, delivery_date,
                amount, quantity, json_text(items), json_text(payload.get("tags") or []),
                payload.get("remark"), payload.get("createdBy") or "SYSTEM", now, now,
            ),
        )
        conn.execute(
            "UPDATE customer SET order_count = order_count + 1, "
            "total_amount = ROUND(total_amount + ?, 2), updated_at = ? WHERE id = ?",
            (amount, now, customer["id"]),
        )
    return get_order(order_no)


def submit_order(order_no: str) -> Dict[str, Any]:
    with connection() as conn:
        row = conn.execute("SELECT status FROM sales_order WHERE order_no = ?", (order_no,)).fetchone()
        if row is None:
            raise ApiError(404, f"订单不存在：{order_no}")
        if row["status"] != "DRAFT":
            raise ApiError(409, f"只有 DRAFT 状态可以提交，当前状态：{row['status']}")
        conn.execute(
            "UPDATE sales_order SET status = 'SUBMITTED', updated_at = ? WHERE order_no = ?",
            (now_text(), order_no),
        )
    return get_order(order_no)


def pay_order(order_no: str, payload: Dict[str, Any]) -> Dict[str, Any]:
    order = get_order(order_no)
    if order["status"] in ("DRAFT", "CANCELLED"):
        raise ApiError(409, f"{order['status']} 状态不能支付，请先提交订单")
    remaining = order["remainingAmount"]
    if remaining <= 0:
        raise ApiError(409, "订单已支付完成")
    try:
        amount = round(float(payload.get("amount") if payload.get("amount") is not None else remaining), 2)
    except Exception:
        raise ApiError(400, "amount 必须是数字")
    if amount <= 0:
        raise ApiError(400, "amount 必须大于 0")
    if amount > remaining + 0.001:
        raise ApiError(400, f"支付金额不能超过未付金额 {remaining}")
    pay_time = payload.get("payTime") or now_text()
    with connection() as conn:
        conn.execute(
            "INSERT INTO payment_record(order_no, amount, pay_method, transaction_no, pay_time, created_at) "
            "VALUES (?, ?, ?, ?, ?, ?)",
            (
                order_no, amount, payload.get("payMethod") or "BANK_TRANSFER",
                payload.get("transactionNo") or f"TX{secrets.token_hex(4).upper()}",
                pay_time, now_text(),
            ),
        )
        paid_total = conn.execute(
            "SELECT COALESCE(SUM(amount), 0) FROM payment_record WHERE order_no = ?", (order_no,)
        ).fetchone()[0]
        if paid_total >= order["amount"] - 0.001:
            conn.execute(
                "UPDATE sales_order SET paid = 1, paid_at = ?, status = 'PAID', updated_at = ? "
                "WHERE order_no = ?",
                (pay_time, now_text(), order_no),
            )
        else:
            conn.execute(
                "UPDATE sales_order SET updated_at = ? WHERE order_no = ?", (now_text(), order_no)
            )
    return get_order(order_no)


def delete_order(order_no: str) -> Dict[str, Any]:
    with connection() as conn:
        row = conn.execute(
            "SELECT status, amount, customer_id FROM sales_order WHERE order_no = ?", (order_no,)
        ).fetchone()
        if row is None:
            raise ApiError(404, f"订单不存在：{order_no}")
        if row["status"] not in ("DRAFT", "CANCELLED"):
            raise ApiError(409, f"只有 DRAFT/CANCELLED 状态可以删除，当前状态：{row['status']}")
        customer_id = row["customer_id"]
        amount = row["amount"]
        conn.execute("DELETE FROM payment_record WHERE order_no = ?", (order_no,))
        conn.execute("DELETE FROM sales_order WHERE order_no = ?", (order_no,))
        if customer_id is not None:
            conn.execute(
                "UPDATE customer SET order_count = MAX(0, order_count - 1), "
                "total_amount = MAX(0, ROUND(total_amount - ?, 2)), updated_at = ? WHERE id = ?",
                (amount, now_text(), customer_id),
            )
    return {"orderNo": order_no, "deleted": True, "deletedAt": now_text()}


# ============================================================ 考勤


def list_attendance(emp_id: Optional[str], month: Optional[str], start_date: Optional[str],
                    end_date: Optional[str], status: Optional[str],
                    page: int, size: int) -> Dict[str, Any]:
    where = ["1 = 1"]
    params: List[Any] = []
    if emp_id:
        where.append("a.emp_id = ?")
        params.append(emp_id)
    if month:
        if len(month) != 7 or month[4] != "-":
            raise ApiError(400, "month 格式应为 YYYY-MM")
        where.append("a.work_date LIKE ?")
        params.append(f"{month}%")
    if start_date:
        parse_date(start_date, "startDate")
        where.append("a.work_date >= ?")
        params.append(start_date)
    if end_date:
        parse_date(end_date, "endDate")
        where.append("a.work_date <= ?")
        params.append(end_date)
    if status:
        where.append("a.status = ?")
        params.append(status)
    clause = " AND ".join(where)
    page, size, offset, _ = _page(page, size)
    with connection() as conn:
        total = conn.execute(
            f"SELECT COUNT(*) FROM attendance a WHERE {clause}", params
        ).fetchone()[0]
        rows = conn.execute(
            f"SELECT a.*, e.name AS employee_name FROM attendance a "
            f"LEFT JOIN employee e ON e.emp_id = a.emp_id "
            f"WHERE {clause} ORDER BY a.work_date DESC, a.emp_id LIMIT ? OFFSET ?",
            [*params, size, offset],
        ).fetchall()
        summary = conn.execute(
            f"SELECT COUNT(*) AS count, COALESCE(SUM(a.work_hours), 0) AS total_hours, "
            f"COALESCE(AVG(a.work_hours), 0) AS avg_hours, "
            f"COALESCE(SUM(a.late_minutes), 0) AS late_minutes, "
            f"COALESCE(SUM(CASE WHEN a.status = 'LATE' THEN 1 ELSE 0 END), 0) AS late_count, "
            f"COALESCE(SUM(CASE WHEN a.status = 'LEAVE' THEN 1 ELSE 0 END), 0) AS leave_count "
            f"FROM attendance a WHERE {clause}",
            params,
        ).fetchone()
    return {
        "total": total,
        "page": page,
        "size": size,
        "pages": (total + size - 1) // size,
        "list": [_attendance_dict(row) for row in rows],
        "summary": {
            "count": summary["count"],
            "totalHours": round(summary["total_hours"], 2),
            "avgHours": round(summary["avg_hours"], 2),
            "lateMinutes": summary["late_minutes"],
            "lateCount": summary["late_count"],
            "leaveCount": summary["leave_count"],
        },
    }


def _parse_clock(value: Any, work_date: date, field: str) -> Optional[datetime]:
    if value is None or value == "":
        return None
    text = str(value).strip()
    for fmt in ("%Y-%m-%d %H:%M:%S", "%Y-%m-%d %H:%M", "%H:%M:%S", "%H:%M"):
        try:
            parsed = datetime.strptime(text, fmt)
            if fmt in ("%H:%M:%S", "%H:%M"):
                parsed = datetime.combine(work_date, parsed.time())
            return parsed
        except ValueError:
            continue
    raise ApiError(400, f"{field} 格式应为 HH:MM 或 YYYY-MM-DD HH:MM:SS：{value}")


def create_attendance(payload: Dict[str, Any]) -> Dict[str, Any]:
    emp_id = str(payload.get("empId") or "").strip()
    if not emp_id:
        raise ApiError(400, "empId 不能为空")
    work_date_text = str(payload.get("workDate") or today_text())
    work_date = parse_date(work_date_text, "workDate")
    check_in = _parse_clock(payload.get("checkIn"), work_date, "checkIn")
    check_out = _parse_clock(payload.get("checkOut"), work_date, "checkOut")
    if check_in and check_out and check_out <= check_in:
        raise ApiError(400, "checkOut 必须晚于 checkIn")
    work_hours = (
        round((check_out - check_in).total_seconds() / 3600, 2)
        if check_in and check_out else None
    )
    late_minutes = 0
    if check_in:
        standard = check_in.replace(hour=9, minute=0, second=0, microsecond=0)
        late_minutes = max(0, int((check_in - standard).total_seconds() // 60))
    status = payload.get("status") or (
        "LEAVE" if check_in is None else ("LATE" if late_minutes > 0 else "NORMAL")
    )
    now = now_text()
    with connection() as conn:
        if conn.execute("SELECT 1 FROM employee WHERE emp_id = ?", (emp_id,)).fetchone() is None:
            raise ApiError(400, f"员工不存在：{emp_id}")
        conn.execute(
            "INSERT INTO attendance(emp_id, work_date, check_in, check_out, work_hours, late_minutes, "
            "status, location, remark, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (
                emp_id, work_date_text,
                check_in.strftime("%Y-%m-%d %H:%M:%S") if check_in else None,
                check_out.strftime("%Y-%m-%d %H:%M:%S") if check_out else None,
                work_hours, late_minutes, status,
                payload.get("location") or "上海总部", payload.get("remark"), now,
            ),
        )
        attendance_id = conn.execute("SELECT last_insert_rowid()").fetchone()[0]
        row = conn.execute(
            "SELECT a.*, e.name AS employee_name FROM attendance a "
            "LEFT JOIN employee e ON e.emp_id = a.emp_id WHERE a.id = ?",
            (attendance_id,),
        ).fetchone()
    return _attendance_dict(row)


# ============================================================ 项目


def list_projects(keyword: Optional[str], status: Optional[str], owner_emp_id: Optional[str],
                  page: int, size: int) -> Dict[str, Any]:
    where = ["1 = 1"]
    params: List[Any] = []
    if keyword:
        where.append("(project_code LIKE ? OR name LIKE ?)")
        like = f"%{keyword}%"
        params.extend([like, like])
    if status:
        where.append("status = ?")
        params.append(status)
    if owner_emp_id:
        where.append("owner_emp_id = ?")
        params.append(owner_emp_id)
    clause = " AND ".join(where)
    page, size, offset, _ = _page(page, size)
    with connection() as conn:
        total = conn.execute(f"SELECT COUNT(*) FROM project WHERE {clause}", params).fetchone()[0]
        rows = conn.execute(
            f"SELECT * FROM project WHERE {clause} ORDER BY start_date DESC LIMIT ? OFFSET ?",
            [*params, size, offset],
        ).fetchall()
    return {
        "total": total,
        "page": page,
        "size": size,
        "pages": (total + size - 1) // size,
        "list": [_project_dict(row) for row in rows],
    }


def get_project(project_code: str) -> Dict[str, Any]:
    with connection() as conn:
        row = conn.execute(
            "SELECT * FROM project WHERE project_code = ?", (project_code,)
        ).fetchone()
    if row is None:
        raise ApiError(404, f"项目不存在：{project_code}")
    return _project_dict(row)


# ============================================================ 报表


def _month_keys(end: date, count: int) -> List[str]:
    keys: List[str] = []
    year, month = end.year, end.month
    for _ in range(count):
        keys.append(f"{year:04d}-{month:02d}")
        month -= 1
        if month == 0:
            month = 12
            year -= 1
    return list(reversed(keys))


def overview() -> Dict[str, Any]:
    current = now_dt()
    with connection() as conn:
        def scalar(sql: str, params: Sequence[Any] = ()) -> Any:
            return conn.execute(sql, params).fetchone()[0]

        counts = {
            "employees": scalar("SELECT COUNT(*) FROM employee WHERE active = 1"),
            "departments": scalar("SELECT COUNT(*) FROM department"),
            "customers": scalar("SELECT COUNT(*) FROM customer WHERE deleted = 0"),
            "orders": scalar("SELECT COUNT(*) FROM sales_order"),
            "projects": scalar("SELECT COUNT(*) FROM project"),
            "attendanceRows": scalar("SELECT COUNT(*) FROM attendance"),
        }
        order_stats = conn.execute(
            "SELECT COUNT(*) AS count, COALESCE(SUM(amount), 0) AS total, "
            "COALESCE(AVG(amount), 0) AS avg, "
            "COALESCE(SUM(CASE WHEN paid = 1 THEN amount ELSE 0 END), 0) AS paid "
            "FROM sales_order WHERE status <> 'CANCELLED'"
        ).fetchone()
        status_rows = conn.execute(
            "SELECT status, COUNT(*) AS count, COALESCE(SUM(amount), 0) AS amount "
            "FROM sales_order GROUP BY status ORDER BY count DESC"
        ).fetchall()
        top_customers = conn.execute(
            "SELECT id AS customerId, customer_code AS customerCode, name AS customerName, "
            "order_count AS orderCount, total_amount AS totalAmount FROM customer "
            "WHERE deleted = 0 ORDER BY total_amount DESC LIMIT 5"
        ).fetchall()
        monthly: List[Dict[str, Any]] = []
        for key in _month_keys(current.date(), 6):
            row = conn.execute(
                "SELECT COUNT(*) AS count, COALESCE(SUM(amount), 0) AS amount "
                "FROM sales_order WHERE order_date LIKE ? AND status <> 'CANCELLED'",
                (f"{key}%",),
            ).fetchone()
            monthly.append({
                "month": key,
                "orderCount": row["count"],
                "amount": round(row["amount"], 2),
            })
    return {
        "serverTime": current.strftime("%Y-%m-%d %H:%M:%S"),
        "serverDate": current.date().isoformat(),
        "weekday": weekday_cn(current.date()),
        "epochMillis": int(current.timestamp() * 1000),
        "counts": counts,
        "orderStats": {
            "count": order_stats["count"],
            "totalAmount": round(order_stats["total"], 2),
            "avgAmount": round(order_stats["avg"], 2),
            "paidAmount": round(order_stats["paid"], 2),
            "unpaidAmount": round(order_stats["total"] - order_stats["paid"], 2),
        },
        "statusDistribution": [
            {"status": row["status"], "count": row["count"], "amount": round(row["amount"], 2)}
            for row in status_rows
        ],
        "monthlySeries": monthly,
        "topCustomers": [
            {
                "customerId": row["customerId"],
                "customerCode": row["customerCode"],
                "customerName": row["customerName"],
                "orderCount": row["orderCount"],
                "totalAmount": round(row["totalAmount"], 2),
            }
            for row in top_customers
        ],
        "typeSamples": {
            "integer": counts["orders"],
            "decimal": round(order_stats["avg"], 2),
            "string": "nway-mock-business",
            "array": ["electronics", "machinery", "network"],
            "object": {"region": "华东", "currency": "CNY"},
            "boolean": True,
            "date": current.date().isoformat(),
            "datetime": current.strftime("%Y-%m-%d %H:%M:%S"),
            "nullValue": None,
        },
    }


def order_summary(start_date: Optional[str], end_date: Optional[str]) -> Dict[str, Any]:
    today = date.today()
    end = parse_date(end_date, "endDate") if end_date else today
    start = parse_date(start_date, "startDate") if start_date else (end - timedelta(days=29))
    if start > end:
        raise ApiError(400, "startDate 不能晚于 endDate")
    if (end - start).days > 90:
        raise ApiError(400, "日期区间不能超过 90 天")
    start_text, end_text = start.isoformat(), end.isoformat()
    with connection() as conn:
        totals = conn.execute(
            "SELECT COUNT(*) AS count, "
            "COALESCE(SUM(CASE WHEN status <> 'CANCELLED' THEN amount ELSE 0 END), 0) AS amount, "
            "COALESCE(AVG(CASE WHEN status <> 'CANCELLED' THEN amount END), 0) AS avg, "
            "COALESCE(SUM(CASE WHEN status = 'CANCELLED' THEN 1 ELSE 0 END), 0) AS cancelled "
            "FROM sales_order WHERE order_date BETWEEN ? AND ?",
            (start_text, end_text),
        ).fetchone()
        status_rows = conn.execute(
            "SELECT status, COUNT(*) AS count, COALESCE(SUM(amount), 0) AS amount "
            "FROM sales_order WHERE order_date BETWEEN ? AND ? GROUP BY status ORDER BY count DESC",
            (start_text, end_text),
        ).fetchall()
        daily_rows = conn.execute(
            "SELECT order_date, COUNT(*) AS count, COALESCE(SUM(amount), 0) AS amount "
            "FROM sales_order WHERE order_date BETWEEN ? AND ? AND status <> 'CANCELLED' "
            "GROUP BY order_date",
            (start_text, end_text),
        ).fetchall()
        customer_rows = conn.execute(
            "SELECT customer_id, customer_name, COUNT(*) AS count, COALESCE(SUM(amount), 0) AS amount "
            "FROM sales_order WHERE order_date BETWEEN ? AND ? AND status <> 'CANCELLED' "
            "GROUP BY customer_id, customer_name ORDER BY amount DESC LIMIT 5",
            (start_text, end_text),
        ).fetchall()
        item_rows = conn.execute(
            "SELECT items FROM sales_order WHERE order_date BETWEEN ? AND ? AND status <> 'CANCELLED'",
            (start_text, end_text),
        ).fetchall()

    daily_map = {row["order_date"]: row for row in daily_rows}
    daily_series: List[Dict[str, Any]] = []
    cursor = start
    while cursor <= end:
        key = cursor.isoformat()
        row = daily_map.get(key)
        daily_series.append({
            "date": key,
            "orderCount": row["count"] if row else 0,
            "amount": round(row["amount"], 2) if row else 0.0,
        })
        cursor += timedelta(days=1)

    item_map: Dict[str, Dict[str, Any]] = {}
    for row in item_rows:
        for item in json_value(row["items"], []):
            key = item.get("sku") or item.get("name") or "unknown"
            target = item_map.setdefault(key, {
                "sku": item.get("sku"),
                "name": item.get("name"),
                "qty": 0,
                "amount": 0.0,
            })
            target["qty"] += int(item.get("qty") or 0)
            target["amount"] = round(target["amount"] + float(item.get("amount") or 0), 2)
    top_items = sorted(item_map.values(), key=lambda item: item["amount"], reverse=True)[:5]

    return {
        "startDate": start_text,
        "endDate": end_text,
        "orderCount": totals["count"],
        "validOrderCount": totals["count"] - totals["cancelled"],
        "cancelledOrderCount": totals["cancelled"],
        "totalAmount": round(totals["amount"], 2),
        "avgAmount": round(totals["avg"], 2),
        "statusDistribution": [
            {"status": row["status"], "count": row["count"], "amount": round(row["amount"], 2)}
            for row in status_rows
        ],
        "dailySeries": daily_series,
        "topCustomers": [
            {
                "customerId": row["customer_id"],
                "customerName": row["customer_name"],
                "orderCount": row["count"],
                "amount": round(row["amount"], 2),
            }
            for row in customer_rows
        ],
        "topItems": top_items,
    }


# ============================================================ 选项


def get_options(kind: str) -> List[Dict[str, Any]]:
    kind = (kind or "").strip()
    fixed: Dict[str, List[Tuple[str, str]]] = {
        "customer-level": [("战略客户", "STRATEGIC"), ("重点客户", "KEY"), ("普通客户", "NORMAL")],
        "order-status": [
            ("草稿", "DRAFT"), ("已提交", "SUBMITTED"), ("已支付", "PAID"),
            ("已发货", "SHIPPED"), ("已完成", "COMPLETED"), ("已取消", "CANCELLED"),
        ],
        "pay-method": [
            ("银行转账", "BANK_TRANSFER"), ("支付宝", "ALIPAY"),
            ("微信支付", "WECHAT"), ("现金", "CASH"),
        ],
        "attendance-status": [("正常", "NORMAL"), ("迟到", "LATE"), ("请假", "LEAVE"), ("外勤", "FIELD")],
        "project-status": [("进行中", "RUNNING"), ("已完成", "DONE"), ("已暂停", "PAUSED")],
    }
    if kind in fixed:
        return [{"label": label, "value": value} for label, value in fixed[kind]]
    if kind == "departments":
        with connection() as conn:
            rows = conn.execute("SELECT code, name FROM department ORDER BY code").fetchall()
        return [{"label": row["name"], "value": row["code"]} for row in rows]
    if kind == "employees":
        with connection() as conn:
            rows = conn.execute(
                "SELECT emp_id, name, dept_name FROM employee WHERE active = 1 ORDER BY emp_id"
            ).fetchall()
        return [
            {"label": f"{row['name']}（{row['emp_id']}）", "value": row["emp_id"],
             "extra": {"deptName": row["dept_name"]}}
            for row in rows
        ]
    raise ApiError(404, f"未知选项类型：{kind}")


# ============================================================ 登录用户


def find_user(username: str) -> Optional[sqlite3.Row]:
    with connection() as conn:
        return conn.execute(
            "SELECT * FROM mock_user WHERE username = ?", (username,)
        ).fetchone()


def touch_login(username: str) -> None:
    with connection() as conn:
        conn.execute(
            "UPDATE mock_user SET last_login_at = ?, login_count = login_count + 1 "
            "WHERE username = ?",
            (now_text(), username),
        )


def user_profile(username: str) -> Optional[sqlite3.Row]:
    with connection() as conn:
        return conn.execute(
            "SELECT * FROM mock_user WHERE username = ?", (username,)
        ).fetchone()


def update_user_password(username: str, password: str) -> None:
    salt, password_hash = hash_password(password)
    with connection() as conn:
        conn.execute(
            "UPDATE mock_user SET password_salt = ?, password_hash = ? WHERE username = ?",
            (salt, password_hash, username),
        )


def insert_auth_log(username: Optional[str], success: bool, reason: Optional[str], remote: str) -> None:
    with connection() as conn:
        conn.execute(
            "INSERT INTO auth_log(ts, username, success, reason, remote) VALUES (?, ?, ?, ?, ?)",
            (now_text(), username, 1 if success else 0, reason, remote),
        )


# ============================================================ 请求日志与健康检查


def insert_request_log(method: str, path: str, status: int, code: Optional[int],
                       latency_ms: int, remote: str, request_body: str,
                       response_preview: str) -> None:
    with connection() as conn:
        conn.execute(
            "INSERT INTO request_log(ts, method, path, status, code, latency_ms, remote, "
            "request_body, response_preview) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (now_text(), method, path, status, code, latency_ms, remote,
             request_body[:500], response_preview[:400]),
        )


def list_request_logs(limit: int) -> List[Dict[str, Any]]:
    limit = min(200, max(1, int(limit or 20)))
    with connection() as conn:
        rows = conn.execute(
            "SELECT * FROM request_log ORDER BY id DESC LIMIT ?", (limit,)
        ).fetchall()
    return [
        {
            "id": row["id"],
            "ts": row["ts"],
            "method": row["method"],
            "path": row["path"],
            "status": row["status"],
            "code": row["code"],
            "latencyMs": row["latency_ms"],
            "remote": row["remote"],
            "requestBody": row["request_body"],
            "responsePreview": row["response_preview"],
        }
        for row in rows
    ]


def db_stats() -> Dict[str, Any]:
    with connection() as conn:
        counts = {
            "employees": conn.execute("SELECT COUNT(*) FROM employee").fetchone()[0],
            "departments": conn.execute("SELECT COUNT(*) FROM department").fetchone()[0],
            "customers": conn.execute("SELECT COUNT(*) FROM customer WHERE deleted = 0").fetchone()[0],
            "orders": conn.execute("SELECT COUNT(*) FROM sales_order").fetchone()[0],
            "payments": conn.execute("SELECT COUNT(*) FROM payment_record").fetchone()[0],
            "attendance": conn.execute("SELECT COUNT(*) FROM attendance").fetchone()[0],
            "projects": conn.execute("SELECT COUNT(*) FROM project").fetchone()[0],
            "users": conn.execute("SELECT COUNT(*) FROM mock_user").fetchone()[0],
            "requestLogs": conn.execute("SELECT COUNT(*) FROM request_log").fetchone()[0],
        }
    size = DB_PATH.stat().st_size if DB_PATH.exists() else 0
    return {"sqlite": str(DB_PATH), "sizeBytes": size, "counts": counts}
