package com.nway.system.jwt.web;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.jwt.JwtKeyScope;
import com.nway.system.jwt.JwtKeyService;
import com.nway.system.jwt.web.model.JwtKeyStatusVo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * JWT 管理接口：状态查询与写操作均仅超级管理员。
 */
class JwtKeyControllerTest {

    @AfterEach
    void cleanContext() {
        LoginUserContext.clean();
    }

    @Test
    @DisplayName("非超管查询状态被拒绝")
    void rejectsStatusForNonSuperAdmin() {
        JwtKeyService service = mock(JwtKeyService.class);
        JwtKeyController controller = new JwtKeyController(service);
        LoginUserContext.set(loginUser(false));

        assertThatThrownBy(() -> controller.status("USER"))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("仅超级管理员");
    }

    @Test
    @DisplayName("超管查询状态放行")
    void allowsStatusForSuperAdmin() {
        JwtKeyService service = mock(JwtKeyService.class);
        JwtKeyStatusVo status = new JwtKeyStatusVo("USER", 3L, "kid-1", null, null, List.of());
        when(service.status(JwtKeyScope.USER)).thenReturn(status);
        JwtKeyController controller = new JwtKeyController(service);
        LoginUserContext.set(loginUser(true));

        assertThat(controller.status("USER").getData()).isEqualTo(status);
        verify(service).status(JwtKeyScope.USER);
    }

    @Test
    @DisplayName("非超管写操作被拒绝")
    void rejectsWriteForNonSuperAdmin() {
        JwtKeyService service = mock(JwtKeyService.class);
        JwtKeyController controller = new JwtKeyController(service);
        LoginUserContext.set(loginUser(false));

        assertThatThrownBy(() -> controller.retire(
                new com.nway.system.jwt.web.model.JwtKeyActionRequest("USER", "kid-1", "RS256", false)))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("仅超级管理员");
    }

    private static LoginUser loginUser(boolean superAdmin) {
        LoginUser user = new LoginUser();
        user.setEmployeeId("20030058");
        user.setTenantCode("default");
        user.setSuperAdmin(superAdmin);
        return user;
    }
}
