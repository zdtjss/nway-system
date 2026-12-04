package com.nway.system.jwt;

import com.nway.system.common.exception.NwaySystemException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 私钥加解密：开发环境可明文、生产缺主密钥 fail-closed、密文往返。
 */
class JwtKeyCryptoTest {

    @Test
    @DisplayName("开发环境未配置主密钥：明文往返")
    void allowsPlaintextInDev() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("dev");
        JwtKeyCrypto crypto = new JwtKeyCrypto("", environment);

        assertThat(crypto.isEnabled()).isFalse();
        assertThat(crypto.encrypt("pem")).isEqualTo("pem");
        assertThat(crypto.decrypt("pem")).isEqualTo("pem");
    }

    @Test
    @DisplayName("生产环境未配置主密钥：拒绝加密")
    void rejectsPlaintextInProduction() {
        JwtKeyCrypto crypto = new JwtKeyCrypto("", new MockEnvironment());

        assertThatThrownBy(() -> crypto.encrypt("pem"))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("JWT_CRYPTO_KEY");
    }

    @Test
    @DisplayName("配置主密钥：AES-GCM 密文往返，前缀 v1:")
    void encryptsAndDecryptsWithKey() {
        MockEnvironment environment = new MockEnvironment();
        JwtKeyCrypto crypto = new JwtKeyCrypto("test-master-key-0123456789", environment);

        String ciphertext = crypto.encrypt("private-key-material");
        assertThat(ciphertext).startsWith("v1:");
        assertThat(crypto.decrypt(ciphertext)).isEqualTo("private-key-material");
    }
}
