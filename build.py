#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""nway-system 构建脚本：本地打包前后端产物，传输到远程主机构建并启动 Docker 镜像。

远程构建主机（Debian）：
  - SSH：lab@192.168.56.105（密码 1，可用环境变量 REMOTE_PASSWORD 覆盖）；
  - 构建上下文目录：/data/workspace/nway-system/dist；
  - Docker 操作统一通过 `su - root` 切换 root 执行（root 密码默认 1，
    可用环境变量 REMOTE_ROOT_PASSWORD 覆盖）。

所有选项均在运行时按提示交互确认，直接回车使用默认值：
  - 镜像名称与标签（默认 nway-system:latest）；
  - 是否全量发布：重建目标数据库并执行 db 初始化脚本；
  - 是否跳过后端 / 前端打包：跳过时复用已有产物；
  - 构建期间是否替换 application-docker.yml；
  - docker build 是否使用 --no-cache；
  - 构建完成后是否重启/唤起容器。

容器内 Nginx 同时监听 HTTP 80（/health 与 HTTPS 跳转）和 HTTPS 443，
宿主机同时发布 80 与 443；访问 HTTP 80 会自动 301 跳转到 HTTPS（/health 除外）；
HTTPS 使用 certs/nway.top.crt|key（自签 10 年，CN/SAN=nway.top），
缺失时会自动生成（优先宿主机 openssl，未安装时回退到远程主机 openssl/docker），证书不入库。

重启容器后通过容器内 Actuator 健康检查（/nway-system/actuator/health）确认启动成功；
3 分钟内未通过则报错退出，容器保留不清理，便于执行 docker logs 查看完整日志。

若脚本所在目录存在 application-docker.yml，默认在构建期间将其复制到后端 resources；
也可按提示输入其他路径，直接回车则不替换。该替换仅在本次构建中生效，
构建结束（无论成功失败）都会自动还原源文件。

用法：
  python build.py
