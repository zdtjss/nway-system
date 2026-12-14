package com.nway.system.authorization.service.decision;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 数据谓词解释规则：取最宽一类，三处调用方共用同一结论。
 */
class DataScopeRuleTest {

    private final DataScopeRule rule = new DataScopeRule();

    @Test
    @DisplayName("无谓词或 null：NONE（fail-closed）")
    void noPredicatesMeansNone() {
        assertThat(rule.resolve(null).kind()).isEqualTo(DataScopeRule.Kind.NONE);
        assertThat(rule.resolve(List.of()).kind()).isEqualTo(DataScopeRule.Kind.NONE);
    }

    @Test
    @DisplayName("ALL 优先于其余所有档位")
    void allWinsOverEverything() {
        DataScopeRule.Scope scope = rule.resolve(List.of(
                predicate("SELF", "E1"),
                predicate("DEPT", "D1"),
                predicate("DEPT_TREE", "D1"),
                predicate("ALL")));

        assertThat(scope.kind()).isEqualTo(DataScopeRule.Kind.ALL);
        assertThat(scope.deptCodes()).isEmpty();
    }

    @Test
    @DisplayName("DEPT_TREE 优先于 DEPT 与 SELF，并带出子树根编码")
    void deptTreeWinsOverDeptAndSelf() {
        DataScopeRule.Scope scope = rule.resolve(List.of(
                predicate("SELF", "E1"),
                predicate("DEPT", "D9"),
                predicate("DEPT_TREE", "D1", "D2")));

        assertThat(scope.kind()).isEqualTo(DataScopeRule.Kind.DEPT_TREE);
        assertThat(scope.deptCodes()).containsExactly("D1", "D2");
    }

    @Test
    @DisplayName("DEPT 优先于 DEPT_LIST，与谓词顺序无关")
    void deptWinsOverDeptListRegardlessOfOrder() {
        DataScopeRule.Scope scope = rule.resolve(List.of(
                predicate("DEPT_LIST", "D8"),
                predicate("DEPT", "D7"),
                predicate("SELF", "E1")));

        assertThat(scope.kind()).isEqualTo(DataScopeRule.Kind.DEPT);
        assertThat(scope.deptCodes()).containsExactly("D7");
    }

    @Test
    @DisplayName("只有 DEPT_LIST 时按指定部门处理")
    void deptListAlone() {
        DataScopeRule.Scope scope = rule.resolve(List.of(predicate("DEPT_LIST", "D8", "D9")));

        assertThat(scope.kind()).isEqualTo(DataScopeRule.Kind.DEPT);
        assertThat(scope.deptCodes()).containsExactly("D8", "D9");
    }

    @Test
    @DisplayName("只有 SELF 时按仅本人处理")
    void selfAlone() {
        DataScopeRule.Scope scope = rule.resolve(List.of(predicate("SELF", "E1")));

        assertThat(scope.kind()).isEqualTo(DataScopeRule.Kind.SELF);
        assertThat(scope.deptCodes()).isEmpty();
    }

    @Test
    @DisplayName("NONE 与未知类型不产生可见范围")
    void noneAndUnknownAreIgnored() {
        assertThat(rule.resolve(List.of(predicate("NONE"))).kind()).isEqualTo(DataScopeRule.Kind.NONE);
        assertThat(rule.resolve(List.of(predicate("EXPRESSION"))).kind()).isEqualTo(DataScopeRule.Kind.NONE);
    }

    @Test
    @DisplayName("谓词值为 null：归一为空集合，交由调用方按无部门处理")
    void nullValuesAreNormalized() {
        DataScopeRule.Scope scope = rule.resolve(List.of(new AuthzDecisionService.DataPredicate(
                "DEPT_TREE", null)));

        assertThat(scope.kind()).isEqualTo(DataScopeRule.Kind.DEPT_TREE);
        assertThat(scope.deptCodes()).isEmpty();
    }

    private static AuthzDecisionService.DataPredicate predicate(String kind, String... values) {
        return new AuthzDecisionService.DataPredicate(kind, List.of(values));
    }
}
