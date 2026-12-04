package com.nway.system.configcenter;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.configcenter.web.model.ConfigImportResult;
import com.nway.system.configcenter.web.model.ConfigSaveRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 配置中心控制器：写操作仅超级管理员。
 */
class ConfigCenterControllerTest {

    @AfterEach
    void cleanContext() {
        LoginUserContext.clean();
    }

    @Test
    @DisplayName("非超管写配置被拒绝")
    void rejectsNonSuperAdminWrite() {
        ConfigCenterService service = mock(ConfigCenterService.class);
        ConfigCenterController controller = new ConfigCenterController(service);
        LoginUserContext.set(loginUser(false));

        assertThatThrownBy(() -> controller.save(new ConfigSaveRequest("nway.jwt.expire-millis", "1000", null)))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("仅超级管理员");
    }

    @Test
    @DisplayName("超管写入正常放行")
    void allowsSuperAdminWrite() {
        ConfigCenterService service = mock(ConfigCenterService.class);
        when(service.importEnv(false)).thenReturn(new ConfigImportResult(1, 0, 0, List.of()));
        ConfigCenterController controller = new ConfigCenterController(service);
        LoginUserContext.set(loginUser(true));

        controller.importEnv(null);

        verify(service).importEnv(false);
    }

    private static LoginUser loginUser(boolean superAdmin) {
        LoginUser user = new LoginUser();
        user.setEmployeeId("20030058");
        user.setTenantCode("default");
        user.setSuperAdmin(superAdmin);
        return user;
    }
}
