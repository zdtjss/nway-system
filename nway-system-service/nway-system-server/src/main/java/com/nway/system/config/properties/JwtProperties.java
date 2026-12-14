package com.nway.system.config.properties;

import com.nway.system.configcenter.NwayConfigService;
import lombok.Data;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * JWT 配置属性。
 * <p>
 * 用户 Token 与开放平台 Token 统一使用非对称密钥（RS256/ES256）签发；
 * {@code expire-millis/refresh-threshold-millis/max-refresh-count}、签名算法与
 * 轮换/JWKS 参数为运行期可热更配置，getter 委托 {@link NwayConfigService}；
 * 字段值仅作为启动默认值。
 *
 * @author nway
 */
@Data
@Component
@ConfigurationProperties(prefix = "nway.jwt")
public class JwtProperties {

    private static final String KEY_EXPIRE_MILLIS = "nway.jwt.expire-millis";
    private static final String KEY_REFRESH_THRESHOLD_MILLIS = "nway.jwt.refresh-threshold-millis";
    private static final String KEY_MAX_REFRESH_COUNT = "nway.jwt.max-refresh-count";
    private static final String KEY_SIGNING_ALG = "nway.jwt.signing-alg";
    private static final String KEY_GRACE_HOURS = "nway.jwt.rotation.grace-hours";
    private static final String KEY_PROPAGATION_WAIT = "nway.jwt.rotation.propagation-wait-seconds";
    private static final String KEY_AUTO_RETIRE = "nway.jwt.rotation.auto-retire";
    private static final String KEY_RETIRED_DISPLAY_DAYS = "nway.jwt.rotation.retired-display-days";
    private static final String KEY_JWKS_CACHE_SECONDS = "nway.jwt.jwks.cache-seconds";
    private static final String KEY_JWKS_RATE_LIMIT = "nway.jwt.jwks.rate-limit-per-minute";

    /** Token 有效期（毫秒），默认 24 小时（空闲超过该时长需重新登录） */
    private long expireMillis = 24 * 60 * 60 * 1000L;

    /** 续期阈值（毫秒），剩余不足此时间可续期，默认 5 分钟 */
    private long refreshThresholdMillis = 5 * 60 * 1000L;

    /** 单个 Token 最大续期次数，默认 30 次（24h × 30 ≈ 30 天最长会话） */
    private int maxRefreshCount = 30;

    /** 密钥源：db / env（启动绑定） */
    private String keySource = "db";

    /** 签发算法：RS256/ES256 */
    private String signingAlg = "RS256";

    /** 启动时密钥源不可用是否允许使用本地缓存 */
    private boolean allowLocalCache = false;

    /** 轮换参数 */
    private Rotation rotation = new Rotation();

    /** JWKS 参数 */
    private Jwks jwks = new Jwks();

    @Autowired(required = false)
    private NwayConfigService configService;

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

    /**
     * 签发算法：仅允许 RS256 / ES256；配置为其它值（如历史 HS256）时拒绝启动。
     */
    public String getSigningAlg() {
        String value = configService == null ? signingAlg
                : configService.getString(KEY_SIGNING_ALG, signingAlg);
        String alg = value == null || value.isBlank() ? "RS256" : value.trim().toUpperCase(Locale.ROOT);
        if (!"RS256".equals(alg) && !"ES256".equals(alg)) {
            throw new IllegalStateException("nway.jwt.signing-alg 仅支持 RS256/ES256，当前值：" + value);
        }
        return alg;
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

    /** 退役密钥在密钥状态列表中保留展示的天数 */
    public int getRetiredDisplayDays() {
        return configService == null ? rotation.getRetiredDisplayDays()
                : configService.getInt(KEY_RETIRED_DISPLAY_DAYS, rotation.getRetiredDisplayDays());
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

        /** 退役密钥在密钥状态列表中保留展示的天数 */
        private int retiredDisplayDays = 3;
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
