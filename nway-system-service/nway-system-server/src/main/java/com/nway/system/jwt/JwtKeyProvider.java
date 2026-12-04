package com.nway.system.jwt;

import com.nway.system.config.properties.JwtProperties;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * JWT 密钥提供者。
 * <p>
 * 使用 {@link AtomicReference} 保存每个作用域的密钥快照，读多写少、替换原子；
 * 启动时完成首次加载（Web 端口开放前），运行期通过 Redis 版本广播 + 60 秒轮询收敛。
 * <p>
 * 失败策略：源不可用时保留最后快照；从未加载成功时，迁移期 HS 签发可继续使用
 * legacy 密钥，非对称签发则拒绝启动，绝不回退到 application.yml 默认密钥。
 *
 * @author nway
 */
@Slf4j
@Component
public class JwtKeyProvider {

    /** 未知 kid 触发的强制 reload 最小间隔 */
    private static final long UNKNOWN_KID_RELOAD_INTERVAL_MS = 5_000L;

    private final Map<String, JwtKeySource> sources = new LinkedHashMap<>();
    private final JwtProperties jwtProperties;
    private final JwtKeyLocalCache localCache;
    private final Map<JwtKeyScope, AtomicReference<JwtKeySet>> keySets = new EnumMap<>(JwtKeyScope.class);
    private final AtomicLong lastUnknownKidReloadAt = new AtomicLong(0L);

