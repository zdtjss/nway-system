#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""nway-system 构建脚本：宿主机打包前后端产物 + 构建 Docker 镜像。

运行后按提示交互选择是否全量发布、构建完成后是否重启容器：
  - 全量发布：重建目标数据库并执行 db 初始化脚本，再打包前后端、构建镜像并重启容器；
  - 非全量构建：跳过数据库重建，仅打包并构建镜像（可选择是否重启容器）。

容器内 Nginx 同时监听 HTTP 80（/health 与 HTTPS 跳转）和 HTTPS 443，
宿主机同时发布 80 与 443；访问 HTTP 80 会自动 301 跳转到 HTTPS（/health 除外）；
HTTPS 使用 certs/nway.top.crt|key（自签 10 年，CN/SAN=nway.top），
缺失时会自动生成（优先宿主机 openssl，未安装时回退到 docker），证书不入库。

重启容器后通过容器内 Actuator 健康检查（/nway-system/actuator/health）确认启动成功；
3 分钟内未通过则报错退出，容器保留不清理，便于执行 docker logs 查看完整日志。

若脚本所在目录存在 application-docker.yml，会自动将其复制到后端 resources 目录参与构建；
该替换仅在本次构建中生效，构建结束（无论成功失败）都会自动还原源文件。

示例：
  python build.py
  python build.py --local-config application-docker.yml
  python build.py --image nway-system:1.0.0 --no-cache
  python build.py --skip-frontend
