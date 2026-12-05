#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""nway-system 构建脚本：宿主机打包前后端产物 + 构建 Docker 镜像。

运行后按提示交互选择是否全量发布、构建完成后是否重启容器：
  - 全量发布：重建目标数据库并执行 db 初始化脚本，再打包前后端、构建镜像并重启容器；
  - 非全量构建：跳过数据库重建，仅打包并构建镜像（可选择是否重启容器）。

若脚本所在目录存在 application-docker.yml，会自动将其复制到后端 resources 目录参与构建；
该替换仅在本次构建中生效，构建结束（无论成功失败）都会自动还原源文件。

示例：
  python build.py
  python build.py --local-config application-docker.yml
  python build.py --image nway-system:1.0.0 --no-cache
  python build.py --skip-frontend
"""

import argparse
import os
import shutil
import subprocess
import sys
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
MYSQL_CLIENT_IMAGE = "mariadb:11"

CONTAINER_NAME = "nway-system"
CONTAINER_PORT = 80
HOST_PORT = 80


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


def mysql_command(root: bool) -> List[str]:
    user = DB_ROOT_USER if root else DB_USER
    args = ["-h", DB_HOST, "-P", str(DB_PORT), "-u", user,
            "--default-character-set=utf8mb4"]
    client = shutil.which("mysql") or shutil.which("mariadb")
    if client:
        return [client] + args
    # 本机未安装 mysql 客户端时，复用 Docker 中的 mariadb 客户端执行 SQL
    docker = find_tool("docker")
    return [docker, "run", "--rm", "-i", "-e", "MYSQL_PWD",
            MYSQL_CLIENT_IMAGE, "mysql"] + args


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
            sys.exit("[build] root 与业务账号均无法连接 {}:{}，请检查数据库地址、root 远程访问权限与密码".format(
                DB_HOST, DB_PORT))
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


def restart_container(image: str) -> None:
    docker = find_tool("docker")
    exists = subprocess.run(
        [docker, "inspect", CONTAINER_NAME],
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
    ).returncode == 0
    if exists:
        log("移除已有容器：{}".format(CONTAINER_NAME))
        run([docker, "rm", "-f", CONTAINER_NAME], ROOT)

    log("启动容器：{}（端口 {} -> {}）".format(CONTAINER_NAME, HOST_PORT, CONTAINER_PORT))
    run([docker, "run", "-d", "--name", CONTAINER_NAME, "--restart", "unless-stopped",
         "-p", "{}:{}".format(HOST_PORT, CONTAINER_PORT), image], ROOT)

    status = subprocess.run(
        [docker, "inspect", "-f", "{{.State.Status}}", CONTAINER_NAME],
        capture_output=True, text=True,
    )
    state = status.stdout.strip() if status.returncode == 0 else "unknown"
    if state != "running":
        sys.exit("[build] 容器未处于 running 状态（当前：{}），请执行 docker logs {} 查看".format(
            state, CONTAINER_NAME))
    log("容器已启动：http://localhost:{}".format(HOST_PORT))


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
