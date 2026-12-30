package com.nway.system.common.datapermission;

import com.nway.spring.jdbc.annotation.Column;
import com.nway.spring.jdbc.annotation.Table;
import com.nway.spring.jdbc.sql.SQL;
import com.nway.spring.jdbc.sql.builder.DeleteBuilder;
import com.nway.spring.jdbc.sql.builder.QueryBuilder;
import com.nway.spring.jdbc.sql.builder.UpdateBuilder;
import com.nway.system.common.persistence.BaseEntity;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 注解策略集成：走真实 SQL.query / SQL.update / SQL.delete 构建器，
 * 验证租户策略与数据范围策略以 AND 叠加、无上下文 fail-closed、IGNORE 放行但不关租户。
 */
class DataScopeAnnotationIntegrationTest {

    @Table("biz_test_doc")
    static class TestDoc extends BaseEntity {
        @Column(permissionStrategy = DeptDataScopeStrategy.class)
        private String deptId;

        @Column(permissionStrategy = SelfDataScopeStrategy.class)
        private String ownerEmployeeId;

        public String getDeptId() {
            return deptId;
        }

        public void setDeptId(String deptId) {
            this.deptId = deptId;
        }

        public String getOwnerEmployeeId() {
            return ownerEmployeeId;
        }

        public void setOwnerEmployeeId(String ownerEmployeeId) {
            this.ownerEmployeeId = ownerEmployeeId;
        }
    }

    @AfterEach
    void cleanup() {
        LoginUserContext.clean();
        DataScopeContext.clear();
    }

    private static void loginNormal() {
        LoginUser user = new LoginUser();
        user.setEmployeeId("E1");
        user.setRealName("测试用户");
        user.setTenantCode("t1");
        user.setSuperAdmin(false);
        LoginUserContext.set(user);
    }

    private static void loginSuperAdmin() {
        LoginUser user = new LoginUser();
        user.setEmployeeId("E0");
        user.setRealName("超管");
        user.setTenantCode("t1");
        user.setSuperAdmin(true);
        LoginUserContext.set(user);
    }

    @Test
    @DisplayName("租户条件与部门范围条件 AND 叠加")
    void tenantAndDeptConditionsAreAnded() {
        loginNormal();
        DataScopeContext.run(ResolvedDataScope.dept(List.of("d1", "d2")), () -> {
            QueryBuilder qb = SQL.query(TestDoc.class);
            String sql = qb.getSql();
            assertThat(sql).contains("tenant_code IN (?, ?)");
            assertThat(sql).contains("dept_id IN (?, ?)");
            assertThat(qb.getParam()).contains("t1", "public", "d1", "d2");
        });
    }

    @Test
    @DisplayName("DEPT 档位只追加部门列条件")
    void deptScopeOnlyUsesDeptColumn() {
        loginNormal();
        DataScopeContext.run(ResolvedDataScope.dept(List.of("d1")), () -> {
            QueryBuilder qb = SQL.query(TestDoc.class);
            String sql = qb.getSql();
            assertThat(sql).contains("dept_id IN (?)");
            assertThat(sql).doesNotContain("owner_employee_id =");
        });
    }

    @Test
    @DisplayName("SELF 档位只追加本人列条件")
    void selfScopeOnlyUsesOwnerColumn() {
        loginNormal();
        DataScopeContext.run(ResolvedDataScope.self("E1"), () -> {
            QueryBuilder qb = SQL.query(TestDoc.class);
            String sql = qb.getSql();
            assertThat(sql).contains("owner_employee_id = ?");
            assertThat(sql).doesNotContain("dept_id IN");
            assertThat(qb.getParam()).contains("E1");
        });
    }

    @Test
    @DisplayName("无上下文 fail-closed：数据范围策略生成 1 = 0")
    void missingContextDenies() {
        loginSuperAdmin();
        DataScopeContext.clear();

        QueryBuilder qb = SQL.query(TestDoc.class);
        String sql = qb.getSql();
        assertThat(sql).contains("1 = 0");
        assertThat(qb.getParam()).doesNotContain("d1", "E1");
    }

    @Test
    @DisplayName("IGNORE 放行数据范围，但租户隔离仍生效")
    void ignoreSkipsDataScopeButKeepsTenantIsolation() {
        loginNormal();
        DataScopeContext.run(ResolvedDataScope.ignore(), () -> {
            QueryBuilder qb = SQL.query(TestDoc.class);
            String sql = qb.getSql();
            assertThat(sql).contains("tenant_code IN (?, ?)");
            assertThat(sql).doesNotContain("dept_id IN");
            assertThat(sql).doesNotContain("owner_employee_id =");
            assertThat(qb.getParam()).contains("t1", "public").doesNotContain("d1", "E1");
        });
    }

    @Test
    @DisplayName("UPDATE 与 DELETE 同样受数据范围约束")
    void updateAndDeleteAreScoped() {
        loginNormal();
        DataScopeContext.run(ResolvedDataScope.dept(List.of("d1")), () -> {
            UpdateBuilder ub = SQL.update(TestDoc.class)
                    .set(TestDoc::getDeptId, "dX")
                    .eq(TestDoc::getId, "id1");
            String updateSql = ub.getSql();
            assertThat(updateSql).contains("dept_id IN (?)");
            assertThat(updateSql).contains("tenant_code = ?");
            assertThat(ub.getParam()).contains("t1", "d1", "id1");

            DeleteBuilder db = SQL.delete(TestDoc.class).eq(TestDoc::getId, "id1");
            String deleteSql = db.getSql();
            assertThat(deleteSql).contains("dept_id IN (?)");
            assertThat(deleteSql).contains("tenant_code = ?");
            assertThat(db.getParam()).contains("t1", "d1", "id1");
        });
    }

    @Test
    @DisplayName("INSERT 不追加数据范围条件（即使上下文为 NONE）")
    void insertDoesNotAppendDataScope() {
        loginNormal();
        TestDoc doc = new TestDoc();
        doc.setDeptId("d1");
        doc.setOwnerEmployeeId("E1");

        DataScopeContext.run(ResolvedDataScope.none(), () -> {
            String sql = SQL.insert(TestDoc.class).use(doc).getSql();
            assertThat(sql).doesNotContain(" where ");
            assertThat(sql).doesNotContain("1 = 0");
        });
    }
}
