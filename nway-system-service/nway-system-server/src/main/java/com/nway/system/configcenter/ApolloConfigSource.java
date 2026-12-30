package com.nway.system.configcenter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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

/**
 * Apollo 配置源（只读）。
 * <p>
 * 通过 Apollo ConfigService 的 {@code /configs/{appId}/{cluster}/{namespace}} 接口拉取配置，
 * 仅保留注册表中的 key。连接参数属启动绑定配置，修改需重启。
 *
 * @author nway
 */
@Slf4j
@Component
public class ApolloConfigSource implements ConfigSource {

    public static final String TYPE = "apollo";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** 可用性探测缓存时间 */
    private static final long PROBE_CACHE_MILLIS = 30_000L;

    private final String meta;
    private final String appId;
    private final String cluster;
    private final String namespace;
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();

    private volatile long lastProbeAt;
    private volatile boolean lastProbe;

    public ApolloConfigSource(@Value("${nway.config.apollo.meta:}") String meta,
                              @Value("${nway.config.apollo.app-id:}") String appId,
                              @Value("${nway.config.apollo.cluster:default}") String cluster,
                              @Value("${nway.config.apollo.namespace:application}") String namespace) {
        this.meta = trim(meta);
        this.appId = trim(appId);
        this.cluster = trim(cluster).isEmpty() ? "default" : trim(cluster);
        this.namespace = trim(namespace).isEmpty() ? "application" : trim(namespace);
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public String displayName() {
        return "Apollo";
    }

    @Override
    public Map<String, String> load() {
        if (!configured()) {
            throw new IllegalStateException("Apollo 未配置 nway.config.apollo.meta / app-id，需重启并补齐连接参数");
        }
        try {
            HttpResponse<String> response = client.send(request(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 404) {
                return Map.of();
            }
            if (response.statusCode() != 200) {
                throw new IllegalStateException("Apollo 返回 HTTP " + response.statusCode());
            }
            return filter(readConfigurations(response.body()));
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Apollo 配置拉取失败：" + e.getMessage(), e);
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
            HttpResponse<Void> response = client.send(request(), HttpResponse.BodyHandlers.discarding());
            lastProbe = response.statusCode() < 500;
        } catch (Exception e) {
            lastProbe = false;
        }
        return lastProbe;
    }

    private HttpRequest request() {
        String url = meta + "/configs/" + encode(appId) + "/" + encode(cluster) + "/" + encode(namespace);
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json")
                .GET()
                .build();
    }

    private Map<String, String> readConfigurations(String body) throws Exception {
        JsonNode root = MAPPER.readTree(body);
        JsonNode configurations = root == null ? null : root.path("configurations");
        Map<String, String> result = new LinkedHashMap<>();
        if (configurations == null || !configurations.isObject()) {
            return result;
        }
        configurations.fields().forEachRemaining(entry ->
                result.put(entry.getKey(), entry.getValue().asText(null)));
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
        return !meta.isEmpty() && !appId.isEmpty();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
