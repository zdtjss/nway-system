package com.nway.system.configcenter;

import com.nway.system.common.exception.NwaySystemException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 敏感配置加解密与主密钥缺失策略。
 */
class ConfigCipherTest {

    @Test
    @DisplayName("有主密钥时 AES-GCM 往返一致，密文带 v1: 前缀")
    void roundTrip() {
        ConfigCipher cipher = new ConfigCipher("unit-test-master-key", environment("local"));
        String encrypted = cipher.encrypt("plain-value");

        assertThat(encrypted).startsWith("v1:");
        assertThat(encrypted).doesNotContain("plain-value");
        assertThat(cipher.decrypt(encrypted)).isEqualTo("plain-value");
    }

    @Test
    @DisplayName("开发环境无主密钥时明文存储")
    void plaintextInDevWithoutKey() {
        ConfigCipher cipher = new ConfigCipher("", environment("local"));
        assertThat(cipher.encrypt("plain-value")).isEqualTo("plain-value");
        assertThat(cipher.decrypt("plain-value")).isEqualTo("plain-value");
    }

    @Test
    @DisplayName("非开发环境无主密钥时拒绝保存敏感值")
    void strictWithoutKeyRejects() {
        ConfigCipher cipher = new ConfigCipher("", environment("prod"));
        assertThatThrownBy(() -> cipher.encrypt("plain-value"))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("NWAY_CONFIG_CRYPTO_KEY");
    }

    @Test
    @DisplayName("主密钥不一致时解密失败")
    void wrongKeyFails() {
        ConfigCipher encoder = new ConfigCipher("key-a", environment("local"));
        ConfigCipher decoder = new ConfigCipher("key-b", environment("local"));
        String encrypted = encoder.encrypt("plain-value");

        assertThatThrownBy(() -> decoder.decrypt(encrypted))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("解密失败");
    }

    @Test
    @DisplayName("以 v1: 开头的历史明文不会被误判为密文")
    void v1PlaintextNotTreatedAsCipher() {
        ConfigCipher cipher = new ConfigCipher("unit-test-master-key", environment("local"));

        assertThat(cipher.isEncrypted("v1:not-a-base64-cipher")).isFalse();
        assertThat(cipher.decrypt("v1:not-a-base64-cipher")).isEqualTo("v1:not-a-base64-cipher");
        // 重新加密时不会被当作已加密值跳过
        assertThat(cipher.encrypt("v1:not-a-base64-cipher")).startsWith("v1:").isNotEqualTo("v1:not-a-base64-cipher");
    }

    @Test
    @DisplayName("v1: + 合法 Base64 的明文不再被误判为密文")
    void validBase64PlaintextWithV1PrefixIsEncrypted() {
        ConfigCipher cipher = new ConfigCipher("unit-test-master-key", environment("local"));
        String plaintext = "v1:" + Base64.getEncoder().encodeToString(new byte[13]);

        assertThat(cipher.isEncrypted(plaintext)).isFalse();
        assertThat(cipher.decrypt(plaintext)).isEqualTo(plaintext);
        assertThat(cipher.encrypt(plaintext)).startsWith("v1:").isNotEqualTo(plaintext);
    }

    private static Environment environment(String... profiles) {
        Environment environment = mock(Environment.class);
        when(environment.getActiveProfiles()).thenReturn(profiles);
        return environment;
    }
}
