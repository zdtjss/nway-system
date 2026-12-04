package com.nway.system.jwt;

import com.nway.system.configcenter.ApolloConfigSource;
import com.nway.system.configcenter.NacosConfigSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Apollo/Nacos JWT 密钥源注册。
 * <p>
 * 仅在 {@code nway.jwt.key-source=apollo|nacos} 时被 {@link JwtKeyProvider} 选用；
 * 未配置连接参数时仍注册 Bean，但加载会失败并提示补齐参数后重启。
 *
 * @author nway
 */
@Configuration
public class JwtKeySourceConfig {

    @Bean
    public JwtKeySource apolloJwtKeySource(ApolloConfigSource apolloConfigSource) {
        return new ConfigCenterJwtKeySource(ApolloConfigSource.TYPE, apolloConfigSource);
    }

    @Bean
    public JwtKeySource nacosJwtKeySource(NacosConfigSource nacosConfigSource) {
        return new ConfigCenterJwtKeySource(NacosConfigSource.TYPE, nacosConfigSource);
    }
}