"""

import json
import os
import posixpath
import re
import shlex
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

# 远程构建主机：本地打包完成后上传构建上下文，并在远程以 root 执行 docker 命令
REMOTE_HOST = os.environ.get("REMOTE_HOST", "192.168.56.105")
REMOTE_PORT = int(os.environ.get("REMOTE_PORT", "22"))
REMOTE_USER = os.environ.get("REMOTE_USER", "lab")
REMOTE_PASSWORD = os.environ.get("REMOTE_PASSWORD", "1")
REMOTE_ROOT_PASSWORD = os.environ.get("REMOTE_ROOT_PASSWORD", "1")
REMOTE_DIST_DIR = os.environ.get("REMOTE_DIST_DIR", "/data/workspace/nway-system/dist")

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
# 通过远程 docker exec 调用容器内 curl 检查；3 分钟内未通过则报错退出并保留容器
HEALTH_URL = "http://127.0.0.1:9081/nway-system/actuator/health"
HEALTH_TIMEOUT_SECONDS = 180
HEALTH_INTERVAL_SECONDS = 3


def log(message: str) -> None:
    print("\n[build] " + message, flush=True)


def redact(command: str) -> str:
    """隐藏命令中的密码等敏感信息，避免打印到构建日志。"""
    command = re.sub(r"MYSQL_PWD=\S+", "MYSQL_PWD=***", command)
    command = re.sub(r"JWT_CRYPTO_KEY=\S+", "JWT_CRYPTO_KEY=***", command)
    return command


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


def ask(prompt: str, default: str) -> str:
    try:
        answer = input("{} [{}]: ".format(prompt, default)).strip()
    except EOFError:
        return default
    return answer or default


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


class RemoteHost:
    """远程 Debian 主机操作封装：SFTP 上传 + 通过 su 切换 root 执行命令。"""

    def __init__(self) -> None:
        self.client = None
        self.sftp = None
        self._tmp_seq = 0

    def connect(self) -> None:
        try:
            import paramiko
        except ImportError:
            sys.exit("[build] 缺少依赖 paramiko，请先执行：pip install paramiko")

        client = paramiko.SSHClient()
        client.set_missing_host_key_policy(paramiko.AutoAddPolicy())
        log("连接远程主机：{}@{}:{}".format(REMOTE_USER, REMOTE_HOST, REMOTE_PORT))
        try:
            client.connect(
                REMOTE_HOST, port=REMOTE_PORT,
                username=REMOTE_USER, password=REMOTE_PASSWORD,
                timeout=10, banner_timeout=10, auth_timeout=10,
                allow_agent=False, look_for_keys=False,
            )
        except Exception as exc:
            sys.exit("[build] 连接远程主机失败：{}".format(exc))
        transport = client.get_transport()
        if transport is not None:
            transport.set_keepalive(30)
        self.client = client

    def close(self) -> None:
        if self.sftp is not None:
            try:
                self.sftp.close()
            except Exception:
                pass
            self.sftp = None
        if self.client is not None:
            try:
                self.client.close()
            except Exception:
                pass
            self.client = None

    def sftp_session(self):
        if self.sftp is None:
            self.sftp = self.client.open_sftp()
        return self.sftp

    def run_root(self, command: str, capture: bool = False,
                 check: bool = True, verbose: bool = True):
        """在远程以 root 执行命令：通过 su - root -c 并交互输入 root 密码。"""
        if verbose:
            log("远程执行（root）：{}".format(redact(command)))
        transport = self.client.get_transport()
        if transport is None:
            sys.exit("[build] 远程 SSH 连接不可用")

        chan = transport.open_session()
        chan.get_pty(width=200, height=50)
        chan.exec_command("su - root -c " + shlex.quote(command))

        auth_failed = False
        password_sent = False
        prompt_buf = bytearray()
        chunks: List[str] = []
        while True:
            if chan.recv_ready():
                data = chan.recv(65536)
                if not data:
                    if chan.exit_status_ready():
                        break
                    time.sleep(0.02)
                    continue
                if not password_sent:
                    prompt_buf.extend(data)
                    lowered = bytes(prompt_buf).lower()
                    if b"assword" in lowered or "密码".encode("utf-8") in bytes(prompt_buf):
                        chan.sendall((REMOTE_ROOT_PASSWORD + "\n").encode("utf-8"))
                        password_sent = True
                        prompt_buf.clear()
                    continue

                text = data.decode("utf-8", errors="replace").replace("\r\n", "\n")
                if not chunks:
                    lowered_text = text.lower()
                    if ("authentication failure" in lowered_text
                            or "认证失败" in text or "密码错误" in text
                            or re.search(r"(?:assword|密码)\s*[:：]\s*$", text, re.I)):
                        auth_failed = True
                        continue
                if capture:
                    chunks.append(text)
                else:
                    sys.stdout.write(text)
                    sys.stdout.flush()
                continue

            if chan.exit_status_ready():
                if chan.recv_ready():
                    continue
                break
            time.sleep(0.05)

        if auth_failed:
            chan.close()
            sys.exit("[build] 远程 root 认证失败（su root），请检查 REMOTE_ROOT_PASSWORD")
        if not password_sent:
            chan.close()
            sys.exit("[build] 远程 su root 未出现密码提示，无法执行：{}".format(redact(command)))
        code = chan.recv_exit_status()
        chan.close()
        output = "".join(chunks)
        if check and code != 0:
            sys.exit("[build] 远程命令执行失败（exit={}）：{}".format(code, redact(command)))
        return code, output

    def _makedirs(self, remote_dir: str) -> None:
        sftp = self.sftp_session()
        current = ""
        for part in remote_dir.split("/"):
            if not part:
                continue
            current += "/" + part
            try:
                sftp.stat(current)
            except IOError:
                sftp.mkdir(current)

    def upload_file(self, local: Path, remote_path: str) -> None:
        sftp = self.sftp_session()
        self._makedirs(posixpath.dirname(remote_path))
        sftp.put(str(local), remote_path)

    def upload_dir(self, local_dir: Path, remote_dir: str) -> int:
        sftp = self.sftp_session()
        self._makedirs(remote_dir)
        count = 0
        for path in sorted(local_dir.rglob("*")):
            relative = path.relative_to(local_dir).as_posix()
            target = posixpath.join(remote_dir, relative)
            if path.is_dir():
                self._makedirs(target)
            elif path.is_file():
                self._makedirs(posixpath.dirname(target))
                sftp.put(str(path), target)
                count += 1
        return count

    def download_file(self, remote_path: str, local: Path) -> None:
        sftp = self.sftp_session()
        local.parent.mkdir(parents=True, exist_ok=True)
        sftp.get(remote_path, str(local))

    def run_root_with_input(self, command: str, data: bytes,
                            capture: bool = False, check: bool = True) -> int:
        """将本地数据写入远程临时文件，再以 root 重定向作为命令标准输入。"""
        self._tmp_seq += 1
        remote_tmp = "/tmp/nway-system-build-{}-{}.sql".format(os.getpid(), self._tmp_seq)
        sftp = self.sftp_session()
        with sftp.open(remote_tmp, "wb") as handle:
            handle.write(data)
        try:
            code, _ = self.run_root(
                "{} < {}".format(command, shlex.quote(remote_tmp)),
                capture=capture, check=check)
            return code
        finally:
            try:
                sftp.remove(remote_tmp)
            except IOError:
                pass

    def docker_container_running(self, name: str) -> bool:
        code, output = self.run_root(
            "docker inspect -f {} {}".format(
                shlex.quote("{{.State.Running}}"), shlex.quote(name)),
            capture=True, check=False, verbose=False)
        return code == 0 and output.strip() == "true"


def choose_local_config(skip_backend: bool) -> Optional[Path]:
    if skip_backend:
        return None
    if AUTO_DOCKER_CONFIG.is_file():
        if not confirm("检测到 {}，是否在构建期间替换到后端 resources".format(
                AUTO_DOCKER_CONFIG.name), default=True):
            return None
        return AUTO_DOCKER_CONFIG.resolve()
    raw = input("构建期间要替换的 application-docker.yml 路径（直接回车不替换）: ").strip()
    if not raw:
        return None
    path = Path(raw).expanduser()
    if not path.is_file():
        sys.exit("[build] 指定的配置文件不存在：{}".format(path))
    return path.resolve()


def java_major(java_home: Path) -> Optional[int]:
    """读取 JDK 的 release 文件获取主版本号，读取失败返回 None。"""
    try:
        content = (java_home / "release").read_text(encoding="utf-8", errors="ignore")
    except OSError:
        return None
    match = re.search(r'JAVA_VERSION="(\d+)', content)
    return int(match.group(1)) if match else None


def resolve_java_home() -> Path:
    """定位 JDK 21+：项目以 Java 21 为目标，且 -proc:full 在 JDK 17 及以下不可用。"""
    candidates: List[Path] = []
    for key in ("NWAY_JAVA_HOME", "JAVA_HOME"):
        value = os.environ.get(key)
        if value:
            candidates.append(Path(value))
    for home in list(candidates):
        candidates.extend(sorted(home.parent.glob("jdk*")))
    for home in candidates:
        major = java_major(home)
        if major is not None and major >= 21:
            return home
    sys.exit("[build] 未找到 JDK 21+，请设置 JAVA_HOME 或 NWAY_JAVA_HOME 指向 JDK 21+")

def build_backend(local_config: Optional[Path]) -> None:
    mvn = find_tool("mvn")
    env = dict(os.environ)
    env["JAVA_HOME"] = str(resolve_java_home())
    log("后端构建使用 JDK：{}".format(env["JAVA_HOME"]))
    command = [mvn, "-pl", "nway-system-server", "-am", "clean", "package", "-DskipTests"]

    if local_config is None:
        run(command, SERVICE_DIR, env=env)
        return

    if not local_config.is_file():
        sys.exit("[build] 指定的配置文件不存在：{}".format(local_config))

    backup = DOCKER_YML.read_bytes() if DOCKER_YML.is_file() else None
    log("构建期间替换 application-docker.yml：{}".format(local_config))
    DOCKER_YML.write_bytes(local_config.read_bytes())
    try:
        run(command, SERVICE_DIR, env=env)
    finally:
        if backup is None:
            DOCKER_YML.unlink(missing_ok=True)
        else:
            DOCKER_YML.write_bytes(backup)
        log("已还原 application-docker.yml 源文件")


def local_mysql_command(client: str, root: bool) -> List[str]:
    user = DB_ROOT_USER if root else DB_USER
    return [client, "-h", DB_HOST, "-P", str(DB_PORT), "-u", user,
            "--default-character-set=utf8mb4"]


def remote_mysql_command(remote: RemoteHost, root: bool) -> str:
    user = DB_ROOT_USER if root else DB_USER
    password = DB_ROOT_PASSWORD if root else DB_PASSWORD
    pwd = shlex.quote(password)
    if remote.docker_container_running(DB_CONTAINER_NAME):
        return (
            "docker exec -i -e MYSQL_PWD={pwd} {container} mariadb "
            "-u {user} --default-character-set=utf8mb4"
        ).format(pwd=pwd, container=shlex.quote(DB_CONTAINER_NAME), user=shlex.quote(user))
    return (
        "docker run --rm -i -e MYSQL_PWD={pwd} {image} mariadb "
        "-h {host} -P {port} -u {user} --default-character-set=utf8mb4"
    ).format(pwd=pwd, image=shlex.quote(MYSQL_CLIENT_IMAGE),
             host=shlex.quote(DB_HOST), port=DB_PORT, user=shlex.quote(user))


def mysql_env(root: bool) -> dict:
    env = dict(os.environ)
    env["MYSQL_PWD"] = DB_ROOT_PASSWORD if root else DB_PASSWORD
    return env


def mysql_can_connect(remote: RemoteHost, root: bool) -> bool:
    client = shutil.which("mysql") or shutil.which("mariadb")
    if client:
        result = subprocess.run(
            local_mysql_command(client, root) + ["-e", "SELECT 1"],
            cwd=str(ROOT), env=mysql_env(root), stdin=subprocess.DEVNULL,
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
        )
        return result.returncode == 0
    command = remote_mysql_command(remote, root) + " -e " + shlex.quote("SELECT 1")
    code, _ = remote.run_root(command, capture=True, check=False, verbose=False)
    return code == 0


def run_mysql(remote: RemoteHost, root: bool = False, database: Optional[str] = None,
              sql: Optional[str] = None, sql_file: Optional[Path] = None) -> None:
    client = shutil.which("mysql") or shutil.which("mariadb")
    if client:
        command = local_mysql_command(client, root)
        if database:
            command.append(database)
        env = mysql_env(root)
        if sql_file is not None:
            with sql_file.open("rb") as handle:
                run(command, ROOT, stdin=handle, env=env)
        else:
            run(command, ROOT, input_bytes=(sql or "").encode("utf-8"), env=env)
        return

    # 本机未安装 mysql 客户端：上传 SQL 到远程临时文件，借远程 Docker 容器执行
    command = remote_mysql_command(remote, root)
    if database:
        command += " " + shlex.quote(database)
    data = sql_file.read_bytes() if sql_file is not None else (sql or "").encode("utf-8")
    remote.run_root_with_input(command, data)


def init_database(remote: RemoteHost) -> None:
    if not DB_DIR.is_dir():
        sys.exit("[build] 未找到数据库脚本目录：{}".format(DB_DIR))
    scripts = sorted(DB_DIR.glob("[0-9][0-9]_*.sql"))
    if not scripts:
        sys.exit("[build] 未找到初始化 SQL：{}".format(DB_DIR / "[0-9][0-9]_*.sql"))

    log("全量发布：重建数据库 {}（{}:{}）".format(DB_NAME, DB_HOST, DB_PORT))

    if mysql_can_connect(remote, True):
        reset_sql = (
            "CREATE USER IF NOT EXISTS '{user}'@'%' IDENTIFIED BY '{password}';\n"
            "ALTER USER '{user}'@'%' IDENTIFIED BY '{password}';\n"
            "DROP DATABASE IF EXISTS `{db}`;\n"
            "CREATE DATABASE `{db}` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;\n"
            "GRANT ALL PRIVILEGES ON `{db}`.* TO '{user}'@'%';\n"
            "FLUSH PRIVILEGES;\n"
        ).format(user=DB_USER, password=DB_PASSWORD, db=DB_NAME)
        run_mysql(remote, root=True, sql=reset_sql)
    else:
        log("root 远程连接不可用，尝试使用业务账号 {} 重建数据库".format(DB_USER))
        if not mysql_can_connect(remote, False):
            sys.exit("[build] root 与业务账号均无法连接 {}:{}，请检查数据库地址、root 远程访问权限与密码".format(DB_HOST, DB_PORT))
        reset_sql = (
            "DROP DATABASE IF EXISTS `{db}`;\n"
            "CREATE DATABASE `{db}` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;\n"
        ).format(db=DB_NAME)
        run_mysql(remote, sql=reset_sql)

    log("数据库与业务用户已就绪，开始执行初始化 SQL")
    for script in scripts:
        log("执行 SQL：{}".format(script.name))
        run_mysql(remote, database=DB_NAME, sql_file=script)
    log("数据库初始化完成，共执行 {} 个脚本".format(len(scripts)))


def build_frontend() -> None:
    npm = find_tool("npm")
    if not (WEB_DIR / "node_modules").is_dir():
        log("未发现 node_modules，先执行 npm install")
        run([npm, "install"], WEB_DIR)
    run([npm, "run", "build"], WEB_DIR)


def ensure_certs(remote: Optional[RemoteHost]) -> None:
    """确保存在演示用自签证书：缺失时自动生成，已存在则复用。

    优先使用宿主机 openssl；未安装时在远程主机通过 openssl（或远程 docker 的
    alpine/openssl）生成并下载回本地 certs/ 目录，证书不纳入版本管理。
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
        if remote is None:
            sys.exit("[build] 本机未安装 openssl，且未连接远程主机，无法生成证书")
        log("本机未安装 openssl，改用远程主机生成自签证书")
        remote_tmp = "/tmp/nway-system-certs-{}".format(os.getpid())
        openssl_cmd = " ".join(shlex.quote(part) for part in common)
        script = (
            "set -e\n"
            "mkdir -p {tmp}\n"
            "if command -v openssl >/dev/null 2>&1; then\n"
            "  openssl {cmd} -keyout {tmp}/nway.top.key -out {tmp}/nway.top.crt\n"
            "else\n"
            "  docker run --rm -v {tmp}:/certs alpine/openssl {cmd} "
            "-keyout /certs/nway.top.key -out /certs/nway.top.crt\n"
            "fi\n"
            "chmod 644 {tmp}/nway.top.crt {tmp}/nway.top.key\n"
            "chown -R {user}:{user} {tmp}\n"
        ).format(tmp=shlex.quote(remote_tmp), cmd=openssl_cmd,
                 user=shlex.quote(REMOTE_USER))
        remote.run_root(script)
        try:
            remote.download_file(posixpath.join(remote_tmp, "nway.top.crt"), CERT_FILE)
            remote.download_file(posixpath.join(remote_tmp, "nway.top.key"), CERT_KEY_FILE)
        finally:
            remote.run_root("rm -rf " + shlex.quote(remote_tmp), verbose=False)
    log("已生成演示用自签证书（10 年，CN/SAN=nway.top）：{}".format(CERT_DIR))