"""

import argparse
import json
import os
import shutil
import subprocess
import sys
import time
from pathlib import Path
from typing import List, Optional, Sequence

ROOT = Path(__file__).resolve().parent
SERVICE_DIR = ROOT / "nway-system-service"
WEB_DIR = ROOT / "nway-system-web"
DOCKER_YML = SERVICE_DIR / "nway-system-server" / "src" / "main" / "resources" / "application-docker.yml"
AUTO_DOCKER_CONFIG = ROOT / "application-docker.yml"
BACKEND_JAR = SERVICE_DIR / "nway-system-server" / "target" / "nway-system-server-1.0.0.jar"
WEB_DIST = WEB_DIR / "dist"
DB_DIR = SERVICE_DIR / "db"

# 全量发布使用的数据库连接信息（与 application-docker.yml 默认值保持一致）
DB_HOST = "192.168.56.105"
DB_PORT = 3306
DB_NAME = "nway_system_docker"
DB_USER = "nway_system_docker"
DB_PASSWORD = "Nway123"
DB_ROOT_USER = "root"
DB_ROOT_PASSWORD = "Nway123"
# docker ps 中运行 MariaDB 的容器名与镜像（本机无 mysql 客户端时复用该容器执行 SQL）
DB_CONTAINER_NAME = "mysql"
MYSQL_CLIENT_IMAGE = "mariadb:12"

CONTAINER_NAME = "nway-system"
HTTP_HOST_PORT = 80
HTTP_CONTAINER_PORT = 80
HTTPS_HOST_PORT = 443
HTTPS_CONTAINER_PORT = 443

# JWT 私钥加密主密钥（AES-GCM，任意长度，内部 SHA-256 派生）。
# 必须在首次 docker 启动前固定：库中已生成的 JWT 私钥用它加密，修改后旧私钥将无法解密。
# 多实例部署必须一致；生产环境请用 k8s Secret 或 -e 覆盖，不要沿用这里的演示值。
JWT_CRYPTO_KEY = os.environ.get("JWT_CRYPTO_KEY", "06MQG3AZ9traINk//IQA+TRu/6aVqHJwzarAY4VzjH4=")

# HTTPS 证书：演示环境由构建脚本生成（自签 10 年，CN/SAN=nway.top），certs/ 不入库
CERT_DIR = ROOT / "certs"
CERT_FILE = CERT_DIR / "nway.top.crt"
CERT_KEY_FILE = CERT_DIR / "nway.top.key"

# 后端 Actuator 健康检查仅在容器内 127.0.0.1:9081 提供（context-path=/nway-system），
# 宿主机通过 docker exec 调用容器内 curl 检查；3 分钟内未通过则报错退出并保留容器
HEALTH_URL = "http://127.0.0.1:9081/nway-system/actuator/health"
HEALTH_TIMEOUT_SECONDS = 180
HEALTH_INTERVAL_SECONDS = 3


def log(message: str) -> None:
    print("\n[build] " + message, flush=True)


def find_tool(name: str) -> str:
    path = shutil.which(name)
    if not path:
        sys.exit("[build] 未找到命令 {}，请先安装并加入 PATH".format(name))
    return path


def confirm(prompt: str, default: bool) -> bool:
    hint = "[Y/n]" if default else "[y/N]"
    while True:
        try:
            answer = input("{} {}: ".format(prompt, hint)).strip().lower()
        except EOFError:
            return default
        if not answer:
            return default
        if answer in ("y", "yes", "是"):
            return True
        if answer in ("n", "no", "否"):
            return False
        print("请输入 y 或 n")


def run(cmd: Sequence[str], cwd: Path, stdin=None,
        input_bytes: Optional[bytes] = None, env: Optional[dict] = None) -> None:
    log("执行：{}  (cwd={})".format(" ".join(str(part) for part in cmd), cwd))
    try:
        subprocess.run(list(cmd), cwd=str(cwd), check=True,
                       stdin=stdin, input=input_bytes, env=env)
    except FileNotFoundError:
        sys.exit("[build] 无法执行：{}".format(cmd[0]))
    except subprocess.CalledProcessError as exc:
        sys.exit("[build] 命令执行失败（exit={}）：{}".format(
            exc.returncode, " ".join(str(part) for part in cmd)))


def build_backend(local_config: Optional[Path]) -> None:
    mvn = find_tool("mvn")
    command = [mvn, "-pl", "nway-system-server", "-am", "clean", "package", "-DskipTests"]

    if local_config is None:
        run(command, SERVICE_DIR)
        return

    if not local_config.is_file():
        sys.exit("[build] 指定的配置文件不存在：{}".format(local_config))

    backup = DOCKER_YML.read_bytes() if DOCKER_YML.is_file() else None
    log("构建期间替换 application-docker.yml：{}".format(local_config))
    DOCKER_YML.write_bytes(local_config.read_bytes())
    try:
        run(command, SERVICE_DIR)
    finally:
        if backup is None:
            DOCKER_YML.unlink(missing_ok=True)
        else:
            DOCKER_YML.write_bytes(backup)
        log("已还原 application-docker.yml 源文件")


def container_running(docker: str, name: str) -> bool:
    result = subprocess.run(
        [docker, "inspect", "-f", "{{.State.Running}}", name],
        stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True,
    )
    return result.returncode == 0 and result.stdout.strip() == "true"


def mysql_command(root: bool) -> List[str]:
    user = DB_ROOT_USER if root else DB_USER
    args = ["-h", DB_HOST, "-P", str(DB_PORT), "-u", user,
            "--default-character-set=utf8mb4"]
    client = shutil.which("mysql") or shutil.which("mariadb")
    if client:
        return [client] + args
    docker = find_tool("docker")
    # 本机未安装 mysql 客户端时，优先复用已在运行的 MariaDB 容器（docker ps 中的 mysql），
    # 通过容器内的客户端与本地 socket 执行 SQL，无需额外镜像和网络配置
    if container_running(docker, DB_CONTAINER_NAME):
        return [docker, "exec", "-i", "-e", "MYSQL_PWD", DB_CONTAINER_NAME,
                "mariadb", "-u", user, "--default-character-set=utf8mb4"]
    # 未找到运行中的数据库容器时，临时启动 mariadb 客户端容器直连 DB_HOST
    return [docker, "run", "--rm", "-i", "-e", "MYSQL_PWD", MYSQL_CLIENT_IMAGE, "mariadb"] + args


def mysql_env(root: bool) -> dict:
    env = dict(os.environ)
    env["MYSQL_PWD"] = DB_ROOT_PASSWORD if root else DB_PASSWORD
    return env


def mysql_can_connect(root: bool) -> bool:
    result = subprocess.run(
        mysql_command(root) + ["-e", "SELECT 1"],
        cwd=str(ROOT), env=mysql_env(root), stdin=subprocess.DEVNULL,
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
    )
    return result.returncode == 0


def run_mysql(root: bool = False, database: Optional[str] = None,
              sql: Optional[str] = None, sql_file: Optional[Path] = None) -> None:
    command = mysql_command(root)
    if database:
        command.append(database)
    env = mysql_env(root)
    if sql_file is not None:
        with sql_file.open("rb") as handle:
            run(command, ROOT, stdin=handle, env=env)
    else:
        run(command, ROOT, input_bytes=(sql or "").encode("utf-8"), env=env)


def init_database() -> None:
    if not DB_DIR.is_dir():
        sys.exit("[build] 未找到数据库脚本目录：{}".format(DB_DIR))
    scripts = sorted(DB_DIR.glob("[0-9][0-9]_*.sql"))
    if not scripts:
        sys.exit("[build] 未找到初始化 SQL：{}".format(DB_DIR / "[0-9][0-9]_*.sql"))

    log("全量发布：重建数据库 {}（{}:{}）".format(DB_NAME, DB_HOST, DB_PORT))

    if mysql_can_connect(True):
        reset_sql = (
            "CREATE USER IF NOT EXISTS '{user}'@'%' IDENTIFIED BY '{password}';\n"
            "ALTER USER '{user}'@'%' IDENTIFIED BY '{password}';\n"
            "DROP DATABASE IF EXISTS `{db}`;\n"
            "CREATE DATABASE `{db}` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;\n"
            "GRANT ALL PRIVILEGES ON `{db}`.* TO '{user}'@'%';\n"
            "FLUSH PRIVILEGES;\n"
        ).format(user=DB_USER, password=DB_PASSWORD, db=DB_NAME)
        run_mysql(root=True, sql=reset_sql)
    else:
        log("root 远程连接不可用，尝试使用业务账号 {} 重建数据库".format(DB_USER))
        if not mysql_can_connect(False):
            sys.exit("[build] root 与业务账号均无法连接 {}:{}，请检查数据库地址、root 远程访问权限与密码".format(DB_HOST, DB_PORT))
        reset_sql = (
            "DROP DATABASE IF EXISTS `{db}`;\n"
            "CREATE DATABASE `{db}` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;\n"
        ).format(db=DB_NAME)
        run_mysql(sql=reset_sql)

    log("数据库与业务用户已就绪，开始执行初始化 SQL")
    for script in scripts:
        log("执行 SQL：{}".format(script.name))
        run_mysql(database=DB_NAME, sql_file=script)
    log("数据库初始化完成，共执行 {} 个脚本".format(len(scripts)))


def build_frontend() -> None:
    npm = find_tool("npm")
    if not (WEB_DIR / "node_modules").is_dir():
        log("未发现 node_modules，先执行 npm install")
        run([npm, "install"], WEB_DIR)
    run([npm, "run", "build"], WEB_DIR)


def ensure_certs() -> None:
    """确保存在演示用自签证书：缺失时自动生成，已存在则复用。

    优先使用宿主机 openssl；未安装时回退到 docker（alpine/openssl）执行，
    生成的证书在 certs/ 目录下，不纳入版本管理。
    """
    if CERT_FILE.is_file() and CERT_KEY_FILE.is_file():
        log("复用已有自签证书：{}".format(CERT_DIR))
        return

    CERT_DIR.mkdir(parents=True, exist_ok=True)
    common = ["req", "-x509", "-newkey", "rsa:2048", "-sha256", "-nodes",
              "-days", "3650", "-subj", "/CN=nway.top",
              "-addext", "subjectAltName=DNS:nway.top"]
    openssl = shutil.which("openssl")
    if openssl:
        run([openssl] + common +
            ["-keyout", str(CERT_KEY_FILE), "-out", str(CERT_FILE)], ROOT)
    else:
        docker = find_tool("docker")
        run([docker, "run", "--rm", "-v", "{}:/certs".format(CERT_DIR),
             "alpine/openssl"] + common +
            ["-keyout", "/certs/nway.top.key", "-out", "/certs/nway.top.crt"], ROOT)
    log("已生成演示用自签证书（10 年，CN/SAN=nway.top）：{}".format(CERT_DIR))


def build_image(image: str, no_cache: bool) -> None:
    if not BACKEND_JAR.is_file():
        sys.exit("[build] 缺少后端产物：{}（请先构建后端）".format(BACKEND_JAR))
    if not WEB_DIST.is_dir():
        sys.exit("[build] 缺少前端产物：{}（请先构建前端）".format(WEB_DIST))

    docker = find_tool("docker")
    command = [docker, "build", "-t", image]
    if no_cache:
        command.append("--no-cache")
    command.append(".")
    run(command, ROOT)


def container_health_ok(docker: str) -> bool:
    # 1) 后端 Actuator（容器内直连 9081）
    result = subprocess.run(
        [docker, "exec", CONTAINER_NAME, "curl", "-fsS", "--max-time", "5", HEALTH_URL],
        stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True,
    )
    if result.returncode != 0:
        return False
    try:
        if json.loads(result.stdout).get("status") != "UP":
            return False
    except ValueError:
        return False
    # 2) Nginx HTTPS 入口（自签证书，-k 跳过链校验但校验 TLS 握手）
    frontend = subprocess.run(
        [docker, "exec", CONTAINER_NAME, "curl", "-fsSk", "--max-time", "5", "https://127.0.0.1/health"],
        stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True,
    )
    return frontend.returncode == 0 and frontend.stdout.strip() == "OK"


def print_container_logs(docker: str, tail: int = 50) -> None:
    result = subprocess.run(
        [docker, "logs", "--tail", str(tail), CONTAINER_NAME],
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        text=True, encoding="utf-8", errors="replace",
    )
    if result.returncode == 0 and result.stdout.strip():
        log("容器最近 {} 行日志：\n{}".format(tail, result.stdout.rstrip()))


def restart_container(image: str) -> None:
    docker = find_tool("docker")
    exists = subprocess.run(
        [docker, "inspect", CONTAINER_NAME],
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
    ).returncode == 0
    if exists:
        log("移除已有容器：{}".format(CONTAINER_NAME))
        run([docker, "rm", "-f", CONTAINER_NAME], ROOT)

    log("启动容器：{}（HTTP {}->{}，HTTPS {}->{}）".format(
        CONTAINER_NAME, HTTP_HOST_PORT, HTTP_CONTAINER_PORT,
        HTTPS_HOST_PORT, HTTPS_CONTAINER_PORT))
    run([docker, "run", "-d", "--name", CONTAINER_NAME, "--restart", "unless-stopped",
         "-p", "{}:{}".format(HTTP_HOST_PORT, HTTP_CONTAINER_PORT),
         "-p", "{}:{}".format(HTTPS_HOST_PORT, HTTPS_CONTAINER_PORT),
         "-e", "JWT_CRYPTO_KEY=" + JWT_CRYPTO_KEY, image], ROOT)

    status = subprocess.run(
        [docker, "inspect", "-f", "{{.State.Status}}", CONTAINER_NAME],
        capture_output=True, text=True,
    )
    state = status.stdout.strip() if status.returncode == 0 else "unknown"
    if state != "running":
        print_container_logs(docker)
        sys.exit("[build] 容器未处于 running 状态（当前：{}），容器已保留，请执行 docker logs {} 查看".format(
            state, CONTAINER_NAME))

    log("容器已启动：http://localhost:{}（自动跳转 https://localhost:{}），开始健康检查".format(
        HTTP_HOST_PORT, HTTPS_HOST_PORT))
    deadline = time.monotonic() + HEALTH_TIMEOUT_SECONDS
    while time.monotonic() < deadline:
        if container_health_ok(docker):
            log("健康检查通过，服务启动成功：http://localhost:{} -> https://localhost:{}".format(
                HTTP_HOST_PORT, HTTPS_HOST_PORT))
            return
        time.sleep(HEALTH_INTERVAL_SECONDS)

    log("健康检查在 {} 秒内未通过".format(HEALTH_TIMEOUT_SECONDS))
    print_container_logs(docker)
    sys.exit("[build] 服务启动失败，容器已保留，请执行 docker logs {} 查看完整日志".format(CONTAINER_NAME))


def main() -> None:
    parser = argparse.ArgumentParser(
        description="打包 nway-system 前后端并构建/部署 Docker 镜像",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog=__doc__,
    )
    parser.add_argument(
        "--local-config",
        type=Path,
        help="用于替换后端 application-docker.yml 的文件路径（仅构建期间生效，结束后自动还原）；"
             "未指定时会自动使用脚本目录下的 application-docker.yml",
    )
    parser.add_argument(
        "--image",
        default="nway-system:latest",
        help="镜像名称与标签，默认 nway-system:latest",
    )
    parser.add_argument("--skip-backend", action="store_true", help="跳过后端打包")
    parser.add_argument("--skip-frontend", action="store_true", help="跳过前端打包")
    parser.add_argument("--no-cache", action="store_true", help="docker build 使用 --no-cache")
    args = parser.parse_args()

    if args.skip_backend and args.local_config:
        parser.error("--local-config 需要执行后端打包，不能与 --skip-backend 同时使用")

    ensure_certs()

    local_config = args.local_config.resolve() if args.local_config else None
    if local_config is None and AUTO_DOCKER_CONFIG.is_file():
        local_config = AUTO_DOCKER_CONFIG.resolve()
        log("检测到 {}，构建期间将复制到后端 resources".format(AUTO_DOCKER_CONFIG))

    full_release = confirm("是否全量发布（重建数据库并执行 db 初始化 SQL）", default=False)
    restart = confirm("构建完成后是否重启/唤起 Docker 容器", default=True)

    if full_release:
        init_database()

    if not args.skip_backend:
        build_backend(local_config)
    if not args.skip_frontend:
        build_frontend()

    build_image(args.image, args.no_cache)
    if restart:
        restart_container(args.image)
    else:
        log("未重启容器")
    log("完成：镜像 {}".format(args.image))


if __name__ == "__main__":
    main()
