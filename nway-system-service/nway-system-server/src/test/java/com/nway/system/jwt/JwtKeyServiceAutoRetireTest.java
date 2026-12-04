package com.nway.system.jwt;

import com.nway.system.config.properties.JwtProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 定时自动退役：到期 PREVIOUS → RETIRED，关闭开关或非 DB 源时不做任何操作。
 */
class JwtKeyServiceAutoRetireTest {

    private final SysJwtKeyDao keyDao = mock(SysJwtKeyDao.class);
    private final JwtKeyCrypto keyCrypto = mock(JwtKeyCrypto.class);
    private final JwtKeyProvider keyProvider = mock(JwtKeyProvider.class);
    private final JwtProperties jwtProperties = new JwtProperties();
    private final JwtKeyVersionPublisher versionPublisher = mock(JwtKeyVersionPublisher.class);
    private final JwtKeyAudit keyAudit = mock(JwtKeyAudit.class);
    private final JwtKeyService service = new JwtKeyService(keyDao, keyCrypto, keyProvider,
            jwtProperties, versionPublisher, keyAudit);

    @Test
    @DisplayName("到期的 PREVIOUS 密钥被自动退役并递增版本")
    void retiresExpiredPreviousKeys() {
        SysJwtKeyRow expired = new SysJwtKeyRow(1L, "USER", "old-kid", "RS256", "PREVIOUS",
                null, "{}", 1L, LocalDateTime.now().minusHours(30),
                LocalDateTime.now().minusHours(1), "tester", LocalDateTime.now(), null, null);
        when(keyProvider.writable()).thenReturn(true);
        when(keyDao.listByScope("USER")).thenReturn(List.of(expired));
        when(keyDao.listByScope("OPEN")).thenReturn(List.of());
        when(keyDao.nextVersion(eq("USER"), anyString())).thenReturn(5L);

        service.autoRetire();

        verify(keyDao).updateStatus(eq("USER"), eq("old-kid"), eq("RETIRED"),
                any(LocalDateTime.class), any(LocalDateTime.class), eq("system"));
        verify(keyDao).nextVersion("USER", "system");
        verify(keyAudit).record("auto_retire", JwtKeyScope.USER, null, 5L);
    }

    @Test
    @DisplayName("关闭 auto-retire 或非 DB 源时不执行")
    void skipsWhenDisabledOrReadOnly() {
        jwtProperties.getRotation().setAutoRetire(false);
        service.autoRetire();
        verify(keyDao, never()).listByScope(anyString());

        jwtProperties.getRotation().setAutoRetire(true);
        when(keyProvider.writable()).thenReturn(false);
        service.autoRetire();
        verify(keyDao, never()).listByScope(anyString());
    }
}
