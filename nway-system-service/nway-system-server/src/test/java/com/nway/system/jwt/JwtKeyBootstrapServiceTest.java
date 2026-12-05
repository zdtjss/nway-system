package com.nway.system.jwt;

import com.nway.system.config.properties.JwtProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 首次启动密钥引导：无密钥时生成 ACTIVE，有 PREPARED 时直接激活。
 */
class JwtKeyBootstrapServiceTest {

    private SysJwtKeyDao keyDao;
    private JwtKeyAudit keyAudit;
    private JwtKeyBootstrapService service;

    @BeforeEach
    void setUp() {
        keyDao = mock(SysJwtKeyDao.class);
        JwtKeyCrypto keyCrypto = mock(JwtKeyCrypto.class);
        when(keyCrypto.encrypt(anyString())).thenReturn("v1:cipher");
        keyAudit = mock(JwtKeyAudit.class);
        when(keyDao.nextVersion(anyString(), anyString())).thenReturn(1L);
        service = new JwtKeyBootstrapService(keyDao, keyCrypto, new JwtProperties(), keyAudit);
    }

    @Test
    @DisplayName("无任何密钥：生成 RS256 ACTIVE 密钥并记录审计")
    void generatesActiveKeyWhenAbsent() {
        when(keyDao.listByScope(JwtKeyScope.USER.name())).thenReturn(List.of());

        service.ensureActive(JwtKeyScope.USER);

        verify(keyDao).insert(eq(JwtKeyScope.USER.name()), anyString(), eq("RS256"),
                eq(JwtKeyStatus.ACTIVE.name()), eq("v1:cipher"), anyString(), eq(1L), eq("system"));
        verify(keyAudit).record(eq("bootstrap"), eq(JwtKeyScope.USER), anyString(), eq(1L));
    }

    @Test
    @DisplayName("已有 PREPARED 密钥：直接激活，不重复生成")
    void activatesPreparedKey() {
        SysJwtKeyRow prepared = new SysJwtKeyRow(1L, JwtKeyScope.USER.name(), "kid-prepared",
                "RS256", JwtKeyStatus.PREPARED.name(), "v1:cipher", "{}", 1L,
                null, null, "system", null, null, null);
        when(keyDao.listByScope(JwtKeyScope.USER.name())).thenReturn(List.of(prepared));

        service.ensureActive(JwtKeyScope.USER);

        verify(keyDao).updateStatus(eq(JwtKeyScope.USER.name()), eq("kid-prepared"),
                eq(JwtKeyStatus.ACTIVE.name()), any(), eq(null), eq("system"));
        verify(keyDao, never()).insert(any(), anyString(), anyString(), anyString(),
                any(), anyString(), eq(1L), anyString());
    }

    @Test
    @DisplayName("已有 ACTIVE 密钥：不做任何变更")
    void keepsExistingActiveKey() {
        SysJwtKeyRow active = new SysJwtKeyRow(1L, JwtKeyScope.USER.name(), "kid-active",
                "RS256", JwtKeyStatus.ACTIVE.name(), "v1:cipher", "{}", 1L,
                null, null, "system", null, null, null);
        when(keyDao.listByScope(JwtKeyScope.USER.name())).thenReturn(List.of(active));

        service.ensureActive(JwtKeyScope.USER);

        verify(keyDao, never()).nextVersion(anyString(), anyString());
        verify(keyDao, never()).insert(any(), anyString(), anyString(), anyString(),
                any(), anyString(), eq(1L), anyString());
    }
}
