# syntax=docker/dockerfile:1
#
# nway-system 一体化镜像：Nginx（前端静态资源 + 反向代理）+ Spring Boot 后端。
#
# 约定：
#   1. 前后端产物均在宿主机打包完成后 COPY 进镜像，镜像内不执行 mvn / npm 构建；
#   2. Nginx 通过 Ubuntu APT 源安装；
#   3. 运行时对外暴露 Nginx 的 80/443：80 仅保留 /health 并跳转 HTTPS，443 为正式入口；
#   4. HTTPS 证书由 build.py 在 docker build 前自动生成到 certs/（自签 10 年，CN/SAN=nway.top）；
#      生产建议通过卷挂载 /app/certs 替换为 CA 签发证书，不要把私钥提交到代码库；
#   5. 后端固定以 docker profile 启动，仅在容器内 127.0.0.1:9081 监听。
#
# 宿主机打包：
#   cd nway-system-service && mvn -pl nway-system-server -am clean package -DskipTests
#   cd nway-system-web && npm install && npm run build
#
# 构建镜像（在 nway-system 目录执行）：
#   docker build -t nway-system .
#
# 运行：
#   docker run -d -p 80:80 -p 443:443 --name nway-system nway-system

# ====== 运行时镜像：Nginx + Spring Boot 后端 ======
FROM eclipse-temurin:21-jdk-resolute

LABEL maintainer="nway-system"
LABEL description="nway-system: Nginx 托管前端并反向代理 docker 模式后端"

ENV TZ=Asia/Shanghai \
    LANG=C.UTF-8 \
    JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -XX:+UseG1GC" \
    SPRING_PROFILES_ACTIVE=docker \
    LOG_PATH=/app/logs

# 同样先替换为阿里云源
RUN sed -i.bak \
        -e 's|http://archive.ubuntu.com/ubuntu|https://mirrors.aliyun.com/ubuntu|g' \
        -e 's|http://security.ubuntu.com/ubuntu|https://mirrors.aliyun.com/ubuntu|g' \
        /etc/apt/sources.list.d/ubuntu.sources \
    && ( [ -f /etc/apt/sources.list ] && sed -i.bak \
            -e 's|http://archive.ubuntu.com/ubuntu|https://mirrors.aliyun.com/ubuntu|g' \
            -e 's|http://security.ubuntu.com/ubuntu|https://mirrors.aliyun.com/ubuntu|g' \
            /etc/apt/sources.list || true )

