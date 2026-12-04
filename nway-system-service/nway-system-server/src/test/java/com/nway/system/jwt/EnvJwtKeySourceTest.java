package com.nway.system.jwt;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * env 密钥源：{@code nway.jwt.key-set} JSON 解析与 scope 过滤。
 */
class EnvJwtKeySourceTest {

    @Test
    @DisplayName("解析 USER scope 的非对称密钥并保留私钥")
    void loadsKeySet() {
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");
        String privateKey = Base64.getEncoder().encodeToString(generated.privateKey().getEncoded());
        String json = """
                {"version":3,"keys":[{"kid":"k1","alg":"RS256","status":"ACTIVE","scope":"USER",
                "privateKey":"%s","publicKeyJwk":%s}]}
                """.formatted(privateKey, generated.publicJwk());
        EnvJwtKeySource source = new EnvJwtKeySource(json);

        JwtKeySet user = source.load(JwtKeyScope.USER);

        assertThat(user.version()).isEqualTo(3L);
        assertThat(user.activeKey().kid()).isEqualTo("k1");
        assertThat(user.activeKey().privateKey()).isNotNull();
        assertThat(source.load(JwtKeyScope.OPEN).keys()).isEmpty();
        assertThat(source.writable()).isFalse();
    }

    @Test
    @DisplayName("未配置 key-set 时返回空集，legacy HMAC 不受影响")
    void emptyWhenNotConfigured() {
        EnvJwtKeySource source = new EnvJwtKeySource("");

        assertThat(source.load(JwtKeyScope.USER).keys()).isEmpty();
    }
}