    public JwtKeyProvider(List<JwtKeySource> sourceList, JwtProperties jwtProperties) {
        this(sourceList, jwtProperties, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public JwtKeyProvider(List<JwtKeySource> sourceList, JwtProperties jwtProperties,
                          JwtKeyLocalCache localCache) {
        this.jwtProperties = jwtProperties;
        this.localCache = localCache;
        for (JwtKeySource source : sourceList) {
            sources.put(source.type(), source);
        }
        for (JwtKeyScope scope : JwtKeyScope.values()) {
            keySets.put(scope, new AtomicReference<>(JwtKeySet.empty(List.of())));
        }
    }

    /**
     * 首次加载：必须在 Web 端口开放前完成。
     */
    @PostConstruct
    public void initialize() {
        reload(true);
    }

    public JwtKeySet keySet(JwtKeyScope scope) {
        return keySets.get(scope).get();
    }

    public long version(JwtKeyScope scope) {
        return keySet(scope).version();
    }

    /** 当前签发密钥；没有 ACTIVE 返回 null。 */
    public JwtKeyMaterial signingKey(JwtKeyScope scope) {
        return keySet(scope).activeKey();
    }

    /** 验签公钥：PREPARED + ACTIVE + PREVIOUS。 */
    public Map<String, PublicKey> verificationKeys(JwtKeyScope scope) {
        Map<String, PublicKey> result = new LinkedHashMap<>();
        keySet(scope).verificationKeys().forEach((kid, key) -> {
            if (key.publicKey() != null) {
                result.put(kid, key.publicKey());
            }
        });
        return result;
    }

    /** 迁移期 legacy HMAC 密钥，按新到旧排序。 */
    public List<String> legacyHmacSecrets(JwtKeyScope scope) {
        return keySet(scope).legacyHmacSecrets();
    }

    /** 当前密钥源是否支持应用内轮换。 */
    public boolean writable() {
        return resolveSource().writable();
    }

    /**
     * 从密钥源重新加载；版本未变化时仍会替换快照（幂等）。
     */
    public synchronized void reload() {
        reload(false);
    }

    /**
     * 未知 kid 时触发一次限频 reload。
     */
    public void reloadForUnknownKid() {
        long now = System.currentTimeMillis();
        long last = lastUnknownKidReloadAt.get();
        if (now - last < UNKNOWN_KID_RELOAD_INTERVAL_MS) {
            return;
        }
        if (lastUnknownKidReloadAt.compareAndSet(last, now)) {
            reload();
        }
    }

    /**
     * 60 秒轮询兜底：源端版本变化时重载。
     */
    @Scheduled(fixedDelay = 60_000L, initialDelay = 60_000L)
    public void poll() {
        reload(false);
    }

    /**
     * legacy HMAC 配置可热更，变更后立即刷新快照，避免最长 60 秒仍使用旧验签密钥。
     */
    @org.springframework.context.event.EventListener
    public void onConfigChanged(com.nway.system.configcenter.ConfigChangedEvent event) {
        java.util.Set<String> changed = event.getChangedKeys();
        if (changed.contains("nway.jwt.legacy-hs256-secrets")
                || changed.contains("nway.jwt.legacy-hs256-enabled")) {
            reload();
        }
    }

    private synchronized void reload(boolean startup) {
        JwtKeySource source;
        try {
            source = resolveSource();
        } catch (Exception e) {
            if (startup) {
                throw new IllegalStateException("JWT 密钥源配置错误：" + e.getMessage(), e);
            }
            log.error("JWT 密钥源不可用：{}", e.getMessage());
            return;
        }
        for (JwtKeyScope scope : JwtKeyScope.values()) {
            try {
                List<String> legacy = legacySecrets(scope);
                JwtKeySet old = keySets.get(scope).get();
                Long remoteVersion = source.currentVersion(scope);
                // 版本与 legacy 密钥均未变化时跳过完整加载，避免每 60 秒解密全部私钥
                if (!startup && remoteVersion != null && remoteVersion == old.version()
                        && !old.keys().isEmpty()
                        && legacyFingerprint(legacy).equals(legacyFingerprint(old.legacyHmacSecrets()))) {
                    continue;
                }
                JwtKeySet loaded = source.load(scope);
                JwtKeySet merged = new JwtKeySet(loaded.version(), loaded.keys(), legacy);
                if (!signature(merged).equals(signature(old))) {
                    keySets.get(scope).set(merged);
                    log.info("JWT 密钥快照已更新 scope={} version={} keys={}",
                            scope, merged.version(), merged.keys().size());
                }
            } catch (Exception e) {
                boolean hmacSigning = isHmacSigning();
                if (startup && !hmacSigning) {
                    JwtKeySet cached = jwtProperties.isAllowLocalCache() && localCache != null
                            ? localCache.load(scope) : null;
                    if (cached != null) {
                        keySets.get(scope).set(new JwtKeySet(cached.version(), cached.keys(), legacySecrets(scope)));
                        log.warn("JWT 密钥源不可用，已使用本地缓存快照 scope={} version={}",
                                scope, cached.version());
                        continue;
                    }
                    throw new IllegalStateException("JWT 密钥源不可用（" + source.type() + "）："
                            + e.getMessage(), e);
                }
                // 源不可用：保留最后快照；从未加载成功时至少保证 legacy 验签可用
                JwtKeySet old = keySets.get(scope).get();
                if (old.keys().isEmpty()) {
                    keySets.get(scope).set(JwtKeySet.empty(legacySecrets(scope)));
                }
                log.error("JWT 密钥源加载失败 scope={} source={}，使用最后快照/legacy：{}",
                        scope, source.type(), e.getMessage());
            }
        }
    }

    private JwtKeySource resolveSource() {
        String configured = jwtProperties.getKeySource();
        String type = configured == null || configured.isBlank() ? "db" : configured.trim().toLowerCase();
        JwtKeySource source = sources.get(type);
        if (source == null) {
            throw new IllegalStateException("不支持的 JWT 密钥源：" + configured
                    + "（可选 " + String.join(" / ", sources.keySet()) + "）");
        }
        return source;
    }

    private List<String> legacySecrets(JwtKeyScope scope) {
        LinkedHashSet<String> secrets = new LinkedHashSet<>();
        String current = scope == JwtKeyScope.OPEN
                ? jwtProperties.getEffectiveOpenSecret() : jwtProperties.getSecret();
        if (current != null && !current.isBlank()) {
            secrets.add(current);
        }
        if (jwtProperties.isLegacyHs256Enabled()) {
            for (String secret : jwtProperties.getLegacyHs256Secrets()) {
                if (secret != null && !secret.isBlank()) {
                    secrets.add(secret);
                }
            }
        }
        return List.copyOf(secrets);
    }

    private boolean isHmacSigning() {
        return jwtProperties.getSigningAlg().startsWith("HS");
    }

    /**
     * 快照签名：私钥对象不重写 equals，用版本 + kid/status/alg + legacy 密钥指纹判断是否变化。
     * <p>
     * legacy 密钥必须比较内容而非数量，否则同数量的密钥轮换不会刷新内存快照。
     */
    private static String signature(JwtKeySet keySet) {
        StringBuilder sb = new StringBuilder().append(keySet.version()).append('|');
        for (JwtKeyMaterial key : keySet.keys()) {
            sb.append(key.kid()).append('@').append(key.status()).append('@').append(key.alg()).append(',');
        }
        sb.append('|').append(legacyFingerprint(keySet.legacyHmacSecrets()));
        return sb.toString();
    }

    private static String legacyFingerprint(List<String> secrets) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String secret : secrets) {
                digest.update(secret.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
            }
            byte[] bytes = digest.digest();
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("legacy 密钥指纹计算失败", e);
        }
    }
}
