package com.nway.system.jwt;

import com.nway.system.config.properties.JwtProperties;
import com.nway.system.configcenter.ConfigChangedEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 密钥快照加载、legacy 合并与启动失败策略。
 */
class JwtKeyProviderTest {

    private static final String SECRET = "nway-system-jwt-secret-key-2026-please-change-in-production";

    @Test
    @DisplayName("DB 源：加载 ACTIVE 密钥并把 JWKS 公钥暴露给验签")
    void loadsActiveKeyFromSource() {
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");
        JwtKeyMaterial material = material(generated);
        JwtKeyProvider provider = new JwtKeyProvider(
                List.of(source("db", new JwtKeySet(3, List.of(material), List.of()), true)), properties("db"));

        provider.initialize();

        assertThat(provider.version(JwtKeyScope.USER)).isEqualTo(3);
        assertThat(provider.signingKey(JwtKeyScope.USER).kid()).isEqualTo(generated.kid());
        assertThat(provider.verificationKeys(JwtKeyScope.USER)).containsKey(generated.kid());
        assertThat(provider.legacyHmacSecrets(JwtKeyScope.USER)).containsExactly(SECRET);
        assertThat(provider.writable()).isTrue();
    }

    @Test
    @DisplayName("HS 迁移期：密钥源不可用不阻断启动，legacy 验签仍可用")
    void fallsBackToLegacyWhenSourceUnavailable() {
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
        JwtProperties properties = properties("db");
        properties.setSigningAlg("HS256");

        JwtKeyProvider provider = new JwtKeyProvider(List.of(failing), properties);
        provider.initialize();

        assertThat(provider.version(JwtKeyScope.USER)).isZero();
        assertThat(provider.signingKey(JwtKeyScope.USER)).isNull();
        assertThat(provider.legacyHmacSecrets(JwtKeyScope.USER)).containsExactly(SECRET);
    }

    @Test
    @DisplayName("非对称签发：密钥源不可用拒绝启动")
    void failsStartupForAsymmetricWhenSourceUnavailable() {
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
        JwtProperties properties = properties("db");
        properties.setSigningAlg("RS256");

        JwtKeyProvider provider = new JwtKeyProvider(List.of(failing), properties);
        assertThatThrownBy(provider::initialize)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT 密钥源不可用");
    }

    @Test
    @DisplayName("轮询先比对版本：未变化不调用 load，变化后重载")
    void skipsLoadWhenVersionUnchanged() {
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");
        CountingSource source = new CountingSource(
                new JwtKeySet(5, List.of(material(generated)), List.of()), 5L);
        JwtKeyProvider provider = new JwtKeyProvider(List.of(source), properties("db"));

        provider.initialize();
        assertThat(source.loads).isEqualTo(2); // USER + OPEN 各一次

        provider.poll();
        assertThat(source.loads).isEqualTo(2);

        source.version = 6L;
        provider.poll();
        assertThat(source.loads).isEqualTo(4);
    }

    @Test
    @DisplayName("legacy HMAC 配置热更后立即刷新快照")
    void reloadsWhenLegacyConfigChanged() {
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");
        CountingSource source = new CountingSource(
                new JwtKeySet(5, List.of(material(generated)), List.of()), 5L);
        JwtProperties properties = properties("db");
        properties.setLegacyHs256Enabled(true);
        properties.setLegacyHs256Secrets(List.of());
        JwtKeyProvider provider = new JwtKeyProvider(List.of(source), properties);
        provider.initialize();
        assertThat(source.loads).isEqualTo(2); // USER + OPEN 各一次

        String legacy = "legacy-hmac-secret-key-with-enough-length-01";
        properties.setLegacyHs256Secrets(List.of(legacy));
        provider.onConfigChanged(new ConfigChangedEvent(this, "db", "hash",
                Set.of("nway.jwt.legacy-hs256-secrets")));

        assertThat(source.loads).isEqualTo(4);
        assertThat(provider.legacyHmacSecrets(JwtKeyScope.USER)).contains(legacy);
    }

    private static JwtProperties properties(String keySource) {
        JwtProperties properties = new JwtProperties();
        properties.setKeySource(keySource);
        properties.setSecret(SECRET);
        properties.setOpenSecret(SECRET);
        properties.setSigningAlg("HS256");
        properties.setLegacyHs256Enabled(true);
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
            return new JwtKeySet(version, keySet.keys(), List.of());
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