def prepare_remote_context(remote: RemoteHost) -> None:
    targets = [
        posixpath.join(REMOTE_DIST_DIR, name)
        for name in ("Dockerfile", ".dockerignore", "nway-system-service",
                     "nway-system-web", "certs")
    ]
    remote.run_root(
        "mkdir -p {dist} && rm -rf {targets} && chown {user}:{user} {dist}".format(
            dist=shlex.quote(REMOTE_DIST_DIR),
            targets=" ".join(shlex.quote(path) for path in targets),
            user=shlex.quote(REMOTE_USER)))


def upload_context(remote: RemoteHost) -> None:
    log("上传本地构建产物到远程目录：{}".format(REMOTE_DIST_DIR))
    prepare_remote_context(remote)

    remote.upload_file(ROOT / "Dockerfile", posixpath.join(REMOTE_DIST_DIR, "Dockerfile"))
    dockerignore = ROOT / ".dockerignore"
    if dockerignore.is_file():
        remote.upload_file(dockerignore, posixpath.join(REMOTE_DIST_DIR, ".dockerignore"))

    jar_rel = BACKEND_JAR.relative_to(ROOT).as_posix()
    remote.upload_file(BACKEND_JAR, posixpath.join(REMOTE_DIST_DIR, jar_rel))

    frontend_count = remote.upload_dir(
        WEB_DIST, posixpath.join(REMOTE_DIST_DIR, WEB_DIST.relative_to(ROOT).as_posix()))
    cert_count = remote.upload_dir(
        CERT_DIR, posixpath.join(REMOTE_DIST_DIR, "certs"))
    log("上传完成：后端 jar、前端 {} 个文件、证书 {} 个文件".format(frontend_count, cert_count))


