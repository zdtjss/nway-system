package com.nway.system.jwt;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DB 密钥源：版本一致性、私钥解密降级与 RETIRED 过滤。
 */
class DbJwtKeySourceTest {

    private final SysJwtKeyDao keyDao = mock(SysJwtKeyDao.class);
    private final JwtKeyCrypto keyCrypto = mock(JwtKeyCrypto.class);
    private final JwtKeyLocalCache localCache = mock(JwtKeyLocalCache.class);
    private final DbJwtKeySource source = new DbJwtKeySource(keyDao, keyCrypto, localCache);

    @Test
    @DisplayName("读取行后版本变化时重试，返回的密钥与版本一致")
    void retriesWhenVersionChangesDuringRead() {
        JwkUtils.GeneratedKey oldKey = JwkUtils.generate("RS256");
        JwkUtils.GeneratedKey newKey = JwkUtils.generate("RS256");
        SysJwtKeyRow oldRow = row("USER", oldKey, JwtKeyStatus.ACTIVE, null);
        SysJwtKeyRow newRow = row("USER", newKey, JwtKeyStatus.ACTIVE, null);
        when(keyDao.version("USER")).thenReturn(1L, 2L, 2L, 2L);
        when(keyDao.listByScope("USER")).thenReturn(List.of(oldRow), List.of(newRow));

        JwtKeySet keySet = source.load(JwtKeyScope.USER);

        assertThat(keySet.version()).isEqualTo(2L);
        assertThat(keySet.keys()).extracting(JwtKeyMaterial::kid)
                .containsExactly(newKey.kid())
                .doesNotContain(oldKey.kid());
        verify(localCache).save(JwtKeyScope.USER, 2L, List.of(newRow));
    }

    @Test
    @DisplayName("私钥解密失败保留公钥用于验签")
    void keepsPublicKeyWhenPrivateDecryptFails() {
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");
        SysJwtKeyRow row = row("USER", generated, JwtKeyStatus.ACTIVE, "v1:broken");
        when(keyDao.version("USER")).thenReturn(3L, 3L);
        when(keyDao.listByScope("USER")).thenReturn(List.of(row));
        when(keyCrypto.decrypt(any())).thenThrow(new IllegalStateException("主密钥不一致"));

        JwtKeySet keySet = source.load(JwtKeyScope.USER);

        JwtKeyMaterial material = keySet.keys().get(0);
        assertThat(material.privateKey()).isNull();
        assertThat(material.publicKey()).isNotNull();
        assertThat(keySet.verificationKeys()).containsKey(generated.kid());
    }

    @Test
    @DisplayName("RETIRED 密钥不进入验签集与 JWKS")
    void filtersRetiredKeysFromVerification() {
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");
        SysJwtKeyRow retired = new SysJwtKeyRow(1L, "USER", generated.kid(), "RS256", "RETIRED",
                null, "{}", 4L, LocalDateTime.now(), LocalDateTime.now(), "tester",
                LocalDateTime.now(), null, null);
        when(keyDao.version("USER")).thenReturn(4L, 4L);
        when(keyDao.listByScope("USER")).thenReturn(List.of(retired));

        JwtKeySet keySet = source.load(JwtKeyScope.USER);

        assertThat(keySet.keys()).hasSize(1);
        assertThat(keySet.verificationKeys()).isEmpty();
        assertThat(keySet.jwksKeys()).isEmpty();
    }

    @Test
    @DisplayName("currentVersion 直接读取源端版本")
    void exposesCurrentVersion() {
        when(keyDao.version("USER")).thenReturn(9L);
        assertThat(source.currentVersion(JwtKeyScope.USER)).isEqualTo(9L);
    }

    private static SysJwtKeyRow row(String scope, JwkUtils.GeneratedKey generated,
                                    JwtKeyStatus status, String privateCipher) {
        return new SysJwtKeyRow(1L, scope, generated.kid(), "RS256", status.name(),
                privateCipher, generated.publicJwk(), 1L, LocalDateTime.now(), null,
                "tester", LocalDateTime.now(), null, null);
    }
}
