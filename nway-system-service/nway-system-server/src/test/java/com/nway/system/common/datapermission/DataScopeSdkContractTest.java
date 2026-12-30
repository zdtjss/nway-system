package com.nway.system.common.datapermission;

import com.nway.spring.jdbc.sql.permission.WhereCondition;
import com.nway.system.authz.sdk.filter.PredicateSqlBuilder;
import com.nway.system.authz.sdk.model.AuthzBundle;
import com.nway.system.authorization.service.decision.AuthzDecisionService;
import com.nway.system.authorization.service.decision.DataScopeRule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 服务端（DataScopeRule + DataScopeTranslator）与 SDK（PredicateSqlBuilder）的谓词翻译契约测试。
 * <p>
 * 服务端列模型为部门 id / 工号，SDK 为部门编码 / 创建人；部门树服务端展开为 IN、SDK 用编码前缀 LIKE。
 * 因此单谓词按 kind 级语义断言（操作符形态与参数），多谓词组合按已知差异固定断言，避免无意扩大差异。
 */
class DataScopeSdkContractTest {

    private static final DataScopeRule RULE = new DataScopeRule();

    private static final PredicateSqlBuilder.FieldMapping SDK_MAPPING =
            new PredicateSqlBuilder.FieldMapping("owner_employee_id", "dept_code");

    private record Shape(String sql, List<Object> params) {
    }

    // ==================== 服务端链路 ====================

    private static AuthzDecisionService.DataPredicate serverPredicate(String kind, String... values) {
        return new AuthzDecisionService.DataPredicate(kind, List.of(values));
    }

    /**
     * 服务端范围（模拟 DataScopeResolver 归一后的结果；DEPT_TREE 在解析层已展开为部门 id，
     * 契约测试无 DB，直接以编码代 id 断言翻译形态）。
     */
    private static ResolvedDataScope serverScope(List<AuthzDecisionService.DataPredicate> predicates,
                                                 String employeeId) {
        DataScopeRule.Scope scope = RULE.resolve(predicates);
        return switch (scope.kind()) {
            case ALL -> ResolvedDataScope.all();
            case SELF -> ResolvedDataScope.self(employeeId);
            case DEPT, DEPT_TREE -> ResolvedDataScope.dept(scope.deptCodes());
            case NONE -> ResolvedDataScope.none();
        };
    }

    private static Shape serverShape(List<AuthzDecisionService.DataPredicate> predicates, String employeeId) {
        WhereCondition condition = DataScopeTranslator.forMapping(
                serverScope(predicates, employeeId), "dept_id", "owner_employee_id");
        if (condition == null) {
            return null;
        }
        List<Object> params = new ArrayList<>();
        if (condition.getValue() instanceof List<?> list) {
            params.addAll(list);
        } else if (condition.getValue() != null) {
            params.add(condition.getValue());
        }
        return new Shape(condition.getExpr(), params);
    }

    // ==================== SDK 链路 ====================

    private static AuthzBundle.DataPredicate sdkPredicate(String kind, String... values) {
        return new AuthzBundle.DataPredicate(kind, List.of(values));
    }

    private static Shape sdkShape(AuthzBundle.DataPredicate predicate) {
        PredicateSqlBuilder.SqlFragment fragment = PredicateSqlBuilder.build(predicate, SDK_MAPPING);
        return fragment == null ? null : new Shape(fragment.sql(), fragment.params());
    }

    private static Shape sdkShapeAny(List<AuthzBundle.DataPredicate> predicates) {
        PredicateSqlBuilder.SqlFragment fragment = PredicateSqlBuilder.buildAny(predicates, SDK_MAPPING);
        return fragment == null ? null : new Shape(fragment.sql(), fragment.params());
    }

    private static long placeholders(String sql) {
        return sql.chars().filter(ch -> ch == '?').count();
    }

    // ==================== 单谓词 kind 级语义 ====================

    @Test
    @DisplayName("ALL：两侧均不追加条件")
    void allMatches() {
        assertThat(serverShape(List.of(serverPredicate("ALL")), "E1")).isNull();
        assertThat(sdkShape(sdkPredicate("ALL"))).isNull();
    }

    @Test
    @DisplayName("SELF：两侧均生成等值条件与同一工号参数")
    void selfMatches() {
        Shape server = serverShape(List.of(serverPredicate("SELF", "E1")), "E1");
        Shape sdk = sdkShape(sdkPredicate("SELF", "E1"));

        assertThat(server).isEqualTo(sdk);
        assertThat(server.sql()).isEqualTo("owner_employee_id = ?");
        assertThat(server.params()).containsExactly("E1");
    }

    @Test
    @DisplayName("DEPT / DEPT_LIST：两侧均生成 IN，占位符数量与参数一致")
    void deptAndDeptListMatchKindSemantics() {
        for (String kind : List.of("DEPT", "DEPT_LIST")) {
            Shape server = serverShape(List.of(serverPredicate(kind, "D01", "D02")), "E1");
            Shape sdk = sdkShape(sdkPredicate(kind, "D01", "D02"));

            assertThat(server.sql()).contains(" IN (");
            assertThat(sdk.sql()).contains(" IN (");
            assertThat(placeholders(server.sql())).isEqualTo(2);
            assertThat(placeholders(sdk.sql())).isEqualTo(2);
            assertThat(server.params()).containsExactly("D01", "D02");
            assertThat(sdk.params()).containsExactly("D01", "D02");
        }
    }

