package com.nway.system.common.datapermission;

import com.nway.spring.jdbc.sql.SQL;
import com.nway.spring.jdbc.sql.builder.DeleteBuilder;
import com.nway.spring.jdbc.sql.builder.QueryBuilder;
import com.nway.spring.jdbc.sql.builder.UpdateBuilder;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.identity.entity.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 显式注入：Query/Update/Delete Builder、ALL 不追加、fragment 参数展开、分页 count/data 参数一致。
 */
class DataScopeSqlTest {

    private static final DataPermission<User> MAPPING = DataPermission.of(User.class)
            .dept(User::getDeptId)
            .owner(User::getEmployeeId);

    @BeforeEach
    void setUp() {
        LoginUser user = new LoginUser();
        user.setEmployeeId("E1");
        user.setRealName("测试用户");
        user.setTenantCode("t1");
        // 超管跳过租户隔离，断言只聚焦数据范围条件
        user.setSuperAdmin(true);
        LoginUserContext.set(user);
    }

    @AfterEach
    void cleanup() {
        LoginUserContext.clean();
        DataScopeContext.clear();
    }

    @Test
    @DisplayName("apply 到 QueryBuilder：SELF 追加本人等值条件")
    void applyToQueryBuilder() {
        QueryBuilder qb = SQL.query(User.class).eq(User::getStatus, "using");
        DataScopeSql.apply(qb, ResolvedDataScope.self("E1"), MAPPING);

        String sql = qb.getSql();
        assertThat(sql).contains("employee_id = ?");
        assertThat(qb.getParam()).contains("using", "E1");
    }

    @Test
    @DisplayName("apply 到 UpdateBuilder：DEPT 追加部门 IN 条件")
    void applyToUpdateBuilder() {
        UpdateBuilder ub = SQL.update(User.class)
                .set(User::getStatus, "0")
                .eq(User::getId, "id1");
        DataScopeSql.apply(ub, ResolvedDataScope.dept(List.of("d1", "d2")), MAPPING);

        String sql = ub.getSql();
        assertThat(sql).contains("dept_id IN (?, ?)");
        assertThat(ub.getParam()).contains("0", "id1", "d1", "d2");
    }

    @Test
    @DisplayName("apply 到 DeleteBuilder：SELF 追加本人条件")
    void applyToDeleteBuilder() {
        DeleteBuilder db = SQL.delete(User.class).eq(User::getId, "id1");
        DataScopeSql.apply(db, ResolvedDataScope.self("E1"), MAPPING);

        String sql = db.getSql();
        assertThat(sql).contains("employee_id = ?");
        assertThat(db.getParam()).contains("id1", "E1");
    }

    @Test
    @DisplayName("ALL 不追加任何条件")
    void allDoesNotAppend() {
        QueryBuilder qb = SQL.query(User.class).eq(User::getStatus, "using");
        DataScopeSql.apply(qb, ResolvedDataScope.all(), MAPPING);

        String sql = qb.getSql();
        assertThat(sql).doesNotContain("employee_id = ?").doesNotContain("dept_id IN").doesNotContain("1 = 0");
        assertThat(qb.getParam()).containsExactly("using", false);
    }

    @Test
    @DisplayName("fragment：标量/List/空 List 参数正确展开，ALL 返回 null")
    void fragmentExpandsParams() {
        DataScopeSql.SqlFragment self = DataScopeSql.fragment(ResolvedDataScope.self("E1"), MAPPING);
        assertThat(self).isNotNull();
        assertThat(self.sql()).isEqualTo("employee_id = ?");
        assertThat(self.params()).containsExactly("E1");

        DataScopeSql.SqlFragment dept = DataScopeSql.fragment(
                ResolvedDataScope.dept(List.of("d1", "d2")), MAPPING);
        assertThat(dept).isNotNull();
        assertThat(dept.sql()).isEqualTo("dept_id IN (?, ?)");
        assertThat(dept.params()).containsExactly("d1", "d2");

        DataScopeSql.SqlFragment none = DataScopeSql.fragment(ResolvedDataScope.none(), MAPPING);
        assertThat(none).isNotNull();
        assertThat(none.sql()).isEqualTo("1 = 0");
        assertThat(none.params()).isEmpty();

        assertThat(DataScopeSql.fragment(ResolvedDataScope.all(), MAPPING)).isNull();
        assertThat(DataScopeSql.fragment(ResolvedDataScope.ignore(), MAPPING)).isNull();
    }

    @Test
    @DisplayName("fragment：缺少映射列时 fail-closed 为 1 = 0")
    void fragmentWithoutColumnsDenies() {
        DataScopeSql.SqlFragment fragment = DataScopeSql.fragment(
                ResolvedDataScope.self("E1"), DataPermission.of(User.class));
        assertThat(fragment).isNotNull();
        assertThat(fragment.sql()).isEqualTo("1 = 0");
        assertThat(fragment.params()).isEmpty();
    }

    @Test
    @DisplayName("queryPage 多次读取 SQL/参数一致，权限条件只追加一次")
    void repeatedSqlAndParamReadsAreConsistent() {
        QueryBuilder qb = SQL.query(User.class).eq(User::getStatus, "using");
        DataScopeSql.apply(qb, ResolvedDataScope.dept(List.of("d1", "d2")), MAPPING);

        String sql1 = qb.getSql();
        List<Object> params1 = new ArrayList<>(qb.getParam());
        String sql2 = qb.getSql();
        List<Object> params2 = new ArrayList<>(qb.getParam());

        assertThat(sql1).isEqualTo(sql2);
        assertThat(params1).isEqualTo(params2);
        assertThat(sql1.split("dept_id IN", -1)).hasSize(2);
        assertThat(params1).contains("using", "d1", "d2");
    }
}
