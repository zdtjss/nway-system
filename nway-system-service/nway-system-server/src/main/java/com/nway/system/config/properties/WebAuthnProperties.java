package com.nway.system.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * WebAuthn（指纹 / 面容登录）配置。
 * <p>
 * 默认按请求 {@code Origin} 推导 RP ID 与允许来源，适用于前后端同域部署；
 * 若前端经独立域名访问或反向代理改写 Origin，需显式配置 {@code rp-id} 与 {@code allowed-origins}。
 *
 * @author nway
 */
@Data
@Component
@ConfigurationProperties(prefix = "nway.webauthn")
public class WebAuthnProperties {

    /**
     * Relying Party ID（通常为站点主机名，如 nway.net.cn）；为空时按请求 Origin 主机名推导
     */
    private String rpId = "";

    /**
     * 允许的站点 Origin（英文逗号分隔，如 https://nway.net.cn,https://oa.nway.net.cn）；
     * 为空时按请求 Origin 头做同源校验
     */
    private String allowedOrigins = "";

    /**
     * challenge 有效期（秒），默认 5 分钟
     */
    private long challengeTtlSeconds = 300L;
}
