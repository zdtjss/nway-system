package com.nway.system.identity.service;

import com.nway.system.authorization.datapermission.DataScopeResolver;
import com.nway.system.authorization.service.grant.AuthorizationGuard;
import com.nway.system.common.datapermission.ResolvedDataScope;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.identity.dao.SysDeptDao;
import com.nway.system.identity.dao.SysPositionDao;
import com.nway.system.identity.dao.SysUserDeptDao;
import com.nway.system.identity.dao.SysUserPositionDao;
import com.nway.system.identity.dao.UserDao;
import com.nway.system.identity.entity.SysDept;
import com.nway.system.identity.web.model.DeptTreeVO;
import com.nway.system.tenant.dao.TenantDao;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DeptService.getPermissionScopedTree 复用 DataScopeResolver：ALL/DEPT/SELF/NONE 与超管分支。
 */
class DeptServiceDataScopeTest {

    private final SysDeptDao sysDeptDao = mock(SysDeptDao.class);
    private final SysUserDeptDao userDeptDao = mock(SysUserDeptDao.class);
    private final UserDao userDao = mock(UserDao.class);
    private final TenantDao tenantDao = mock(TenantDao.class);
    private final SysUserPositionDao userPositionDao = mock(SysUserPositionDao.class);
    private final SysPositionDao positionDao = mock(SysPositionDao.class);
    private final DataScopeResolver dataScopeResolver = mock(DataScopeResolver.class);
    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
    private final AuthorizationGuard authorizationGuard = mock(AuthorizationGuard.class);
    private final DeptService deptService = new DeptService(
            sysDeptDao, userDeptDao, userDao, tenantDao, userPositionDao, positionDao,
            dataScopeResolver, eventPublisher, authorizationGuard);

    @BeforeEach
    void setUp() {
        LoginUserContext.clean();
        when(tenantDao.getByCode(anyString())).thenReturn(null);
    }

    @AfterEach
    void cleanup() {
        LoginUserContext.clean();
    }

    private static LoginUser login(String employeeId, String mainDeptId, boolean superAdmin) {
        LoginUser user = new LoginUser();
        user.setEmployeeId(employeeId);
        user.setTenantCode("t1");
        user.setMainDeptId(mainDeptId);
        user.setSuperAdmin(superAdmin);
        LoginUserContext.set(user);
        return user;
    }

    private static SysDept dept(String id, String code, String parentId) {
        SysDept dept = new SysDept();
        dept.setId(id);
        dept.setDeptCode(code);
        dept.setParentId(parentId);
        dept.setDeptName("部门" + code);
        return dept;
    }

    @Test
    @DisplayName("超管：直接查询全部部门，不解析数据范围")
    void superAdminReturnsAll() {
        login("E0", null, true);
        when(sysDeptDao.queryAll()).thenReturn(List.of(dept("d1", "01", null)));

        List<DeptTreeVO> tree = deptService.getPermissionScopedTree();

        assertThat(tree).hasSize(1);
        verifyNoInteractions(dataScopeResolver);
    }

    @Test
    @DisplayName("ALL：查询全部部门")
    void allReturnsAll() {
        login("E1", "d0", false);
        when(dataScopeResolver.resolve("user", "view")).thenReturn(ResolvedDataScope.all());
        when(sysDeptDao.queryAll()).thenReturn(List.of(dept("d1", "01", null)));

        List<DeptTreeVO> tree = deptService.getPermissionScopedTree();

        assertThat(tree).hasSize(1);
        verify(sysDeptDao).queryAll();
    }

    @Test
    @DisplayName("DEPT：按解析后的部门 id 集合查询并构建树")
    void deptQueriesByIds() {
        login("E1", "d0", false);
        when(dataScopeResolver.resolve("user", "view"))
                .thenReturn(ResolvedDataScope.dept(List.of("d1", "d2")));
        when(sysDeptDao.queryByIds(List.of("d1", "d2"))).thenReturn(List.of(
                dept("d1", "01", null), dept("d2", "0101", "d1")));

        List<DeptTreeVO> tree = deptService.getPermissionScopedTree();

        assertThat(tree).hasSize(1);
        assertThat(tree.get(0).getDeptCode()).isEqualTo("01");
        assertThat(tree.get(0).getChildren()).hasSize(1);
        verify(sysDeptDao).queryByIds(List.of("d1", "d2"));
    }

    @Test
    @DisplayName("SELF：仍按主部门解析")
    void selfResolvesMainDept() {
        login("E1", "d0", false);
        when(dataScopeResolver.resolve("user", "view")).thenReturn(ResolvedDataScope.self("E1"));
        when(sysDeptDao.queryById("d0")).thenReturn(dept("d0", "01", null));

        List<DeptTreeVO> tree = deptService.getPermissionScopedTree();

        assertThat(tree).hasSize(1);
        verify(sysDeptDao).queryById("d0");
    }

    @Test
    @DisplayName("NONE：返回空树，不查询部门")
    void noneReturnsEmpty() {
        login("E1", "d0", false);
        when(dataScopeResolver.resolve("user", "view")).thenReturn(ResolvedDataScope.none());

        List<DeptTreeVO> tree = deptService.getPermissionScopedTree();

        assertThat(tree).isEmpty();
        verifyNoInteractions(sysDeptDao);
    }
}
