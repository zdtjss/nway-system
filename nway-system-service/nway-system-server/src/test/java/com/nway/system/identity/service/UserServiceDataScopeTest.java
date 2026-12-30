package com.nway.system.identity.service;

import com.nway.spring.jdbc.pagination.Page;
import com.nway.system.authorization.datapermission.DataPermissions;
import com.nway.system.common.datapermission.ResolvedDataScope;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.common.web.PageVo;
import com.nway.system.identity.dao.RoleDao;
import com.nway.system.identity.dao.SysDeptDao;
import com.nway.system.identity.dao.UserDao;
import com.nway.system.identity.entity.Role;
import com.nway.system.identity.entity.User;
import com.nway.system.identity.support.TokenInvalidator;
import com.nway.system.identity.web.model.UserDto;
import com.nway.system.identity.web.model.UserQuery;
import com.nway.system.tenant.dao.TenantDao;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * UserService 列表与角色绑定候选列表接入数据范围：解析后显式传入 DAO，不再改写查询字段。
 */
class UserServiceDataScopeTest {

    private final UserDao userDao = mock(UserDao.class);
    private final DataPermissions dataPermissions = mock(DataPermissions.class);
    private final TenantDao tenantDao = mock(TenantDao.class);
    private final SysDeptDao sysDeptDao = mock(SysDeptDao.class);
    private final RoleDao roleDao = mock(RoleDao.class);
    private final UserScopeGuard userScopeGuard = mock(UserScopeGuard.class);
    private final UserLoginKeyService loginKeyService = mock(UserLoginKeyService.class);
    private final TokenInvalidator tokenInvalidator = mock(TokenInvalidator.class);
    private final UserStatusCache userStatusCache = mock(UserStatusCache.class);
    private final TokenVersionPubSubService tokenVersionPubSubService = mock(TokenVersionPubSubService.class);
    private UserService userService;

    @BeforeEach
    void setUp() {
        userService = new UserService();
        ReflectionTestUtils.setField(userService, "userDao", userDao);
        ReflectionTestUtils.setField(userService, "dataPermissions", dataPermissions);
        ReflectionTestUtils.setField(userService, "tenantDao", tenantDao);
        ReflectionTestUtils.setField(userService, "sysDeptDao", sysDeptDao);
        ReflectionTestUtils.setField(userService, "roleDao", roleDao);
        ReflectionTestUtils.setField(userService, "userScopeGuard", userScopeGuard);
        ReflectionTestUtils.setField(userService, "loginKeyService", loginKeyService);
        ReflectionTestUtils.setField(userService, "tokenInvalidator", tokenInvalidator);
        ReflectionTestUtils.setField(userService, "userStatusCache", userStatusCache);
        ReflectionTestUtils.setField(userService, "tokenVersionPubSubService", tokenVersionPubSubService);

        LoginUser login = new LoginUser();
        login.setEmployeeId("E0");
        login.setTenantCode("t1");
        login.setSuperAdmin(true);
        LoginUserContext.set(login);
    }

    @AfterEach
    void cleanup() {
        LoginUserContext.clean();
    }

    @Test
    @DisplayName("queryPage：解析范围后走 queryPage(query, scope)，不再改写 employeeId/deptIdIn")
    void queryPageUsesResolvedScope() {
        UserQuery query = new UserQuery();
        query.setCurrent(1);
        query.setSize(10);
        ResolvedDataScope scope = ResolvedDataScope.dept(List.of("d1", "d2"));
        when(dataPermissions.resolve("user", "view")).thenReturn(scope);
        when(userDao.queryPage(query, scope)).thenReturn(new Page<>(List.of(), 0, 1, 10));

        PageVo<UserDto> page = userService.queryPage(query);

        assertThat(page.getTotal()).isZero();
        verify(dataPermissions).resolve("user", "view");
        verify(userDao).queryPage(query, scope);
        verify(userDao, never()).queryPage(query);
        assertThat(query.getEmployeeId()).isNull();
        assertThat(query.getDeptIdIn()).isNull();
    }

