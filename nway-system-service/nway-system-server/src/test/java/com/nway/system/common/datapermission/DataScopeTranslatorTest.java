package com.nway.system.common.datapermission;

import com.nway.spring.jdbc.sql.permission.WhereCondition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 条件翻译：缺列/空值/未知 Kind 一律 deny；值类型与占位符严格对应。
 */
class DataScopeTranslatorTest {

    @Test
    @DisplayName("deny 使用 1 = 0 配空集合，避免参数个数不匹配")
    void denyUsesEmptyCollection() {
        WhereCondition c = DataScopeTranslator.deny();
        assertThat(c.getExpr()).isEqualTo("1 = 0");
        assertThat(c.getValue()).isInstanceOf(List.class);
        assertThat((List<?>) c.getValue()).isEmpty();
    }

    @Test
    @DisplayName("eq 为标量参数，in 占位符数量与集合一致")
    void eqAndInShapes() {
        WhereCondition eq = DataScopeTranslator.eq("owner_employee_id", "E1");
        assertThat(eq.getExpr()).isEqualTo("owner_employee_id = ?");
        assertThat(eq.getValue()).isEqualTo("E1");

        WhereCondition in = DataScopeTranslator.in("dept_id", List.of("d1", "d2"));
        assertThat(in.getExpr()).isEqualTo("dept_id IN (?, ?)");
        assertThat(in.getValue()).isEqualTo(List.of("d1", "d2"));

        WhereCondition emptyIn = DataScopeTranslator.in("dept_id", List.of());
        assertThat(emptyIn.getExpr()).isEqualTo("1 = 0");
        assertThat((List<?>) emptyIn.getValue()).isEmpty();
    }

    @Test
    @DisplayName("ALL/IGNORE 不追加条件")
    void allAndIgnoreReturnNull() {
        assertThat(DataScopeTranslator.forMapping(ResolvedDataScope.all(), "dept_id", "owner_id")).isNull();
        assertThat(DataScopeTranslator.forMapping(ResolvedDataScope.ignore(), "dept_id", "owner_id")).isNull();
    }

    @Test
    @DisplayName("scope 为 null 或未知 Kind 时 deny")
    void nullScopeOrUnknownKindDenies() {
        WhereCondition nullScope = DataScopeTranslator.forMapping(null, "dept_id", "owner_id");
        assertThat(nullScope.getExpr()).isEqualTo("1 = 0");

        ResolvedDataScope unknown = new ResolvedDataScope(null, null, List.of());
        WhereCondition unknownKind = DataScopeTranslator.forMapping(unknown, "dept_id", "owner_id");
        assertThat(unknownKind.getExpr()).isEqualTo("1 = 0");
    }

    @Test
    @DisplayName("SELF 缺少 owner 列或工号为空时 deny")
    void selfWithoutOwnerColumnOrEmployeeIdDenies() {
        ResolvedDataScope self = ResolvedDataScope.self("E1");
        assertThat(DataScopeTranslator.forMapping(self, "dept_id", null).getExpr()).isEqualTo("1 = 0");
        assertThat(DataScopeTranslator.forMapping(self, "dept_id", " ").getExpr()).isEqualTo("1 = 0");

        ResolvedDataScope blankSelf = new ResolvedDataScope(ResolvedDataScope.Kind.SELF, " ", List.of());
        assertThat(DataScopeTranslator.forMapping(blankSelf, "dept_id", "owner_id").getExpr()).isEqualTo("1 = 0");
    }

    @Test
    @DisplayName("DEPT 缺少 dept 列或部门集合为空时 deny")
    void deptWithoutColumnOrDeptIdsDenies() {
        ResolvedDataScope dept = ResolvedDataScope.dept(List.of("d1"));
        assertThat(DataScopeTranslator.forMapping(dept, null, "owner_id").getExpr()).isEqualTo("1 = 0");
        assertThat(DataScopeTranslator.forMapping(dept, " ", "owner_id").getExpr()).isEqualTo("1 = 0");

        ResolvedDataScope emptyDept = new ResolvedDataScope(ResolvedDataScope.Kind.DEPT, null, List.of());
        assertThat(DataScopeTranslator.forMapping(emptyDept, "dept_id", "owner_id").getExpr()).isEqualTo("1 = 0");
    }

    @Test
    @DisplayName("NONE 始终 deny")
    void noneDenies() {
        WhereCondition c = DataScopeTranslator.forMapping(ResolvedDataScope.none(), "dept_id", "owner_id");
        assertThat(c.getExpr()).isEqualTo("1 = 0");
        assertThat((List<?>) c.getValue()).isEmpty();
    }

    @Test
    @DisplayName("显式映射命中对应列：SELF 用 owner，DEPT 用 dept")
    void mappingUsesExpectedColumn() {
        WhereCondition self = DataScopeTranslator.forMapping(
                ResolvedDataScope.self("E1"), "dept_id", "owner_employee_id");
        assertThat(self.getExpr()).isEqualTo("owner_employee_id = ?");
        assertThat(self.getValue()).isEqualTo("E1");

        WhereCondition dept = DataScopeTranslator.forMapping(
                ResolvedDataScope.dept(List.of("d1", "d2")), "dept_id", "owner_employee_id");
        assertThat(dept.getExpr()).isEqualTo("dept_id IN (?, ?)");
        assertThat(dept.getValue()).isEqualTo(List.of("d1", "d2"));
    }
}