    @Test
    @DisplayName("DEPT_TREE：已知差异——服务端 IN（解析期展开 id），SDK 编码前缀 LIKE")
    void deptTreeKnownDifference() {
        Shape server = serverShape(List.of(serverPredicate("DEPT_TREE", "D01", "D02")), "E1");
        Shape sdk = sdkShape(sdkPredicate("DEPT_TREE", "D01", "D02"));

        assertThat(server.sql()).isEqualTo("dept_id IN (?, ?)");
        assertThat(server.params()).containsExactly("D01", "D02");

        assertThat(sdk.sql()).isEqualTo("dept_code LIKE ? OR dept_code LIKE ?");
        assertThat(sdk.params()).containsExactly("D01%", "D02%");
    }

    @Test
    @DisplayName("NONE / 未知 kind：两侧均 fail-closed 为 1 = 0")
    void noneAndUnknownDeny() {
        assertThat(serverShape(List.of(serverPredicate("NONE")), "E1")).isEqualTo(new Shape("1 = 0", List.of()));
        assertThat(sdkShape(sdkPredicate("NONE"))).isEqualTo(new Shape("1 = 0", List.of()));

        assertThat(serverShape(List.of(serverPredicate("EXPRESSION")), "E1"))
                .isEqualTo(new Shape("1 = 0", List.of()));
        assertThat(sdkShape(sdkPredicate("EXPRESSION"))).isEqualTo(new Shape("1 = 0", List.of()));
    }

    @Test
    @DisplayName("null 谓词：两侧均 fail-closed 为 1 = 0")
    void nullPredicateDenies() {
        Shape server = serverShape(Collections.singletonList(null), "E1");
        Shape sdk = sdkShape(null);

        assertThat(server).isEqualTo(new Shape("1 = 0", List.of()));
        assertThat(sdk).isEqualTo(new Shape("1 = 0", List.of()));
    }

    @Test
    @DisplayName("空值：DEPT / DEPT_LIST / DEPT_TREE / SELF 两侧均拒绝")
    void emptyValuesDeny() {
        for (String kind : List.of("DEPT", "DEPT_LIST", "DEPT_TREE")) {
            Shape server = serverShape(List.of(serverPredicate(kind)), "E1");
            Shape sdk = sdkShape(sdkPredicate(kind));

            assertThat(server).isEqualTo(new Shape("1 = 0", List.of()));
            assertThat(sdk).isEqualTo(new Shape("1 = 0", List.of()));
        }

        // 服务端 SELF 的工号取自当前登录人；工号为空时归一为 NONE
        Shape serverSelf = serverShape(List.of(serverPredicate("SELF")), "");
        Shape sdkSelf = sdkShape(sdkPredicate("SELF"));
        assertThat(serverSelf).isEqualTo(new Shape("1 = 0", List.of()));
        assertThat(sdkSelf).isEqualTo(new Shape("1 = 0", List.of()));
    }

    // ==================== 多谓词组合：固定已知差异 ====================

    @Test
    @DisplayName("SELF + DEPT_LIST：服务端取最宽仅 DEPT；SDK buildAny 为 OR 并集")
    void selfPlusDeptListKnownDifference() {
        Shape server = serverShape(List.of(
                serverPredicate("SELF", "E1"), serverPredicate("DEPT_LIST", "D08")), "E1");
        Shape sdk = sdkShapeAny(List.of(sdkPredicate("SELF", "E1"), sdkPredicate("DEPT_LIST", "D08")));

        assertThat(server).isEqualTo(new Shape("dept_id IN (?)", List.of("D08")));
        assertThat(sdk.sql()).isEqualTo("(owner_employee_id = ? OR dept_code IN (?))");
        assertThat(sdk.params()).containsExactly("E1", "D08");
    }

    @Test
    @DisplayName("包含 ALL：两侧均不限制")
    void allWinsInCombination() {
        assertThat(serverShape(List.of(serverPredicate("ALL"), serverPredicate("NONE")), "E1")).isNull();
        assertThat(sdkShapeAny(List.of(sdkPredicate("ALL"), sdkPredicate("NONE")))).isNull();

        assertThat(serverShape(List.of(serverPredicate("SELF", "E1"), serverPredicate("ALL")), "E1")).isNull();
        assertThat(sdkShapeAny(List.of(sdkPredicate("SELF", "E1"), sdkPredicate("ALL")))).isNull();
    }

    @Test
    @DisplayName("全拒绝组合：两侧均不可命中（SDK 为 OR 包裹形态）")
    void allDenyCombination() {
        Shape server = serverShape(List.of(
                serverPredicate("NONE"), serverPredicate("EXPRESSION")), "E1");
        Shape sdk = sdkShapeAny(List.of(sdkPredicate("NONE"), sdkPredicate("EXPRESSION")));

        assertThat(server).isEqualTo(new Shape("1 = 0", List.of()));
        assertThat(sdk.sql()).contains("1 = 0");
        assertThat(sdk.params()).isEmpty();
    }
}
