package com.nway.system.common.datapermission;

import com.nway.spring.jdbc.sql.SqlType;
import com.nway.spring.jdbc.sql.permission.WhereCondition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 部门列注解策略：SELECT/UPDATE/DELETE 追加；INSERT 不追加；无上下文/空集合/NONE fail-closed。
 */
class DeptDataScopeStrategyTest {

    private final DeptDataScopeStrategy strategy = new DeptDataScopeStrategy();

    @AfterEach
    void cleanup() {
        DataScopeContext.clear();
    }

    @Test
    @DisplayName("IGNORE/ALL/SELF 不追加条件")
    void ignoreAllSelfReturnNull() {
        for (ResolvedDataScope scope : List.of(
                ResolvedDataScope.ignore(), ResolvedDataScope.all(), ResolvedDataScope.self("E1"))) {
            DataScopeContext.run(scope, () ->
                    assertThat(strategy.getSqlSegment(SqlType.SELECT, "dept_id")).isNull());
        }
    }

    @Test
    @DisplayName("DEPT 生成 IN 占位符与参数，占位符数量与参数一致")
    void deptGeneratesInCondition() {
        DataScopeContext.run(ResolvedDataScope.dept(List.of("d1", "d2")), () -> {
            WhereCondition c = strategy.getSqlSegment(SqlType.SELECT, "dept_id");
            assertThat(c).isNotNull();
            assertThat(c.getExpr()).isEqualTo("dept_id IN (?, ?)");
            assertThat(c.getValue()).isEqualTo(List.of("d1", "d2"));
            long placeholders = c.getExpr().chars().filter(ch -> ch == '?').count();
            assertThat(placeholders).isEqualTo(((List<?>) c.getValue()).size());
        });
    }

    @Test
    @DisplayName("空部门集合（防御）归一为 1 = 0")
    void emptyDeptCollectionDenies() {
        ResolvedDataScope empty = new ResolvedDataScope(ResolvedDataScope.Kind.DEPT, null, List.of());
        DataScopeContext.run(empty, () -> {
            WhereCondition c = strategy.getSqlSegment(SqlType.SELECT, "dept_id");
            assertThat(c.getExpr()).isEqualTo("1 = 0");
            assertThat((List<?>) c.getValue()).isEmpty();
        });
    }

    @Test
    @DisplayName("NONE 生成 1 = 0")
    void noneDenies() {
        DataScopeContext.run(ResolvedDataScope.none(), () -> {
            WhereCondition c = strategy.getSqlSegment(SqlType.UPDATE, "dept_id");
            assertThat(c.getExpr()).isEqualTo("1 = 0");
            assertThat((List<?>) c.getValue()).isEmpty();
        });
    }

    @Test
    @DisplayName("无上下文 fail-closed 为 1 = 0")
    void missingContextDenies() {
        WhereCondition c = strategy.getSqlSegment(SqlType.DELETE, "dept_id");
        assertThat(c).isNotNull();
        assertThat(c.getExpr()).isEqualTo("1 = 0");
        assertThat((List<?>) c.getValue()).isEmpty();
    }

    @Test
    @DisplayName("INSERT 不追加数据范围条件")
    void insertReturnsNull() {
        DataScopeContext.run(ResolvedDataScope.none(), () ->
                assertThat(strategy.getSqlSegment(SqlType.INSERT, "dept_id")).isNull());
        assertThat(strategy.getSqlSegment(SqlType.INSERT, "dept_id")).isNull();
    }
}