    @Test
    @DisplayName("queryForRoleBinding：同样注入解析后的数据范围")
    void queryForRoleBindingUsesResolvedScope() {
        Role role = new Role();
        role.setTenantCode(TenantUtil.PUBLIC_TENANT_CODE);
        when(roleDao.queryById("r1")).thenReturn(role);
        ResolvedDataScope scope = ResolvedDataScope.self("E1");
        when(dataPermissions.resolve("user", "view")).thenReturn(scope);
        when(userDao.queryPage(any(UserQuery.class), eq(scope)))
                .thenReturn(new Page<User>(List.of(), 0, 1, 100));

        PageVo<UserDto> page = userService.queryForRoleBinding("r1", "张");

        assertThat(page.getTotal()).isZero();
        ArgumentCaptor<UserQuery> captor = ArgumentCaptor.forClass(UserQuery.class);
        verify(userDao).queryPage(captor.capture(), eq(scope));
        UserQuery sent = captor.getValue();
        assertThat(sent.getKeyword()).isEqualTo("张");
        assertThat(sent.getTenantCode()).isNull();
        assertThat(sent.getEmployeeId()).isNull();
    }

    @Test
    @DisplayName("getById：单条读取走 UserScopeGuard view 断言，范围外直接拒绝")
    void getByIdUsesScopeGuard() {
        User target = new User();
        target.setId("u1");
        target.setEmployeeId("E9");
        when(userDao.getById("u1")).thenReturn(target);
        doThrow(new NwaySystemException(403, "目标用户不在当前数据范围内"))
                .when(userScopeGuard).assertCanAccess(target, "view");

        assertThatThrownBy(() -> userService.getById("u1"))
                .isInstanceOf(NwaySystemException.class);
        verify(userScopeGuard).assertCanAccess(target, "view");
    }

    @Test
    @DisplayName("getByIdForEdit：编辑回显走 UserScopeGuard edit 断言")
    void getByIdForEditUsesScopeGuard() {
        User target = new User();
        target.setId("u1");
        target.setEmployeeId("E9");
        when(userDao.getById("u1")).thenReturn(target);

        UserDto dto = userService.getByIdForEdit("u1");

        assertThat(dto).isNotNull();
        verify(userScopeGuard).assertCanAccess(target, "edit");
    }

    @Test
    @DisplayName("adminResetPassword：重置密码走 UserScopeGuard reset 断言")
    void adminResetPasswordUsesScopeGuard() {
        User target = new User();
        target.setEmployeeId("E9");
        target.setTenantCode("t1");
        when(userDao.getByEmployeeId("E9")).thenReturn(target);
        when(loginKeyService.adminResetPassword("E9")).thenReturn("pwd");

        assertThat(userService.adminResetPassword("E9")).isEqualTo("pwd");
        verify(userScopeGuard).assertCanAccess(target, "reset");
    }

    @Test
    @DisplayName("disableUser：禁用走 UserScopeGuard edit 断言，拒绝时不更新状态")
    void disableUserUsesScopeGuard() {
        User target = new User();
        target.setEmployeeId("E9");
        target.setTenantCode("t1");
        when(userDao.getByEmployeeId("E9")).thenReturn(target);
        doThrow(new NwaySystemException(403, "目标用户不在当前数据范围内"))
                .when(userScopeGuard).assertCanAccess(target, "edit");

        assertThatThrownBy(() -> userService.disableUser("E9"))
                .isInstanceOf(NwaySystemException.class);
        verify(userScopeGuard).assertCanAccess(target, "edit");
        verify(userDao, never()).updateStatusByEmployeeId(anyString(), anyString());
    }

    @Test
    @DisplayName("enableUser：启用走 UserScopeGuard edit 断言，拒绝时不更新状态")
    void enableUserUsesScopeGuard() {
        User target = new User();
        target.setEmployeeId("E9");
        target.setTenantCode("t1");
        when(userDao.getByEmployeeId("E9")).thenReturn(target);
        doThrow(new NwaySystemException(403, "目标用户不在当前数据范围内"))
                .when(userScopeGuard).assertCanAccess(target, "edit");

        assertThatThrownBy(() -> userService.enableUser("E9"))
                .isInstanceOf(NwaySystemException.class);
        verify(userScopeGuard).assertCanAccess(target, "edit");
        verify(userDao, never()).updateStatusByEmployeeId(anyString(), anyString());
    }
}
