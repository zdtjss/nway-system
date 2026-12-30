package com.nway.system.identity.dao;

import com.nway.spring.jdbc.SqlExecutor;
import com.nway.spring.jdbc.pagination.Page;
import com.nway.spring.jdbc.sql.builder.QueryBuilder;
import com.nway.system.common.datapermission.ResolvedDataScope;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.identity.web.model.UserQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 迁移后的 UserDao.queryPage(query, scope)：各档位 SQL/参数，以及业务筛选与权限条件 AND 叠加。
 */
class UserDaoDataScopeTest {

    private SqlExecutor sqlExecutor;
    private UserDao userDao;

    @BeforeEach
    void setUp() {
        sqlExecutor = mock(SqlExecutor.class);
        when(sqlExecutor.queryPage(any(QueryBuilder.class), anyInt(), anyInt())).thenReturn(new Page<>());
        userDao = new UserDao();
        ReflectionTestUtils.setField(userDao, "sqlExecutor", sqlExecutor);

        // 超管跳过租户隔离，断言只聚焦数据范围条件
        LoginUser user = new LoginUser();
        user.setEmployeeId("E0");
        user.setTenantCode("t1");
        user.setSuperAdmin(true);
        LoginUserContext.set(user);
    }

    @AfterEach
    void cleanup() {
        LoginUserContext.clean();
    }

    private static UserQuery newQuery() {
        UserQuery query = new UserQuery();
        query.setCurrent(1);
        query.setSize(10);
        return query;
    }

    private QueryBuilder capture(UserQuery query, ResolvedDataScope scope) {
        userDao.queryPage(query, scope);
        ArgumentCaptor<QueryBuilder> captor = ArgumentCaptor.forClass(QueryBuilder.class);
        verify(sqlExecutor).queryPage(captor.capture(), anyInt(), anyInt());
        QueryBuilder qb = captor.getValue();
        qb.getSql();
        return qb;
    }

    @Test
    @DisplayName("ALL：不追加数据范围条件")
    void allAddsNoCondition() {
        QueryBuilder qb = capture(newQuery(), ResolvedDataScope.all());

        String sql = qb.getSql();
        assertThat(sql).doesNotContain("1 = 0").doesNotContain("dept_id IN").doesNotContain("employee_id = ?");
        assertThat(qb.getParam()).doesNotContain("D1", "E2");
    }

    @Test
    @DisplayName("SELF：employee_id = 当前工号")
    void selfAddsEmployeeCondition() {
        QueryBuilder qb = capture(newQuery(), ResolvedDataScope.self("E2"));

        String sql = qb.getSql();
        assertThat(sql).contains("employee_id = ?");
        assertThat(qb.getParam()).contains("E2");
    }

    @Test
    @DisplayName("DEPT：dept_id IN (部门 id 集合)")
    void deptAddsDeptInCondition() {
        QueryBuilder qb = capture(newQuery(), ResolvedDataScope.dept(List.of("D1", "D2")));

        String sql = qb.getSql();
        assertThat(sql).contains("dept_id IN (?, ?)");
        assertThat(qb.getParam()).contains("D1", "D2");
    }

    @Test
    @DisplayName("DEPT_TREE（已展开为部门 id）：dept_id IN 展开集合")
    void deptTreeUsesExpandedDeptIds() {
        QueryBuilder qb = capture(newQuery(), ResolvedDataScope.dept(List.of("D1", "D2", "D3")));

        String sql = qb.getSql();
        assertThat(sql).contains("dept_id IN (?, ?, ?)");
        assertThat(qb.getParam()).contains("D1", "D2", "D3");
    }

    @Test
    @DisplayName("NONE：恒假条件 1 = 0")
    void noneAddsDenyCondition() {
        QueryBuilder qb = capture(newQuery(), ResolvedDataScope.none());

        String sql = qb.getSql();
        assertThat(sql).contains("1 = 0");
        assertThat(qb.getParam()).doesNotContain("D1", "E2");
    }

    @Test
    @DisplayName("用户传入的 employeeId/deptIdIn 与权限条件 AND 叠加")
    void userFiltersAreAndedWithPermissionCondition() {
        UserQuery query = newQuery();
        query.setEmployeeId("E9");
        query.setDeptIdIn(List.of("D8"));

        QueryBuilder qb = capture(query, ResolvedDataScope.dept(List.of("D1")));

        String sql = qb.getSql();
        assertThat(sql).contains("employee_id = ?");
        assertThat(sql).contains("dept_id in (?)");
        assertThat(sql).contains("dept_id IN (?)");
        assertThat(qb.getParam()).contains("E9", "D8", "D1");
        assertThat(qb.getParam().indexOf("E9")).isLessThan(qb.getParam().indexOf("D8"));
        assertThat(qb.getParam().indexOf("D8")).isLessThan(qb.getParam().indexOf("D1"));
    }

    @Test
    @DisplayName("SELF 且用户传入其他工号：两个 employee_id 条件 AND 叠加（结果为空）")
    void selfAndUserEmployeeFilterAreAnded() {
        UserQuery query = newQuery();
        query.setEmployeeId("E9");

        QueryBuilder qb = capture(query, ResolvedDataScope.self("E2"));

        String sql = qb.getSql();
        assertThat(sql.split("employee_id = \\?", -1)).hasSize(3);
        assertThat(qb.getParam()).contains("E9", "E2");
    }
}
