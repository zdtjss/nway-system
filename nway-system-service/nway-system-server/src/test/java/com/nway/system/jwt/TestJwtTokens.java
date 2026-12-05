package com.nway.system.jwt;

import com.nway.system.config.properties.JwtProperties;

import java.time.Instant;
import java.util.List;

/**
 * 测试用 Token 签发器：使用固定的 RS256 密钥对构造真实 {@link JwtTokenService}。
 *
 * @author nway
 */
public final class TestJwtTokens {

    private static final JwtTokenService SERVICE = createService();

    private TestJwtTokens() {
    }

    public static JwtTokenService service() {
        return SERVICE;
    }

    private static JwtTokenService createService() {
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");
        JwtKeyMaterial material = new JwtKeyMaterial(generated.kid(), "RS256", JwtKeyStatus.ACTIVE,
                generated.privateKey(), generated.publicKey(), generated.publicJwk(),
                Instant.now(), null, Instant.now());
        JwtKeySet keySet = new JwtKeySet(1, List.of(material));
        JwtKeySource source = new JwtKeySource() {
            @Override
            public String type() {
                return "db";
            }

            @Override
            public JwtKeySet load(JwtKeyScope scope) {
                return keySet;
            }

            @Override
            public boolean writable() {
                return true;
            }
        };
        JwtProperties properties = new JwtProperties();
        properties.setKeySource("db");
        JwtKeyProvider provider = new JwtKeyProvider(List.of(source), properties);
        provider.initialize();
        return new JwtTokenService(provider);
    }
}
