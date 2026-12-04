package com.nway.system.jwt;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.env.Environment;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 本地缓存快照：加密落盘、启动兜底读取与无主密钥时不落盘。
 */
class JwtKeyLocalCacheTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("配置主密钥时写入加密快照并可还原私钥")
    void savesAndLoadsEncryptedSnapshot() {
        JwtKeyCrypto crypto = crypto("unit-test-jwt-key");
        JwtKeyLocalCache cache = new JwtKeyLocalCache(crypto,
                tempDir.resolve("cache.json").toString(), true);
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");
        SysJwtKeyRow row = new SysJwtKeyRow(1L, "USER", generated.kid(), "RS256", "ACTIVE",
                crypto.encrypt(Base64.getEncoder().encodeToString(generated.privateKey().getEncoded())),
                generated.publicJwk(), 2L, LocalDateTime.now(), null,
                "tester", LocalDateTime.now(), null, null);

        cache.save(JwtKeyScope.USER, 2L, List.of(row));
        JwtKeySet loaded = cache.load(JwtKeyScope.USER);

        assertThat(loaded).isNotNull();
        assertThat(loaded.version()).isEqualTo(2L);
        assertThat(loaded.activeKey().kid()).isEqualTo(generated.kid());
        assertThat(loaded.activeKey().privateKey()).isNotNull();
        assertThat(loaded.activeKey().publicKey()).isNotNull();
    }

    @Test
    @DisplayName("未配置主密钥时不写缓存，避免明文私钥落盘")
    void skipsWhenCryptoDisabled() {
        JwtKeyCrypto crypto = crypto("");
        JwtKeyLocalCache cache = new JwtKeyLocalCache(crypto,
                tempDir.resolve("cache.json").toString(), true);
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");
        SysJwtKeyRow row = new SysJwtKeyRow(1L, "USER", generated.kid(), "RS256", "ACTIVE",
                null, generated.publicJwk(), 1L, null, null, null, LocalDateTime.now(), null, null);

        cache.save(JwtKeyScope.USER, 1L, List.of(row));

        assertThat(cache.load(JwtKeyScope.USER)).isNull();
    }

    @Test
    @DisplayName("allow-local-cache=false 时不写文件，并清理既有快照")
    void respectsAllowLocalCacheSwitch() throws Exception {
        JwtKeyCrypto crypto = crypto("unit-test-jwt-key");
        Path file = tempDir.resolve("cache.json");
        JwtKeyLocalCache enabled = new JwtKeyLocalCache(crypto, file.toString(), true);
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");
        SysJwtKeyRow row = new SysJwtKeyRow(1L, "USER", generated.kid(), "RS256", "ACTIVE",
                crypto.encrypt(Base64.getEncoder().encodeToString(generated.privateKey().getEncoded())),
                generated.publicJwk(), 1L, LocalDateTime.now(), null,
                "tester", LocalDateTime.now(), null, null);
        enabled.save(JwtKeyScope.USER, 1L, List.of(row));
        assertThat(file).exists();

        JwtKeyLocalCache disabled = new JwtKeyLocalCache(crypto, file.toString(), false);
        assertThat(file).doesNotExist();
        assertThat(disabled.load(JwtKeyScope.USER)).isNull();

        disabled.save(JwtKeyScope.USER, 2L, List.of(row));
        assertThat(file).doesNotExist();
    }

    private static JwtKeyCrypto crypto(String key) {
        Environment environment = mock(Environment.class);
        when(environment.getActiveProfiles()).thenReturn(new String[]{"test"});
        return new JwtKeyCrypto(key, environment);
    }
}
