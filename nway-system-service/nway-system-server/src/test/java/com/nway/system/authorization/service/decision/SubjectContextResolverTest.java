package com.nway.system.authorization.service.decision;

import com.nway.system.common.security.LoginUser;
import com.nway.system.identity.dao.SysDeptDao;
import com.nway.system.identity.dao.SysUserDeptDao;
import com.nway.system.identity.dao.UserDao;
import com.nway.system.identity.entity.SysDept;
import com.nway.system.identity.entity.SysUserDept;
import com.nway.system.identity.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 主体上下文：部门编码取主部门 + 兼职部门并集。
 */
class SubjectContextResolverTest {

    private final UserDao userDao = mock(UserDao.class);
    private final SysDeptDao deptDao = mock(SysDeptDao.class);
    private final SysUserDeptDao userDeptDao = mock(SysUserDeptDao.class);
    private final SubjectContextResolver resolver =
            new SubjectContextResolver(userDao, deptDao, userDeptDao);

    @Test
    @DisplayName("按工号回源：合并主部门与兼职部门编码，主部门在前并去重")
    void fromEmployeeIdMergesMainAndConcurrentDepts() {
        User user = user("E1", "d1");
        when(userDao.getByEmployeeId("E1")).thenReturn(user);
        when(userDeptDao.queryByEmployee("E1")).thenReturn(List.of(
                userDept("d1"), userDept("d2"), userDept("d3")));
        when(deptDao.queryByIds(any())).thenReturn(List.of(
                dept("d3", "D03"), dept("d1", "D01"), dept("d2", "D02")));

        SubjectContext subject = resolver.fromEmployeeId("E1");

        assertThat(subject).isNotNull();
        assertThat(subject.deptCodes()).containsExactly("D01", "D02", "D03");
    }

    @Test
    @DisplayName("JWT 登录用户无部门字段：回源加载并集，结果按工号缓存")
    void fromJwtLoginUserLoadsUnionAndCaches() {
        User user = user("E2", "d1");
        when(userDao.getByEmployeeId("E2")).thenReturn(user);
        when(userDeptDao.queryByEmployee("E2")).thenReturn(List.of(userDept("d2")));
        when(deptDao.queryByIds(any())).thenReturn(List.of(dept("d1", "D01"), dept("d2", "D02")));

        LoginUser loginUser = new LoginUser();
        loginUser.setEmployeeId("E2");
        loginUser.setTenantCode("t1");

        SubjectContext first = resolver.from(loginUser);
        SubjectContext second = resolver.from(loginUser);

        assertThat(first.deptCodes()).containsExactly("D01", "D02");
        assertThat(second.deptCodes()).containsExactly("D01", "D02");
        verify(userDao, times(1)).getByEmployeeId("E2");
        verify(userDeptDao, times(1)).queryByEmployee("E2");
    }

    @Test
    @DisplayName("已装配 deptCodeList 的登录用户：直接取主部门与列表并集，不回源")
    void fromAssembledLoginUserUsesDeptCodeList() {
        LoginUser loginUser = new LoginUser();
        loginUser.setEmployeeId("E3");
        loginUser.setMainDeptCode("D01");
        loginUser.setDeptCodeList(List.of("D02", "D01", "D03", " "));

        SubjectContext subject = resolver.from(loginUser);

        assertThat(subject.deptCodes()).containsExactly("D01", "D02", "D03");
        verify(userDao, never()).getByEmployeeId(any());
    }

    @Test
    @DisplayName("无部门：返回空集合")
    void noDeptYieldsEmpty() {
        when(userDao.getByEmployeeId("E4")).thenReturn(user("E4", null));
        when(userDeptDao.queryByEmployee("E4")).thenReturn(List.of());

        SubjectContext subject = resolver.fromEmployeeId("E4");

        assertThat(subject).isNotNull();
        assertThat(subject.deptCodes()).isEmpty();
    }

    @Test
    @DisplayName("空用户/空工号：返回 null")
    void nullOrBlankUserYieldsNull() {
        assertThat(resolver.from(null)).isNull();
        assertThat(resolver.fromEmployeeId(" ")).isNull();

        LoginUser blank = new LoginUser();
        blank.setEmployeeId(" ");
        assertThat(resolver.from(blank)).isNull();
    }

    private static User user(String employeeId, String deptId) {
        User user = new User();
        user.setEmployeeId(employeeId);
        user.setTenantCode("t1");
        user.setDeptId(deptId);
        return user;
    }

    private static SysUserDept userDept(String deptId) {
        SysUserDept userDept = new SysUserDept();
        userDept.setDeptId(deptId);
        return userDept;
    }

    private static SysDept dept(String id, String code) {
        SysDept dept = new SysDept();
        dept.setId(id);
        dept.setDeptCode(code);
        return dept;
    }
}
