package com.nway.system.identity.domain.auth.external;

import com.nway.system.configcenter.NwayConfigService;
import lombok.Data;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 外部身份认证登录配置。
 * <p>
 * 平台本身不实现具体身份源：外部系统（OA 迁移期为 eccp-portal2）完成身份校验后返回用户档案，
 * nway-system 只负责落地影子账号并签发平台 JWT。属于平台通用登录扩展点，默认关闭。
 * <p>
 * 所有字段均支持运行期热更；字段值仅作为启动默认值。
 *
 * @author nway
 */
@Data
@Component
@ConfigurationProperties(prefix = "nway.login.external")
public class ExternalAuthProperties {

    private static final String KEY_ENABLED = "nway.login.external.enabled";
    private static final String KEY_BASE_URL = "nway.login.external.base-url";
    private static final String KEY_LOGIN_PATH = "nway.login.external.login-path";
    private static final String KEY_CHANGE_PASSWORD_PATH = "nway.login.external.change-password-path";
    private static final String KEY_TOKEN = "nway.login.external.token";
    private static final String KEY_TENANT_CODE = "nway.login.external.tenant-code";
    private static final String KEY_AUTO_PROVISION = "nway.login.external.auto-provision";
    private static final String KEY_LOCAL_FALLBACK = "nway.login.external.local-fallback";
    private static final String KEY_CONNECT_TIMEOUT = "nway.login.external.connect-timeout-millis";
    private static final String KEY_READ_TIMEOUT = "nway.login.external.read-timeout-millis";

    /** 是否启用外部身份认证登录 */
    private boolean enabled = false;

    /** 外部认证服务地址（含 context-path）*/
    private String baseUrl;

    /** 外部认证路径 */
    private String loginPath;

    /** 外部自助改密路径（需旧密码校验） */
    private String changePasswordPath;

    /** 内部调用凭据（请求头 X-Nway-Token），由外部系统配置的同一密钥校验 */
    private String token;

    /** 外部用户落地到 nway 时的归属租户 */
    private String tenantCode;

    /** 外部认证通过但本地无账号时，是否自动补建影子账号 */
    private boolean autoProvision = true;

    /** 外部认证判定账号不存在时，是否回退到平台本地密码认证 */
    private boolean localFallback = true;

    /** 连接超时（毫秒） */
    private int connectTimeoutMillis = 1000;

    /** 读取超时（毫秒） */
    private int readTimeoutMillis = 3000;

    @Autowired(required = false)
    private NwayConfigService configService;

    public boolean isEnabled() {
        return configService == null ? enabled : configService.getBoolean(KEY_ENABLED, enabled);
    }

    public String getBaseUrl() {
        return configService == null ? baseUrl : configService.getString(KEY_BASE_URL, baseUrl);
    }

    public String getLoginPath() {
        return configService == null ? loginPath : configService.getString(KEY_LOGIN_PATH, loginPath);
    }

    public String getChangePasswordPath() {
        return configService == null ? changePasswordPath
                : configService.getString(KEY_CHANGE_PASSWORD_PATH, changePasswordPath);
    }

    public String getToken() {
        return configService == null ? token : configService.getString(KEY_TOKEN, token);
    }

    public String getTenantCode() {
        return configService == null ? tenantCode : configService.getString(KEY_TENANT_CODE, tenantCode);
    }

    public boolean isAutoProvision() {
        return configService == null ? autoProvision
                : configService.getBoolean(KEY_AUTO_PROVISION, autoProvision);
    }

    public boolean isLocalFallback() {
        return configService == null ? localFallback
                : configService.getBoolean(KEY_LOCAL_FALLBACK, localFallback);
    }

    public int getConnectTimeoutMillis() {
        return configService == null ? connectTimeoutMillis
                : configService.getInt(KEY_CONNECT_TIMEOUT, connectTimeoutMillis);
    }

    public int getReadTimeoutMillis() {
        return configService == null ? readTimeoutMillis
                : configService.getInt(KEY_READ_TIMEOUT, readTimeoutMillis);
    }

    /**
     * 配置是否足以发起一次外部认证调用。
     */
    public boolean isConfigured() {
        return isEnabled()
                && StringUtils.isNotBlank(getBaseUrl())
                && StringUtils.isNotBlank(getToken());
    }
}