# Nginx 通过 Ubuntu APT 源安装；健康检查所需的 curl、时区数据一并安装。
# 用 policy-rc.d 阻止包安装过程中自动拉起 nginx 服务。
RUN set -eux; \
    printf '#!/bin/sh\nexit 101\n' > /usr/sbin/policy-rc.d; \
    chmod +x /usr/sbin/policy-rc.d; \
    apt-get update; \
    apt-get install -y --no-install-recommends nginx curl; \
    rm -f /usr/sbin/policy-rc.d; \
    ln -snf /usr/share/zoneinfo/$TZ /etc/localtime; \
    echo $TZ > /etc/timezone; \
    rm -rf /var/lib/apt/lists/*

WORKDIR /app

# 宿主机打包产物：后端可执行 jar 与前端静态资源
COPY nway-system-service/nway-system-server/target/nway-system-server-1.0.0.jar /app/nway-system-server.jar
COPY nway-system-web/dist /app/web

# HTTPS 证书：由 build.py 在 docker build 前自动生成（自签 10 年，CN/SAN=nway.top），
# 直接执行 docker build 前需先运行 build.py（或自行生成 certs/nway.top.crt|key）
COPY certs /app/certs

# 文件中心、后端日志与 AI 工作目录（可作为卷挂载持久化）
RUN mkdir -p /app/data/files /app/logs/nginx /root/.nway/ai-workspace

# Nginx 配置：静态资源 + /nway-system 反向代理；HTTP 80 保留 /health 并跳转 HTTPS 443
RUN cat > /etc/nginx/nginx.conf <<'NGINX'
user  root;
worker_processes  auto;
error_log  /dev/stderr warn;
# 错误日志同时写文件副本，/app/logs 可挂载持久化
error_log  /app/logs/nginx/error.log warn;
pid        /run/nginx.pid;

events {
    worker_connections  1024;
}

http {
    include       /etc/nginx/mime.types;
    default_type  application/octet-stream;

    log_format  main  '$remote_addr - $remote_user [$time_local] "$request" '
                      '$status $body_bytes_sent "$http_referer" "$http_user_agent" '
                      'rt=$request_time urt=$upstream_response_time';

    # 控制台（docker logs 获取）+ 文件（/app/logs 挂载后持久化）
    access_log  /dev/stdout main;
    access_log  /app/logs/nginx/access.log main;

    sendfile           on;
    tcp_nopush         on;
    keepalive_timeout  65;

    # 与后端 multipart 上限（220MB）对齐
    client_max_body_size 220m;

    gzip            on;
    gzip_vary       on;
    gzip_min_length 1024;
    gzip_types      text/plain text/css application/json application/javascript text/xml application/xml application/xml+rss text/javascript image/svg+xml;

    # HTTP：/health 保留 200，其余请求跳转 HTTPS
    server {
        listen       80;
        server_name  _;

        location = /health {
            access_log off;
            default_type text/plain;
            return 200 'OK';
        }

        location / {
            return 301 https://$host$request_uri;
        }
    }

    # HTTPS：正式入口（证书 CN/SAN=nway.top，自签 10 年）
    server {
        listen       443 ssl;
        server_name  _;

        ssl_certificate     /app/certs/nway.top.crt;
        ssl_certificate_key /app/certs/nway.top.key;
        ssl_protocols       TLSv1.2 TLSv1.3;
        ssl_session_cache   shared:SSL:10m;
        ssl_session_timeout 1h;

        root   /app/web;
        index  index.html;

        add_header X-Content-Type-Options nosniff always;
        add_header X-Frame-Options SAMEORIGIN always;
        add_header Referrer-Policy strict-origin-when-cross-origin always;

        location = /health {
            access_log off;
            default_type text/plain;
            return 200 'OK';
        }

        # 后端 API：前端生产包通过 VITE_API_URL=/nway-system 访问
        location ^~ /nway-system/ {
            proxy_pass          http://127.0.0.1:9081;
            proxy_http_version  1.1;
            proxy_set_header    Connection "";
            proxy_set_header    Host $host;
            proxy_set_header    X-Real-IP $remote_addr;
            proxy_set_header    X-Forwarded-For $proxy_add_x_forwarded_for;
            proxy_set_header    X-Forwarded-Proto $scheme;
            proxy_connect_timeout 60s;
            # AI 对话为 SSE 长连接：关闭缓冲，读 / 写超时与后端 600s 上限对齐
            proxy_read_timeout  600s;
            proxy_send_timeout  600s;
            proxy_buffering     off;
            proxy_cache         off;
        }

        # Actuator 不通过对外端口转发（容器内可直连 9081 检查）
        location ^~ /nway-system/actuator/ {
            access_log off;
            return 403;
        }

        # 静态资源长缓存
        location ~* \.(?:js|css|png|jpe?g|gif|ico|svg|webp|woff2?|ttf|eot|map)$ {
            try_files $uri =404;
            expires 30d;
            add_header Cache-Control "public, immutable";
        }

        # SPA history 路由回退
        location / {
            try_files $uri $uri/ /index.html;
        }
    }
}
NGINX

# 单容器内同时拉起后端与 Nginx；任一进程退出则整体退出
RUN cat > /app/entrypoint.sh <<'ENTRYPOINT'
#!/usr/bin/env bash
set -euo pipefail

NGINX_BIN=/usr/sbin/nginx
BACKEND_PROFILE="${SPRING_PROFILES_ACTIVE:-docker}"

# 挂载宿主机目录覆盖 /app/logs 时，确保日志子目录仍然存在
mkdir -p /app/logs/nginx /app/data/files

JAVA_PID=""
cleanup() {
    if [ -n "$JAVA_PID" ] && kill -0 "$JAVA_PID" 2>/dev/null; then
        kill -TERM "$JAVA_PID" 2>/dev/null || true
        wait "$JAVA_PID" 2>/dev/null || true
    fi
    "$NGINX_BIN" -s quit 2>/dev/null || true
}

on_term() {
    cleanup
    exit 0
}
trap on_term TERM INT

# 后端以 docker 模式运行，仅在容器内监听 9081
# shellcheck disable=SC2086
java ${JAVA_OPTS:-} -jar /app/nway-system-server.jar --spring.profiles.active="$BACKEND_PROFILE" &
JAVA_PID=$!

# 等待后端端口就绪后再启动 Nginx，避免首屏请求短暂 502
for _ in $(seq 1 60); do
    if (echo > /dev/tcp/127.0.0.1/9081) >/dev/null 2>&1; then
        break
    fi
    if ! kill -0 "$JAVA_PID" 2>/dev/null; then
        echo "[entrypoint] backend exited before port 9081 became ready" >&2
        exit 1
    fi
    sleep 2
done

# Nginx 前台运行
"$NGINX_BIN" -g 'daemon off;' &
NGINX_PID=$!

set +e
wait -n "$JAVA_PID" "$NGINX_PID"
STATUS=$?
set -e

cleanup
exit "$STATUS"
ENTRYPOINT

RUN chmod +x /app/entrypoint.sh

# 对外暴露 Nginx 的 HTTP（跳转）与 HTTPS 端口；后端 9081 不暴露
EXPOSE 80 443

HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD curl -fsS http://127.0.0.1/health && curl -fsSk https://127.0.0.1/health || exit 1

ENTRYPOINT ["/app/entrypoint.sh"]