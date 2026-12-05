package com.nway.system.config.properties;

import com.nway.system.configcenter.NwayConfigService;
import lombok.Data;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * JWT 配置属性。
 * <p>
 * {@code secret/open-secret/expire-millis/refresh-threshold-millis/max-refresh-count}
 * 以及签名算法、legacy 密钥、轮换/JWKS 参数为运行期可热更配置，getter 委托
 * {@link NwayConfigService}；字段值仅作为启动默认值。
 *
 * @author nway
 */
@Data
@Component
@ConfigurationProperties(prefix = "nway.jwt")
public class JwtProperties {

    private static final String KEY_SECRET = "nway.jwt.secret";
    private static final String KEY_OPEN_SECRET = "nway.jwt.open-secret";
    private static final String KEY_EXPIRE_MILLIS = "nway.jwt.expire-millis";
    private static final String KEY_REFRESH_THRESHOLD_MILLIS = "nway.jwt.refresh-threshold-millis";
    private static final String KEY_MAX_REFRESH_COUNT = "nway.jwt.max-refresh-count";
    private static final String KEY_SIGNING_ALG = "nway.jwt.signing-alg";
    private static final String KEY_LEGACY_ENABLED = "nway.jwt.legacy-hs256-enabled";
    private static final String KEY_LEGACY_SECRETS = "nway.jwt.legacy-hs256-secrets";
    private static final String KEY_GRACE_HOURS = "nway.jwt.rotation.grace-hours";
    private static final String KEY_PROPAGATION_WAIT = "nway.jwt.rotation.propagation-wait-seconds";
    private static final String KEY_AUTO_RETIRE = "nway.jwt.rotation.auto-retire";
    private static final String KEY_JWKS_CACHE_SECONDS = "nway.jwt.jwks.cache-seconds";
    private static final String KEY_JWKS_RATE_LIMIT = "nway.jwt.jwks.rate-limit-per-minute";

    /** HMAC-SHA256 签名密钥（用户 Token） */
    private String secret = "nway-system-jwt-secret-key-2026-please-change-in-production";

    /** 开放平台独立签名密钥，为空时降级使用 secret */
    private String openSecret;

    /** Token 有效期（毫秒），默认 24 小时（空闲超过该时长需重新登录） */
    private long expireMillis = 24 * 60 * 60 * 1000L;

    /** 续期阈值（毫秒），剩余不足此时间可续期，默认 5 分钟 */
    private long refreshThresholdMillis = 5 * 60 * 1000L;

    /** 单个 Token 最大续期次数，默认 30 次（24h × 30 ≈ 30 天最长会话） */
    private int maxRefreshCount = 30;

    /** 密钥源：db / env（启动绑定） */
    private String keySource = "db";

    /** 签发算法：HS256/HS384/HS512/RS256/ES256，迁移期默认 HS256 */
    private String signingAlg = "HS256";

    /** 是否接受 legacy HMAC 旧 Token */
    private boolean legacyHs256Enabled = true;

    /** 迁移期旧 HMAC 密钥，按新到旧排序 */
    private List<String> legacyHs256Secrets = new ArrayList<>();

    /** 启动时密钥源不可用是否允许使用本地缓存（本期仅告警 + legacy 降级） */
    private boolean allowLocalCache = false;

    /** 轮换参数 */
    private Rotation rotation = new Rotation();

    /** JWKS 参数 */
    private Jwks jwks = new Jwks();

    @Autowired(required = false)
    private NwayConfigService configService;

    public String getSecret() {
        return configService == null ? secret : configService.getString(KEY_SECRET, secret);
    }

    public String getOpenSecret() {
        return configService == null ? openSecret : configService.getString(KEY_OPEN_SECRET, openSecret);
    }

    public long getExpireMillis() {
        return configService == null ? expireMillis : configService.getLong(KEY_EXPIRE_MILLIS, expireMillis);
    }

    public long getRefreshThresholdMillis() {
        return configService == null ? refreshThresholdMillis
                : configService.getLong(KEY_REFRESH_THRESHOLD_MILLIS, refreshThresholdMillis);
    }

    public int getMaxRefreshCount() {
        return configService == null ? maxRefreshCount
                : configService.getInt(KEY_MAX_REFRESH_COUNT, maxRefreshCount);
    }

    public String getSigningAlg() {
        String value = configService == null ? signingAlg
                : configService.getString(KEY_SIGNING_ALG, signingAlg);
        return value == null || value.isBlank() ? "HS256" : value.trim().toUpperCase(Locale.ROOT);
    }

    public boolean isLegacyHs256Enabled() {
        return configService == null ? legacyHs256Enabled
                : configService.getBoolean(KEY_LEGACY_ENABLED, legacyHs256Enabled);
    }

    public List<String> getLegacyHs256Secrets() {
        if (configService == null) {
            return legacyHs256Secrets == null ? List.of() : legacyHs256Secrets;
        }
        return configService.getList(KEY_LEGACY_SECRETS,
                legacyHs256Secrets == null ? List.of() : legacyHs256Secrets);
    }

    /** 宽限期（小时） */
    public int getGraceHours() {
        return configService == null ? rotation.getGraceHours()
                : configService.getInt(KEY_GRACE_HOURS, rotation.getGraceHours());
    }

    /** 传播等待时间（秒） */
    public int getPropagationWaitSeconds() {
        return configService == null ? rotation.getPropagationWaitSeconds()
                : configService.getInt(KEY_PROPAGATION_WAIT, rotation.getPropagationWaitSeconds());
    }

    /** 是否允许定时任务自动 retire */
    public boolean isAutoRetire() {
        return configService == null ? rotation.isAutoRetire()
                : configService.getBoolean(KEY_AUTO_RETIRE, rotation.isAutoRetire());
    }

    /** JWKS Cache-Control max-age（秒） */
    public int getJwksCacheSeconds() {
        return configService == null ? jwks.getCacheSeconds()
                : configService.getInt(KEY_JWKS_CACHE_SECONDS, jwks.getCacheSeconds());
    }

    /** JWKS 应用内按 IP 分钟窗口限流（多实例按实例分别计数） */
    public int getJwksRateLimitPerMinute() {
        return configService == null ? jwks.getRateLimitPerMinute()
                : configService.getInt(KEY_JWKS_RATE_LIMIT, jwks.getRateLimitPerMinute());
    }

    /**
     * 获取开放平台签名密钥。
     * 若未单独配置 openSecret，则降级使用 secret（向后兼容）。
     */
    public String getEffectiveOpenSecret() {
        String configured = getOpenSecret();
        return (configured != null && !configured.isBlank()) ? configured : getSecret();
    }

    /**
     * 轮换参数。
     */
    @Data
    public static class Rotation {

        /** 旧密钥停止签发后仍可验签的宽限期（小时） */
        private int graceHours = 26;

        /** prepare 到 activate 的最小传播等待（秒）；默认 390 = JWKS 缓存 300 × 1.1 + 轮询 60 */
        private int propagationWaitSeconds = 390;

        /** 是否允许定时任务自动 retire 到期密钥 */
        private boolean autoRetire = true;
    }

    /**
     * JWKS 参数。
     */
    @Data
    public static class Jwks {

        /** 公钥缓存时间（秒） */
        private int cacheSeconds = 300;

        /** 每分钟公钥拉取上限（应用内按 IP 分钟窗口限流；多实例按实例分别计数） */
        private int rateLimitPerMinute = 600;
    }
}