def build_image(remote: RemoteHost, image: str, no_cache: bool) -> None:
    if not BACKEND_JAR.is_file():
        sys.exit("[build] 缺少后端产物：{}（请先构建后端）".format(BACKEND_JAR))
    if not WEB_DIST.is_dir():
        sys.exit("[build] 缺少前端产物：{}（请先构建前端）".format(WEB_DIST))

    upload_context(remote)

    parts = ["docker", "build", "--progress=plain"]
    if no_cache:
        parts.append("--no-cache")
    parts += ["-t", shlex.quote(image), "."]
    remote.run_root("cd {} && {}".format(
        shlex.quote(REMOTE_DIST_DIR), " ".join(parts)))


def container_health_ok(remote: RemoteHost) -> bool:
    # 在远程容器内同时检查后端 Actuator 与 Nginx HTTPS 入口
    script = (
        "set -e; "
        "curl -fsS --max-time 5 '{}'; "
        "printf '\\n__NWAY_HEALTH_SEP__\\n'; "
        "curl -fsSk --max-time 5 'https://127.0.0.1/health'"
    ).format(HEALTH_URL)
    command = "docker exec {} sh -c {}".format(
        shlex.quote(CONTAINER_NAME), shlex.quote(script))
    code, output = remote.run_root(command, capture=True, check=False, verbose=False)
    if code != 0:
        return False
    parts = output.split("__NWAY_HEALTH_SEP__")
    if len(parts) != 2:
        return False
    try:
        if json.loads(parts[0].strip()).get("status") != "UP":
            return False
    except ValueError:
        return False
    return parts[1].strip() == "OK"


