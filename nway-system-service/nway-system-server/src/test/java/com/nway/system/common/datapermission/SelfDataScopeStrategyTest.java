package com.nway.system.common.datapermission;

import com.nway.spring.jdbc.sql.SqlType;
import com.nway.spring.jdbc.sql.permission.WhereCondition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 本人列注解策略：仅 SELF 追加 = ?；INSERT 不追加；空工号/NONE/无上下文 fail-closed。
 */
class SelfDataScopeStrategyTest {

    private final SelfDataScopeStrategy strategy = new SelfDataScopeStrategy();

    @AfterEach
    void cleanup() {
        DataScopeContext.clear();
    }

    @Test
    @DisplayName("IGNORE/ALL/DEPT 不追加条件")
    void ignoreAllDeptReturnNull() {
        for (ResolvedDataScope scope : List.of(
                ResolvedDataScope.ignore(), ResolvedDataScope.all(), ResolvedDataScope.dept(List.of("d1")))) {
            DataScopeContext.run(scope, () ->
                    assertThat(strategy.getSqlSegment(SqlType.SELECT, "owner_employee_id")).isNull());
        }
    }

    @Test
    @DisplayName("SELF 生成等值条件")
    void selfGeneratesEqCondition() {
        DataScopeContext.run(ResolvedDataScope.self("E1"), () -> {
            WhereCondition c = strategy.getSqlSegment(SqlType.SELECT, "owner_employee_id");
            assertThat(c).isNotNull();
            assertThat(c.getExpr()).isEqualTo("owner_employee_id = ?");
            assertThat(c.getValue()).isEqualTo("E1");
        });
    }

    @Test
    @DisplayName("空工号（防御）归一为 1 = 0")
    void blankEmployeeIdDenies() {
        ResolvedDataScope blank = new ResolvedDataScope(ResolvedDataScope.Kind.SELF, " ", List.of());
        DataScopeContext.run(blank, () -> {
            WhereCondition c = strategy.getSqlSegment(SqlType.SELECT, "owner_employee_id");
            assertThat(c.getExpr()).isEqualTo("1 = 0");
            assertThat((List<?>) c.getValue()).isEmpty();
        });
    }

    @Test
    @DisplayName("NONE 生成 1 = 0")
    void noneDenies() {
        DataScopeContext.run(ResolvedDataScope.none(), () -> {
            WhereCondition c = strategy.getSqlSegment(SqlType.UPDATE, "owner_employee_id");
            assertThat(c.getExpr()).isEqualTo("1 = 0");
            assertThat((List<?>) c.getValue()).isEmpty();
        });
    }

    @Test
    @DisplayName("无上下文 fail-closed 为 1 = 0")
    void missingContextDenies() {
        WhereCondition c = strategy.getSqlSegment(SqlType.DELETE, "owner_employee_id");
        assertThat(c).isNotNull();
        assertThat(c.getExpr()).isEqualTo("1 = 0");
        assertThat((List<?>) c.getValue()).isEmpty();
    }

    @Test
    @DisplayName("INSERT 不追加数据范围条件")
    void insertReturnsNull() {
        DataScopeContext.run(ResolvedDataScope.none(), () ->
                assertThat(strategy.getSqlSegment(SqlType.INSERT, "owner_employee_id")).isNull());
        assertThat(strategy.getSqlSegment(SqlType.INSERT, "owner_employee_id")).isNull();
    }
}
