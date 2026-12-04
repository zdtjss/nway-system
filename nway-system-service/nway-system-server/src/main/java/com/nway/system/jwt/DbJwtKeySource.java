package com.nway.system.jwt;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * DB 密钥源：读取 {@code sys_jwt_key} 与 {@code sys_jwt_key_meta}。
 * <p>
 * 支持应用内 prepare/activate/retire；私钥按 {@link JwtKeyCrypto} 解密后仅保存在内存。
 *
 * @author nway
 */
@Slf4j
@Component
public class DbJwtKeySource implements JwtKeySource {

    public static final String TYPE = "db";

    private final SysJwtKeyDao keyDao;
    private final JwtKeyCrypto keyCrypto;
    private final JwtKeyLocalCache localCache;

    public DbJwtKeySource(SysJwtKeyDao keyDao, JwtKeyCrypto keyCrypto, JwtKeyLocalCache localCache) {
        this.keyDao = keyDao;
        this.keyCrypto = keyCrypto;
        this.localCache = localCache;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public JwtKeySet load(JwtKeyScope scope) {
        // 密钥行与版本分两次读取，必须保证两者来自同一稳定窗口；
        // 否则 activate/emergency-rotate 并发时会得到「旧密钥 + 新版本」，导致其它实例不再重载。
        long version = -1L;
        List<SysJwtKeyRow> rows = null;
        for (int attempt = 0; attempt < 2 && rows == null; attempt++) {
            long before = keyDao.version(scope.name());
            List<SysJwtKeyRow> current = keyDao.listByScope(scope.name());
            long after = keyDao.version(scope.name());
            if (before == after) {
                rows = current;
                version = after;
            } else {
                log.warn("JWT 密钥读取期间版本发生变化 scope={} before={} after={}，{}",
                        scope, before, after, attempt == 0 ? "重试一次" : "放弃本次加载");
            }
        }
        if (rows == null) {
            throw new IllegalStateException("JWT 密钥读取期间版本持续变化，请稍后重试：scope=" + scope);
        }
        List<JwtKeyMaterial> keys = new ArrayList<>();
        for (SysJwtKeyRow row : rows) {
            JwtKeyMaterial material = materialize(row, keyCrypto);
            if (material != null) {
                keys.add(material);
            }
        }
        localCache.save(scope, version, rows);
        return new JwtKeySet(version, List.copyOf(keys), List.of());
    }

    @Override
    public Long currentVersion(JwtKeyScope scope) {
        return keyDao.version(scope.name());
    }

    @Override
    public boolean writable() {
        return true;
    }

    /**
     * 密钥行 → 内存密钥材料。
     * <p>
     * 公钥解析失败才丢弃整条密钥；私钥解密失败仅置空私钥并告警，保留公钥用于验签，
     * 避免主密钥缺失/实例间不一致时把 ACTIVE/PREVIOUS 全部移出验签集导致存量 Token 401。
     */
    static JwtKeyMaterial materialize(SysJwtKeyRow row, JwtKeyCrypto keyCrypto) {
        JwtKeyStatus status;
        try {
            status = JwtKeyStatus.valueOf(row.status());
        } catch (Exception e) {
            log.error("JWT 密钥状态非法，已跳过 kid={} status={}", row.kid(), row.status());
            return null;
        }
        if (status == JwtKeyStatus.RETIRED) {
            // 已退役密钥不参与验签，无需解析私钥/公钥
            return new JwtKeyMaterial(row.kid(), row.alg(), status, null, null,
                    row.publicKeyJwk(), toInstant(row.activateAt()), toInstant(row.retireAt()),
                    toInstant(row.createdTime()));
        }
        java.security.PublicKey publicKey;
        try {
            publicKey = JwkUtils.parsePublicKey(row.publicKeyJwk());
        } catch (Exception e) {
            log.error("JWT 公钥加载失败，已跳过 kid={}：{}", row.kid(), e.getMessage());
            return null;
        }
        java.security.PrivateKey privateKey = null;
        if (row.privateKeyCipher() != null && !row.privateKeyCipher().isBlank()) {
            try {
                String plain = keyCrypto.decrypt(row.privateKeyCipher());
                privateKey = JwkUtils.parsePrivateKey(row.alg(), java.util.Base64.getDecoder().decode(plain));
            } catch (Exception e) {
                log.error("JWT 私钥解密失败，保留公钥用于验签 kid={} status={}：{}",
                        row.kid(), status, e.getMessage());
            }
        }
        return new JwtKeyMaterial(row.kid(), row.alg(), status, privateKey, publicKey,
                row.publicKeyJwk(), toInstant(row.activateAt()), toInstant(row.retireAt()),
                toInstant(row.createdTime()));
    }

    private static java.time.Instant toInstant(java.time.LocalDateTime value) {
        return value == null ? null : value.atZone(ZoneId.systemDefault()).toInstant();
    }
}