def print_container_logs(remote: RemoteHost, tail: int = 50) -> None:
    code, output = remote.run_root(
        "docker logs --tail {} {}".format(tail, shlex.quote(CONTAINER_NAME)),
        capture=True, check=False, verbose=False)
    if code == 0 and output.strip():
        log("容器最近 {} 行日志：\n{}".format(tail, output.rstrip()))


def restart_container(remote: RemoteHost, image: str) -> None:
    exists_code, _ = remote.run_root(
        "docker inspect " + shlex.quote(CONTAINER_NAME),
        capture=True, check=False, verbose=False)
    if exists_code == 0:
        log("移除已有容器：{}".format(CONTAINER_NAME))
        remote.run_root("docker rm -f " + shlex.quote(CONTAINER_NAME), capture=True)

    log("启动容器：{}（HTTP {}->{}，HTTPS {}->{}）".format(
        CONTAINER_NAME, HTTP_HOST_PORT, HTTP_CONTAINER_PORT,
        HTTPS_HOST_PORT, HTTPS_CONTAINER_PORT))
    run_args = [
        "run", "-d", "--name", CONTAINER_NAME, "--restart", "unless-stopped",
        "-p", "{}:{}".format(HTTP_HOST_PORT, HTTP_CONTAINER_PORT),
        "-p", "{}:{}".format(HTTPS_HOST_PORT, HTTPS_CONTAINER_PORT),
        "-e", "JWT_CRYPTO_KEY=" + JWT_CRYPTO_KEY, image,
    ]
    remote.run_root(
        "docker " + " ".join(shlex.quote(arg) for arg in run_args), capture=True)

    status_code, status_output = remote.run_root(
        "docker inspect -f {} {}".format(
            shlex.quote("{{.State.Status}}"), shlex.quote(CONTAINER_NAME)),
        capture=True, check=False, verbose=False)
    state = status_output.strip() if status_code == 0 else "unknown"
    if state != "running":
        print_container_logs(remote)
        sys.exit("[build] 容器未处于 running 状态（当前：{}），容器已保留，请执行 docker logs {} 查看".format(
            state, CONTAINER_NAME))

    log("容器已启动：http://localhost:{}（自动跳转 https://localhost:{}），开始健康检查".format(
        HTTP_HOST_PORT, HTTPS_HOST_PORT))
    deadline = time.monotonic() + HEALTH_TIMEOUT_SECONDS
    while time.monotonic() < deadline:
        if container_health_ok(remote):
            log("健康检查通过，服务启动成功：http://localhost:{} -> https://localhost:{}".format(
                HTTP_HOST_PORT, HTTPS_HOST_PORT))
            return
        time.sleep(HEALTH_INTERVAL_SECONDS)

    log("健康检查在 {} 秒内未通过".format(HEALTH_TIMEOUT_SECONDS))
    print_container_logs(remote)
    sys.exit("[build] 服务启动失败，容器已保留，请执行 docker logs {} 查看完整日志".format(CONTAINER_NAME))


def main() -> None:
    image = ask("镜像名称与标签", "nway-system:latest")
    full_release = confirm("是否全量发布（重建数据库并执行 db 初始化 SQL）", default=False)
    skip_backend = confirm("是否跳过后端打包（复用已有 jar）", default=False)
    local_config = choose_local_config(skip_backend)
    skip_frontend = confirm("是否跳过前端打包（复用已有 dist）", default=False)
    no_cache = confirm("docker build 是否使用 --no-cache", default=False)
    restart = confirm("构建完成后是否重启/唤起 Docker 容器", default=True)

    remote = RemoteHost()
    remote.connect()
    try:
        ensure_certs(remote)

        if full_release:
            init_database(remote)

        if not skip_backend:
            build_backend(local_config)
        if not skip_frontend:
            build_frontend()

        build_image(remote, image, no_cache)
        if restart:
            restart_container(remote, image)
        else:
            log("未重启容器")
        log("完成：镜像 {}（远程构建主机 {}）".format(image, REMOTE_HOST))
    finally:
        remote.close()


if __name__ == "__main__":
    main()
