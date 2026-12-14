package com.nway.system.configcenter;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.configcenter.web.model.ConfigImportResult;
import com.nway.system.configcenter.web.model.ConfigItemVo;
import com.nway.system.configcenter.web.model.ConfigSaveRequest;
import com.nway.system.jwt.JwtKeyMaterial;
import com.nway.system.jwt.JwtKeyProvider;
import com.nway.system.jwt.JwtKeyScope;
import com.nway.system.jwt.JwtKeySet;
import com.nway.system.jwt.JwtKeyStatus;
import com.nway.system.jwt.JwkUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 配置中心管理服务：掩码、只读保护、乐观锁与导入策略。
 */
class ConfigCenterServiceTest {

    private NwayConfigService configService;
    private ConfigSourceManager sourceManager;
    private SysConfigItemDao configItemDao;
    private ConfigCipher configCipher;
    private ConfigValueValidator validator;
    private ConfigChangeAudit audit;
    private JwtKeyProvider jwtKeyProvider;
    private ConfigCenterService service;

    @BeforeEach
    void setUp() {
        configService = mock(NwayConfigService.class);
        sourceManager = mock(ConfigSourceManager.class);
        configItemDao = mock(SysConfigItemDao.class);
        configCipher = mock(ConfigCipher.class);
        validator = mock(ConfigValueValidator.class);
        audit = mock(ConfigChangeAudit.class);
        jwtKeyProvider = mock(JwtKeyProvider.class);
        when(sourceManager.status()).thenReturn(dbStatus());
        when(configService.getString(anyString())).thenReturn(null);
        when(configService.getList(anyString())).thenReturn(List.of());
        when(configService.effectiveSource(anyString())).thenReturn("default");
        when(jwtKeyProvider.keySet(any())).thenReturn(JwtKeySet.empty());
        service = new ConfigCenterService(configService, sourceManager, configItemDao, configCipher,
                validator, audit, jwtKeyProvider);
    }

    @Test
    @DisplayName("列表对敏感项掩码，密钥集只读")
    void listMasksSensitiveValues() {
        when(configItemDao.listUsing()).thenReturn(List.of());
        when(configService.getString("nway.jwt.key-set")).thenReturn("plain-key-set");
        when(configService.effectiveSource("nway.jwt.key-set")).thenReturn("env");

        ConfigItemVo item = service.list(null).stream()
                .filter(vo -> "nway.jwt.key-set".equals(vo.configKey()))
                .findFirst()
                .orElseThrow();

        assertThat(item.effectiveValue()).isEqualTo("******");
        assertThat(item.sensitive()).isTrue();
        assertThat(item.editable()).isFalse();
        assertThat(item.effectiveSource()).isEqualTo("env");
    }

    @Test
    @DisplayName("按分组过滤列表")
    void listFiltersByGroup() {
        when(configItemDao.listUsingByGroup(ConfigKeyRegistry.GROUP_LOGIN)).thenReturn(List.of());

        List<ConfigItemVo> items = service.list(ConfigKeyRegistry.GROUP_LOGIN);

        assertThat(items).isNotEmpty();
        assertThat(items).allMatch(vo -> ConfigKeyRegistry.GROUP_LOGIN.equals(vo.configGroup()));
        assertThat(items).anyMatch(vo -> "nway.login.external.enabled".equals(vo.configKey()));
        verify(configItemDao, never()).listUsing();
    }

    @Test
    @DisplayName("JWT 密钥集禁止保存")
    void rejectsReadOnlyJwtKeySet() {
        assertThatThrownBy(() -> service.save(new ConfigSaveRequest("nway.jwt.key-set", "{}", null)))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("只读");
    }

    @Test
    @DisplayName("乐观锁：版本过期拒绝更新")
    void rejectsStaleVersion() {
        String key = "nway.tenant.quota.internal-qps";
        SysConfigItem existing = new SysConfigItem();
        existing.setId("1");
        existing.setVersion(3L);
        when(configItemDao.getByKey(key)).thenReturn(existing);

        assertThatThrownBy(() -> service.save(new ConfigSaveRequest(key, "10", 2L)))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("已被其他管理员修改");
        verify(configItemDao, never()).updateWithVersion(any(), anyLong());
    }

