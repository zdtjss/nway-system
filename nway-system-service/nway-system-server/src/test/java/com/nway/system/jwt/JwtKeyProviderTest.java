package com.nway.system.jwt;

import com.nway.system.config.properties.JwtProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 密钥快照加载与启动失败策略。
 */
class JwtKeyProviderTest {

    @Test
    @DisplayName("DB 源：加载 ACTIVE 密钥并把 JWKS 公钥暴露给验签")
    void loadsActiveKeyFromSource() {
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");
        JwtKeyMaterial material = material(generated);
        JwtKeyProvider provider = new JwtKeyProvider(
                List.of(source("db", new JwtKeySet(3, List.of(material)), true)), properties("db"));

        provider.initialize();

        assertThat(provider.version(JwtKeyScope.USER)).isEqualTo(3);
        assertThat(provider.signingKey(JwtKeyScope.USER).kid()).isEqualTo(generated.kid());
        assertThat(provider.verificationKeys(JwtKeyScope.USER)).containsKey(generated.kid());
        assertThat(provider.writable()).isTrue();
    }

    @Test
    @DisplayName("密钥源不可用：拒绝启动")
    void failsStartupWhenSourceUnavailable() {
        JwtKeySource failing = new JwtKeySource() {
            @Override
            public String type() {
                return "db";
            }

            @Override
            public JwtKeySet load(JwtKeyScope scope) {
                throw new IllegalStateException("db down");
            }

            @Override
            public boolean writable() {
                return true;
            }
        };
        JwtKeyProvider provider = new JwtKeyProvider(List.of(failing), properties("db"));

        assertThatThrownBy(provider::initialize)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT 密钥源不可用");
    }

    @Test
    @DisplayName("轮询先比对版本：未变化不调用 load，变化后重载")
    void skipsLoadWhenVersionUnchanged() {
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");
        CountingSource source = new CountingSource(
                new JwtKeySet(5, List.of(material(generated))), 5L);
        JwtKeyProvider provider = new JwtKeyProvider(List.of(source), properties("db"));

        provider.initialize();
        assertThat(source.loads).isEqualTo(2); // USER + OPEN 各一次

        provider.poll();
        assertThat(source.loads).isEqualTo(2);

        source.version = 6L;
        provider.poll();
        assertThat(source.loads).isEqualTo(4);
    }

    private static JwtProperties properties(String keySource) {
        JwtProperties properties = new JwtProperties();
        properties.setKeySource(keySource);
        return properties;
    }

    private static JwtKeyMaterial material(JwkUtils.GeneratedKey generated) {
        return new JwtKeyMaterial(generated.kid(), "RS256", JwtKeyStatus.ACTIVE,
                generated.privateKey(), generated.publicKey(), generated.publicJwk(),
                Instant.now(), null, Instant.now());
    }

    private static JwtKeySource source(String type, JwtKeySet keySet, boolean writable) {
        return new JwtKeySource() {
            @Override
            public String type() {
                return type;
            }

            @Override
            public JwtKeySet load(JwtKeyScope scope) {
                return keySet;
            }

            @Override
            public boolean writable() {
                return writable;
            }
        };
    }

    /**
     * 记录 load 次数并暴露可变更版本，用于验证版本预检。
     */
    private static final class CountingSource implements JwtKeySource {

        private final JwtKeySet keySet;
        private volatile long version;
        private int loads;

        private CountingSource(JwtKeySet keySet, long version) {
            this.keySet = keySet;
            this.version = version;
        }

        @Override
        public String type() {
            return "db";
        }

        @Override
        public JwtKeySet load(JwtKeyScope scope) {
            loads++;
            return new JwtKeySet(version, keySet.keys());
        }

        @Override
        public Long currentVersion(JwtKeyScope scope) {
            return version;
        }

        @Override
        public boolean writable() {
            return true;
        }
    }
}
