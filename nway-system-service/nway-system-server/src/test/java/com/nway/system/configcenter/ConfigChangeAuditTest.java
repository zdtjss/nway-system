package com.nway.system.configcenter;

import com.nway.system.audit.dao.AuditLogDao;
import com.nway.system.audit.entity.AuditLog;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.common.util.ClientIpResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 配置中心业务审计：敏感值只记掩码。
 */
class ConfigChangeAuditTest {

    @AfterEach
    void cleanContext() {
        LoginUserContext.clean();
    }

    @Test
    @DisplayName("敏感配置审计不包含明文")
    void masksSensitiveValues() {
        AuditLogDao auditLogDao = mock(AuditLogDao.class);
        ClientIpResolver clientIpResolver = mock(ClientIpResolver.class);
        ConfigChangeAudit audit = new ConfigChangeAudit(auditLogDao, clientIpResolver);

        LoginUser user = new LoginUser();
        user.setEmployeeId("20030058");
        user.setRealName("测试管理员");
        user.setTenantCode("default");
        LoginUserContext.set(user);

        audit.record("save", "nway.message.wxwork.corpsecret", "old-plain", "new-plain", true);

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogDao).insert(captor.capture());
        AuditLog entry = captor.getValue();
        assertThat(entry.getOperationType()).isEqualTo("ConfigCenter.save");
        assertThat(entry.getRequestParams())
                .contains("key=nway.message.wxwork.corpsecret")
                .contains("old=******")
                .contains("new=******")
                .doesNotContain("old-plain")
                .doesNotContain("new-plain");
    }

    @Test
    @DisplayName("非敏感配置记录完整新旧值")
    void recordsPlainValuesForNonSensitive() {
        AuditLogDao auditLogDao = mock(AuditLogDao.class);
        ConfigChangeAudit audit = new ConfigChangeAudit(auditLogDao, mock(ClientIpResolver.class));
        LoginUser user = new LoginUser();
        user.setEmployeeId("20030058");
        user.setTenantCode("default");
        LoginUserContext.set(user);

        audit.record("save", "nway.jwt.expire-millis", "1000", "2000", false);

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogDao).insert(captor.capture());
        assertThat(captor.getValue().getRequestParams()).contains("old=1000").contains("new=2000");
    }
}