    @Test
    @DisplayName("敏感项保存加密落库，审计按敏感掩码")
    void encryptsSensitiveValueAndAudits() {
        String key = "nway.message.wxwork.corpsecret";
        when(configItemDao.getByKey(key)).thenReturn(null);
        when(configService.getString(key)).thenReturn("old-secret");
        when(configCipher.encrypt("new-secret")).thenReturn("v1:ciphertext");

        service.save(new ConfigSaveRequest(key, "new-secret", null));

        ArgumentCaptor<SysConfigItem> captor = ArgumentCaptor.forClass(SysConfigItem.class);
        verify(configItemDao).insert(captor.capture());
        assertThat(captor.getValue().getConfigValue()).isEqualTo("v1:ciphertext");
        verify(audit).record("save", key, "old-secret", "new-secret", true);
    }

    @Test
    @DisplayName("默认导入只插入缺失的非敏感项，跳过 JWT 密钥")
    void importEnvSkipsJwtAndExisting() {
        String key = "nway.tenant.quota.internal-qps";
        when(configService.environmentValue(anyString())).thenReturn(null);
        when(configService.environmentValue(key)).thenReturn("100");
        when(configItemDao.getByKey(anyString())).thenReturn(null);

        ConfigImportResult result = service.importEnv(false);

        assertThat(result.inserted()).isEqualTo(1);
        assertThat(result.updated()).isZero();
        assertThat(result.skippedKeys()).contains("nway.jwt.key-set");
        ArgumentCaptor<SysConfigItem> captor = ArgumentCaptor.forClass(SysConfigItem.class);
        verify(configItemDao).insert(captor.capture());
        assertThat(captor.getValue().getConfigKey()).isEqualTo(key);
    }

    @Test
    @DisplayName("默认导入不覆盖已有 DB 覆盖值")
    void importEnvDoesNotOverwriteWithoutForce() {
        String key = "nway.tenant.quota.internal-qps";
        SysConfigItem existing = new SysConfigItem();
        existing.setId("1");
        existing.setVersion(2L);
        when(configService.environmentValue(key)).thenReturn("100");
        when(configItemDao.getByKey(key)).thenReturn(existing);

        ConfigImportResult result = service.importEnv(false);

        assertThat(result.inserted()).isZero();
        verify(configItemDao, never()).updateWithVersion(any(), anyLong());
    }

    @Test
    @DisplayName("force=true 仍跳过全部 JWT 密钥类配置")
    void importEnvForceSkipsAllJwtSecrets() {
        when(configService.environmentValue(anyString())).thenReturn(null);

        ConfigImportResult result = service.importEnv(true);

        assertThat(result.skippedKeys()).contains("nway.jwt.key-set");
    }

    @Test
    @DisplayName("切换算法时没有对应 ACTIVE 私钥拒绝保存")
    void rejectsAsymmetricSwitchWithoutActiveKey() {
        String key = "nway.jwt.signing-alg";
        when(configItemDao.getByKey(key)).thenReturn(null);

        assertThatThrownBy(() -> service.save(new ConfigSaveRequest(key, "RS256", null)))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("prepare 并 activate");
        verify(configItemDao, never()).insert(any());
    }

    @Test
    @DisplayName("切换算法时存在对应 ACTIVE 私钥允许保存")
    void allowsAsymmetricSwitchWithActiveKey() {
        String key = "nway.jwt.signing-alg";
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");
        JwtKeyMaterial active = new JwtKeyMaterial(generated.kid(), "RS256", JwtKeyStatus.ACTIVE,
                generated.privateKey(), generated.publicKey(), generated.publicJwk(),
                Instant.now(), null, Instant.now());
        when(jwtKeyProvider.signingKey(JwtKeyScope.USER)).thenReturn(active);
        when(configItemDao.getByKey(key)).thenReturn(null);

        assertThat(service.save(new ConfigSaveRequest(key, "RS256", null))).isTrue();
        verify(configItemDao).insert(any());
    }

    @Test
    @DisplayName("reload 写入业务审计")
    void reloadAudits() {
        when(sourceManager.reloadAndPublish()).thenReturn(dbStatus());

        service.reload();

        verify(audit).record(eq("reload"), eq("(reload)"), anyString(), anyString(), eq(false));
    }

    private static ConfigSourceStatus dbStatus() {
        return new ConfigSourceStatus("db", "数据库", "hash", Instant.now(), true, null, true, List.of());
    }
}
