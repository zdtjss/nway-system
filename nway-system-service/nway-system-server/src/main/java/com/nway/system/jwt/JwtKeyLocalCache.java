package com.nway.system.jwt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * JWT 密钥本地缓存快照。
 * <p>
 * 仅在 {@code nway.jwt.allow-local-cache=true} 且配置了私钥加密主密钥时启用：
 * DB 密钥源每次加载成功后把密钥行（私钥为 AES-GCM 密文）写入本地文件，
 * 启动时 DB 不可用则用该快照兜底，避免非对称签发部署因数据库短暂不可用而无法启动。
 * <p>
 * 未配置加密主密钥时不写缓存，避免明文私钥落盘。
 *
 * @author nway
 */
@Slf4j
@Component
public class JwtKeyLocalCache {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JwtKeyCrypto keyCrypto;
    private final boolean allowLocalCache;
    private final Path file;

    public JwtKeyLocalCache(JwtKeyCrypto keyCrypto,
                            @Value("${nway.jwt.local-cache-file:./data/jwt-key-cache.json}") String file,
                            @Value("${nway.jwt.allow-local-cache:false}") boolean allowLocalCache) {
        this.keyCrypto = keyCrypto;
        this.allowLocalCache = allowLocalCache;
        this.file = Path.of(file == null || file.isBlank() ? "./data/jwt-key-cache.json" : file.trim());
        if (!allowLocalCache) {
            // 开关关闭时清理历史快照，避免旧私钥密文长期留在磁盘
            deleteQuietly();
        }
    }

    /**
     * 保存某个 scope 的密钥快照；失败只告警，不影响主流程。
     */
    public synchronized void save(JwtKeyScope scope, long version, List<SysJwtKeyRow> rows) {
        if (!allowLocalCache) {
            deleteQuietly();
            return;
        }
        if (!keyCrypto.isEnabled()) {
            return;
        }
        try {
            ObjectNode root = readRoot();
            JsonNode existing = root.path(scope.name()).path("version");
            if (Files.isRegularFile(file) && existing.asLong(-1) == version) {
                return;
            }
            ObjectNode scopeNode = root.putObject(scope.name());
            scopeNode.put("version", version);
            ArrayNode keys = scopeNode.putArray("keys");
            for (SysJwtKeyRow row : rows) {
                ObjectNode key = keys.addObject();
                key.put("kid", row.kid());
                key.put("alg", row.alg());
                key.put("status", row.status());
                key.put("privateKeyCipher", row.privateKeyCipher());
                key.put("publicKeyJwk", row.publicKeyJwk());
                putTime(key, "activateAt", row.activateAt());
                putTime(key, "retireAt", row.retireAt());
                putTime(key, "createdTime", row.createdTime());
            }
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, MAPPER.writeValueAsString(root), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            log.warn("写入 JWT 密钥本地缓存失败（已忽略）scope={}：{}", scope, e.getMessage());
        }
    }

    /**
     * 读取某个 scope 的本地快照；文件不存在或内容非法返回 null。
     */
    public JwtKeySet load(JwtKeyScope scope) {
        if (!allowLocalCache || !keyCrypto.isEnabled() || !Files.isRegularFile(file)) {
            return null;
        }
        try {
            JsonNode node = readRoot().path(scope.name());
            if (node.isMissingNode() || !node.isObject()) {
                return null;
            }
            long version = node.path("version").asLong(0);
            List<JwtKeyMaterial> materials = new ArrayList<>();
            for (JsonNode key : node.path("keys")) {
                SysJwtKeyRow row = new SysJwtKeyRow(0L, scope.name(), key.path("kid").asText(),
                        key.path("alg").asText(), key.path("status").asText(),
                        key.path("privateKeyCipher").asText(null), key.path("publicKeyJwk").asText(),
                        key.path("version").asLong(0), time(key, "activateAt"), time(key, "retireAt"),
                        null, time(key, "createdTime"), null, null);
                JwtKeyMaterial material = DbJwtKeySource.materialize(row, keyCrypto);
                if (material != null) {
                    materials.add(material);
                }
            }
            if (materials.isEmpty()) {
                return null;
            }
            log.warn("使用 JWT 密钥本地缓存快照 scope={} version={} keys={}", scope, version, materials.size());
            return new JwtKeySet(version, List.copyOf(materials), List.of());
        } catch (Exception e) {
            log.warn("读取 JWT 密钥本地缓存失败 scope={}：{}", scope, e.getMessage());
            return null;
        }
    }

    private void deleteQuietly() {
        try {
            Files.deleteIfExists(file);
        } catch (Exception e) {
            log.warn("清理 JWT 密钥本地缓存失败（已忽略）：{}", e.getMessage());
        }
    }

    private ObjectNode readRoot() throws Exception {
        if (!Files.isRegularFile(file)) {
            return MAPPER.createObjectNode();
        }
        String text = Files.readString(file, StandardCharsets.UTF_8);
        if (text.isBlank()) {
            return MAPPER.createObjectNode();
        }
        JsonNode node = MAPPER.readTree(text);
        return node != null && node.isObject() ? (ObjectNode) node : MAPPER.createObjectNode();
    }

    private static void putTime(ObjectNode node, String field, LocalDateTime value) {
        if (value != null) {
            node.put(field, value.toString());
        }
    }

    private static LocalDateTime time(JsonNode node, String field) {
        String value = node.path(field).asText(null);
        return value == null || value.isBlank() ? null : LocalDateTime.parse(value);
    }
}
