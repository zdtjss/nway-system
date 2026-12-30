package com.nway.system.configcenter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.StringJoiner;

/**
 * Nacos 配置源（只读）。
 * <p>
 * 通过 Nacos v1 OpenAPI 拉取单个 dataId 的配置，支持 properties 与 JSON 两种内容格式；
 * 配置了用户名/密码时自动登录并缓存 accessToken。连接参数属启动绑定配置，修改需重启。
 *
 * @author nway
 */
@Slf4j
@Component
public class NacosConfigSource implements ConfigSource {

    public static final String TYPE = "nacos";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final long PROBE_CACHE_MILLIS = 30_000L;
    /** accessToken 提前 60 秒过期，避免边界失效 */
    private static final long TOKEN_SAFETY_MILLIS = 60_000L;

    private final String serverAddr;
    private final String namespace;
    private final String group;
    private final String dataId;
    private final String username;
    private final String password;
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();

    private volatile String accessToken;
    private volatile long tokenExpireAt;
    private volatile long lastProbeAt;
    private volatile boolean lastProbe;

    public NacosConfigSource(@Value("${nway.config.nacos.server-addr:}") String serverAddr,
                             @Value("${nway.config.nacos.namespace:}") String namespace,
                             @Value("${nway.config.nacos.group:NWAY}") String group,
                             @Value("${nway.config.nacos.data-id:nway-system.properties}") String dataId,
                             @Value("${nway.config.nacos.username:}") String username,
                             @Value("${nway.config.nacos.password:}") String password) {
        this.serverAddr = trimTrailingSlash(serverAddr);
        this.namespace = trim(namespace);
        this.group = trim(group).isEmpty() ? "NWAY" : trim(group);
        this.dataId = trim(dataId).isEmpty() ? "nway-system.properties" : trim(dataId);
        this.username = trim(username);
        this.password = trim(password);
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public String displayName() {
        return "Nacos";
    }

    @Override
    public Map<String, String> load() {
        if (!configured()) {
            throw new IllegalStateException("Nacos 未配置 nway.config.nacos.server-addr，需重启并补齐连接参数");
        }
        try {
            HttpResponse<String> response = client.send(configRequest(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 404) {
                return Map.of();
            }
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Nacos 返回 HTTP " + response.statusCode());
            }
            return filter(parse(response.body()));
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Nacos 配置拉取失败：" + e.getMessage(), e);
        }
    }

    @Override
    public boolean writable() {
        return false;
    }

    @Override
    public boolean available() {
        if (!configured()) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (now - lastProbeAt < PROBE_CACHE_MILLIS) {
            return lastProbe;
        }
        lastProbeAt = now;
        try {
            HttpResponse<Void> response = client.send(configRequest(), HttpResponse.BodyHandlers.discarding());
            lastProbe = response.statusCode() < 500;
        } catch (Exception e) {
            lastProbe = false;
        }
        return lastProbe;
    }

    /**
     * 关闭 HTTP 客户端，配合应用优雅停机。
     */
    @PreDestroy
    public void close() {
        try {
            if (client instanceof AutoCloseable closeable) {
                closeable.close();
            }
        } catch (Exception e) {
            log.debug("关闭 Nacos HTTP 客户端失败：{}", e.getMessage());
        }
    }

    private HttpRequest configRequest() {
        StringJoiner query = new StringJoiner("&");
        query.add("dataId=" + encode(dataId));
        query.add("group=" + encode(group));
        if (!namespace.isEmpty()) {
            query.add("tenant=" + encode(namespace));
        }
        String token = accessToken();
        if (!token.isEmpty()) {
            query.add("accessToken=" + encode(token));
        }
        return HttpRequest.newBuilder(URI.create(serverAddr + "/nacos/v1/cs/configs?" + query))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
    }

    /**
     * 获取 accessToken；未配置用户名密码时返回空串。
     */
    private String accessToken() {
        if (username.isEmpty() || password.isEmpty()) {
            return "";
        }
        if (accessToken != null && System.currentTimeMillis() < tokenExpireAt) {
            return accessToken;
        }
        synchronized (this) {
            if (accessToken != null && System.currentTimeMillis() < tokenExpireAt) {
                return accessToken;
            }
            try {
                String form = "username=" + encode(username) + "&password=" + encode(password);
                HttpRequest request = HttpRequest.newBuilder(URI.create(serverAddr + "/nacos/v1/auth/login"))
                        .timeout(Duration.ofSeconds(5))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(form))
                        .build();
                HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() != 200) {
                    log.warn("Nacos 登录失败 HTTP {}", response.statusCode());
                    return "";
                }
                JsonNode node = MAPPER.readTree(response.body());
                accessToken = node.path("accessToken").asText("");
                long ttlSeconds = node.path("tokenTtl").asLong(18000);
                tokenExpireAt = System.currentTimeMillis() + Math.max(60, ttlSeconds) * 1000L - TOKEN_SAFETY_MILLIS;
                return accessToken;
            } catch (Exception e) {
                log.warn("Nacos 登录失败：{}", e.getMessage());
                return "";
            }
        }
    }

    private static Map<String, String> parse(String body) throws Exception {
        Map<String, String> result = new LinkedHashMap<>();
        if (body == null || body.isBlank()) {
            return result;
        }
        if (body.stripLeading().startsWith("{")) {
            JsonNode root = MAPPER.readTree(body);
            root.fields().forEachRemaining(entry -> result.put(entry.getKey(), entry.getValue().asText(null)));
            return result;
        }
        Properties properties = new Properties();
        properties.load(new java.io.StringReader(body));
        for (String name : properties.stringPropertyNames()) {
            result.put(name, properties.getProperty(name));
        }
        return result;
    }

    private static Map<String, String> filter(Map<String, String> values) {
        Map<String, String> result = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            if (value != null && ConfigKeyRegistry.isRuntime(key)) {
                result.put(key, value);
            }
        });
        return result;
    }

    private boolean configured() {
        return !serverAddr.isEmpty();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static String trimTrailingSlash(String value) {
        String trimmed = trim(value);
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }
}
