package com.nway.system.authorization.service.grant;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.identity.entity.Role;
import com.nway.system.portal.dao.AppDao;
import com.nway.system.portal.entity.App;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 角色可授权应用范围：非平台级角色只能写「角色租户 / default / public」的应用。
 */
@DisplayName("RoleAppScopeGuard：角色应用范围")
class RoleAppScopeGuardTest {

    private final AppDao appDao = mock(AppDao.class);
    private RoleAppScopeGuard guard;

    @BeforeEach
    void setUp() {
        guard = new RoleAppScopeGuard(appDao);
    }

    @AfterEach
    void tearDown() {
        com.nway.system.common.security.LoginUserContext.clean();
    }

    private static Role role(String appCode, String tenantCode) {
        Role role = new Role();
        role.setId("r1");
        role.setAppCode(appCode);
        role.setTenantCode(tenantCode);
        return role;
    }

    private static App app(String appCode, String tenantCode) {
        App app = new App();
        app.setAppCode(appCode);
        app.setTenantCode(tenantCode);
        return app;
    }

    @Test
    @DisplayName("平台级角色：不限制且不查应用")
    void platformRoleNotLimited() {
        guard.assertAllowed(role("*", "A"), "any-app");
        verify(appDao, never()).getByCode("any-app");
    }

    @Test
    @DisplayName("角色所属应用：直接放行")
    void sameAppAllowed() {
        guard.assertAllowed(role("wform", "A"), "wform");
        verify(appDao, never()).getByCode("wform");
    }

    @Test
    @DisplayName("本租户应用：放行")
    void roleTenantAppAllowed() {
        when(appDao.getByCode("oa")).thenReturn(app("oa", "A"));
        guard.assertAllowed(role("wform", "A"), "oa");
    }

    @Test
    @DisplayName("default / public 应用：放行")
    void sharedAppsAllowed() {
        when(appDao.getByCode("nway-system")).thenReturn(app("nway-system", "default"));
        when(appDao.getByCode("kql")).thenReturn(app("kql", "public"));

        guard.assertAllowed(role("wform", "A"), "nway-system");
        guard.assertAllowed(role("wform", "A"), "kql");
    }

    @Test
    @DisplayName("其他租户私有应用：拒绝")
    void otherTenantPrivateAppRejected() {
        when(appDao.getByCode("other")).thenReturn(app("other", "B"));

        assertThatThrownBy(() -> guard.assertAllowed(role("wform", "A"), "other"))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("不在角色租户");
    }
}
