package com.nway.system.config;

import com.nway.system.config.properties.JwtProperties;
import com.nway.system.configcenter.NwayConfigService;
import com.nway.system.jwt.JwtKeyBootstrapService;
import com.nway.system.jwt.JwtKeyMaterial;
import com.nway.system.jwt.JwtKeyProvider;
import com.nway.system.jwt.JwtKeyScope;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

/**
 * JWT 密钥启动初始化。
 * <p>
 * 必须在 Web 端口开放前完成：
 * <ol>
 *   <li>加载配置中心快照（签名算法可能来自 {@code sys_config_item}）；</li>
 *   <li>DB 密钥源下，为 USER / OPEN 作用域补齐 ACTIVE 密钥（首次启动自动生成）；</li>
 *   <li>校验存在可用于签发的 ACTIVE 私钥；算法与 {@code signing-alg} 不一致时告警（签发以 ACTIVE 密钥为准）。</li>
 * </ol>
 * 因此实现 {@link InitializingBean}，不得改为 {@code ApplicationRunner}（此时端口已开放）。
 *
 * @author nway
 */
@Slf4j
@Component
public class JwtKeyStartupInitializer implements InitializingBean {

    private final JwtProperties jwtProperties;
    private final NwayConfigService configService;
    private final JwtKeyProvider jwtKeyProvider;
    private final JwtKeyBootstrapService bootstrapService;

    public JwtKeyStartupInitializer(JwtProperties jwtProperties, NwayConfigService configService,
                                    JwtKeyProvider jwtKeyProvider, JwtKeyBootstrapService bootstrapService) {
        this.jwtProperties = jwtProperties;
        this.configService = configService;
        this.jwtKeyProvider = jwtKeyProvider;
        this.bootstrapService = bootstrapService;
    }

    @Override
    public void afterPropertiesSet() {
        configService.initialize();
        String signingAlg = jwtProperties.getSigningAlg();

        if (jwtKeyProvider.writable()) {
            try {
                bootstrapService.ensureActive(JwtKeyScope.USER);
                bootstrapService.ensureActive(JwtKeyScope.OPEN);
                jwtKeyProvider.reload();
            } catch (Exception e) {
                // 密钥源不可用但本地缓存已有可用密钥时，允许按本地快照启动
                if (jwtKeyProvider.signingKey(JwtKeyScope.USER) == null) {
                    throw e;
                }
                log.warn("JWT 密钥引导失败，使用现有快照继续启动：{}", e.getMessage());
            }
        }

        JwtKeyMaterial active = jwtKeyProvider.signingKey(JwtKeyScope.USER);
        if (active == null || active.privateKey() == null) {
            throw new IllegalStateException("JWT 密钥源（" + jwtProperties.getKeySource()
                    + "）没有可用的 ACTIVE 用户 Token 签名密钥：请为 USER 作用域准备并激活密钥");
        }
        if (!signingAlg.equals(active.alg())) {
            log.warn("nway.jwt.signing-alg={} 与 USER ACTIVE 密钥算法 {} 不一致，签发将使用 ACTIVE 密钥算法",
                    signingAlg, active.alg());
        }
        if (jwtKeyProvider.signingKey(JwtKeyScope.OPEN) == null) {
            log.warn("OPEN 作用域没有 ACTIVE 密钥，开放平台 Token 暂不可签发");
        }
    }
}
