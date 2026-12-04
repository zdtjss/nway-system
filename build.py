#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""nway-system 构建脚本：宿主机打包前后端产物 + 构建 Docker 镜像。

若脚本所在目录存在 application-docker.yml，会自动将其复制到后端 resources 目录参与构建；
该替换仅在本次构建中生效，构建结束（无论成功失败）都会自动还原源文件。

示例：
  python build.py
  python build.py --local-config application-docker.yml
  python build.py --image nway-system:1.0.0 --no-cache
  python build.py --skip-frontend
"""

import argparse
import shutil
import subprocess
import sys
from pathlib import Path
from typing import Optional, Sequence

ROOT = Path(__file__).resolve().parent
SERVICE_DIR = ROOT / "nway-system-service"
WEB_DIR = ROOT / "nway-system-web"
DOCKER_YML = SERVICE_DIR / "nway-system-server" / "src" / "main" / "resources" / "application-docker.yml"
AUTO_DOCKER_CONFIG = ROOT / "application-docker.yml"
BACKEND_JAR = SERVICE_DIR / "nway-system-server" / "target" / "nway-system-server-1.0.0.jar"
WEB_DIST = WEB_DIR / "dist"


def log(message: str) -> None:
    print("\n[build] " + message, flush=True)


def find_tool(name: str) -> str:
    path = shutil.which(name)
    if not path:
        sys.exit("[build] 未找到命令 {}，请先安装并加入 PATH".format(name))
    return path


def run(cmd: Sequence[str], cwd: Path) -> None:
    log("执行：{}  (cwd={})".format(" ".join(str(part) for part in cmd), cwd))
    try:
        subprocess.run(list(cmd), cwd=str(cwd), check=True)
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


def main() -> None:
    parser = argparse.ArgumentParser(
        description="打包 nway-system 前后端并构建 Docker 镜像",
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

    if not args.skip_backend:
        build_backend(local_config)
    if not args.skip_frontend:
        build_frontend()

    build_image(args.image, args.no_cache)
    log("完成：镜像 {}，运行示例：docker run -d -p 80:80 --name nway-system {}".format(
        args.image, args.image))


if __name__ == "__main__":
    main()
