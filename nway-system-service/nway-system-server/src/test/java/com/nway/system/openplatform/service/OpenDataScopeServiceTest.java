package com.nway.system.openplatform.service;

import com.nway.system.authorization.datapermission.DataScopeResolver;
import com.nway.system.common.datapermission.ResolvedDataScope;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.identity.dao.SysDeptDao;
import com.nway.system.identity.entity.SysDept;
import com.nway.system.identity.service.UserService;
import com.nway.system.openplatform.web.context.OpenAppContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * OpenDataScopeService 代理用户范围复用 DataScopeResolver，应用范围与交集语义不变。
 */
class OpenDataScopeServiceTest {

    private final DataScopeResolver dataScopeResolver = mock(DataScopeResolver.class);
    private final UserService userService = mock(UserService.class);
    private final SysDeptDao sysDeptDao = mock(SysDeptDao.class);
    private final OpenDataScopeService service = new OpenDataScopeService();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "dataScopeResolver", dataScopeResolver);
        ReflectionTestUtils.setField(service, "userService", userService);
        ReflectionTestUtils.setField(service, "sysDeptDao", sysDeptDao);
        OpenAppContext.clear();
        LoginUserContext.clean();
    }

    @AfterEach
    void cleanup() {
        OpenAppContext.clear();
        LoginUserContext.clean();
    }

    private static void openApp(String tenantCode, String employeeId) {
        OpenAppContext.set(new OpenAppContext.OpenAppInfo(
                "app1", "测试应用", tenantCode, List.of("*"), "ALL", null, employeeId));
    }

    private static void scopeLogin(String employeeId, String tenantCode) {
        LoginUser scopeUser = new LoginUser();
        scopeUser.setEmployeeId(employeeId);
        scopeUser.setTenantCode(tenantCode);
        scopeUser.setSuperAdmin(false);
        LoginUserContext.set(scopeUser);
    }

    private static LoginUser delegate(String employeeId, String tenantCode, String mainDeptId, boolean superAdmin) {
        LoginUser user = new LoginUser();
        user.setEmployeeId(employeeId);
        user.setTenantCode(tenantCode);
        user.setMainDeptId(mainDeptId);
        user.setSuperAdmin(superAdmin);
        return user;
    }

    private static SysDept dept(String id, String code) {
        SysDept dept = new SysDept();
        dept.setId(id);
        dept.setDeptCode(code);
        return dept;
    }

    @Test
    @DisplayName("DEPT：输出解析后的部门 id 集合")
    void deptScopeMapsToDeptIds() {
        openApp("t1", "E1");
        scopeLogin("E1", "t1");
        when(userService.getByEmployeeId("E1")).thenReturn(delegate("E1", "t1", "d0", false));
        when(dataScopeResolver.resolve("nway-system", "user", "view"))
                .thenReturn(ResolvedDataScope.dept(List.of("d1", "d2")));

        OpenDataScopeService.OpenDataScope scope = service.resolve();

        assertThat(scope.unrestricted()).isFalse();
        assertThat(scope.allowedDeptIds()).containsExactlyInAnyOrder("d1", "d2");
        assertThat(scope.selfOnlyEmployeeId()).isNull();
    }

    @Test
    @DisplayName("SELF：带主部门与仅本人工号")
    void selfScopeKeepsMainDeptAndEmployee() {
        openApp("t1", "E1");
        scopeLogin("E1", "t1");
        when(userService.getByEmployeeId("E1")).thenReturn(delegate("E1", "t1", "d0", false));
        when(dataScopeResolver.resolve("nway-system", "user", "view"))
                .thenReturn(ResolvedDataScope.self("E1"));

        OpenDataScopeService.OpenDataScope scope = service.resolve();

        assertThat(scope.unrestricted()).isFalse();
        assertThat(scope.allowedDeptIds()).containsExactly("d0");
        assertThat(scope.selfOnlyEmployeeId()).isEqualTo("E1");
    }

    @Test
    @DisplayName("ALL：不限制")
    void allScopeUnrestricted() {
        openApp("t1", "E1");
        scopeLogin("E1", "t1");
        when(userService.getByEmployeeId("E1")).thenReturn(delegate("E1", "t1", "d0", false));
        when(dataScopeResolver.resolve("nway-system", "user", "view"))
                .thenReturn(ResolvedDataScope.all());

        assertThat(service.resolve().unrestricted()).isTrue();
    }

    @Test
    @DisplayName("NONE：拒绝所有")
    void noneScopeDeniesAll() {
        openApp("t1", "E1");
        scopeLogin("E1", "t1");
        when(userService.getByEmployeeId("E1")).thenReturn(delegate("E1", "t1", "d0", false));
        when(dataScopeResolver.resolve("nway-system", "user", "view"))
                .thenReturn(ResolvedDataScope.none());

        OpenDataScopeService.OpenDataScope scope = service.resolve();

        assertThat(scope.unrestricted()).isFalse();
        assertThat(scope.allowedDeptIds()).isEmpty();
        assertThat(scope.selfOnlyEmployeeId()).isNull();
    }

    @Test
    @DisplayName("代理用户为超管：不限制且不调用解析器")
    void superAdminDelegateUnrestricted() {
        openApp("t1", "E1");
        scopeLogin("E1", "t1");
        when(userService.getByEmployeeId("E1")).thenReturn(delegate("E1", "t1", "d0", true));

        assertThat(service.resolve().unrestricted()).isTrue();
        verifyNoInteractions(dataScopeResolver);
    }

    @Test
    @DisplayName("代理用户与应用不同租户：拒绝所有")
    void tenantMismatchDeniesAll() {
        openApp("t1", "E1");
        scopeLogin("E1", "t1");
        when(userService.getByEmployeeId("E1")).thenReturn(delegate("E1", "t2", "d0", false));

        OpenDataScopeService.OpenDataScope scope = service.resolve();

        assertThat(scope.unrestricted()).isFalse();
        assertThat(scope.allowedDeptIds()).isEmpty();
        verifyNoInteractions(dataScopeResolver);
    }

    @Test
    @DisplayName("无代理用户：仅受应用范围约束")
    void noDelegateUsesAppScopeOnly() {
        openApp("t1", null);

        assertThat(service.resolve().unrestricted()).isTrue();
        verifyNoInteractions(userService, dataScopeResolver);
    }

    @Test
    @DisplayName("应用范围 DEPT 展开子树后与代理用户范围取交集")
    void appScopeIntersectsDelegateScope() {
        OpenAppContext.set(new OpenAppContext.OpenAppInfo(
                "app1", "测试应用", "t1", List.of("*"), "DEPT", List.of("d1"), "E1"));
        scopeLogin("E1", "t1");
        when(userService.getByEmployeeId("E1")).thenReturn(delegate("E1", "t1", "d0", false));
        when(sysDeptDao.queryByIds(List.of("d1"))).thenReturn(List.of(dept("d1", "01")));
        when(sysDeptDao.querySubTree("01")).thenReturn(List.of(dept("d1", "01"), dept("d2", "0101")));
        when(dataScopeResolver.resolve("nway-system", "user", "view"))
                .thenReturn(ResolvedDataScope.dept(List.of("d2", "d3")));

        OpenDataScopeService.OpenDataScope scope = service.resolve();

        assertThat(scope.unrestricted()).isFalse();
        assertThat(scope.allowedDeptIds()).containsExactly("d2");
    }
}
