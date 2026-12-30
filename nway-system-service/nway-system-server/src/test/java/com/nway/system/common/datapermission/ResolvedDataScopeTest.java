package com.nway.system.common.datapermission;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 范围模型工厂归一与不变量。
 */
class ResolvedDataScopeTest {

    @Test
    @DisplayName("self 空白工号归一为 NONE")
    void blankEmployeeIdNormalizesToNone() {
        assertThat(ResolvedDataScope.self("").kind()).isEqualTo(ResolvedDataScope.Kind.NONE);
        assertThat(ResolvedDataScope.self(" ").kind()).isEqualTo(ResolvedDataScope.Kind.NONE);
        assertThat(ResolvedDataScope.self(null).kind()).isEqualTo(ResolvedDataScope.Kind.NONE);
    }

    @Test
    @DisplayName("dept 空集合或全空白归一为 NONE")
    void emptyDeptNormalizesToNone() {
        assertThat(ResolvedDataScope.dept(null).kind()).isEqualTo(ResolvedDataScope.Kind.NONE);
        assertThat(ResolvedDataScope.dept(List.of()).kind()).isEqualTo(ResolvedDataScope.Kind.NONE);
        assertThat(ResolvedDataScope.dept(List.of("", " ")).kind()).isEqualTo(ResolvedDataScope.Kind.NONE);
    }

    @Test
    @DisplayName("deptIds 不可变、去重且过滤空白")
    void deptIdsAreImmutableDeduplicatedAndNonBlank() {
        List<String> source = new ArrayList<>(List.of("d1", "d1", "d2", " "));
        ResolvedDataScope scope = ResolvedDataScope.dept(source);
        source.add("d3");

        assertThat(scope.kind()).isEqualTo(ResolvedDataScope.Kind.DEPT);
        assertThat(scope.deptIds()).containsExactly("d1", "d2");
        assertThatThrownBy(() -> scope.deptIds().add("d3"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("ALL/NONE/IGNORE 不变量：employeeId 为空且 deptIds 为空")
    void simpleKindsHaveNoValues() {
        for (ResolvedDataScope scope : List.of(
                ResolvedDataScope.all(), ResolvedDataScope.none(), ResolvedDataScope.ignore())) {
            assertThat(scope.employeeId()).isNull();
            assertThat(scope.deptIds()).isEmpty();
        }
    }

    @Test
    @DisplayName("SELF 携带工号且 deptIds 为空")
    void selfCarriesEmployeeId() {
        ResolvedDataScope scope = ResolvedDataScope.self("E1");
        assertThat(scope.kind()).isEqualTo(ResolvedDataScope.Kind.SELF);
        assertThat(scope.employeeId()).isEqualTo("E1");
        assertThat(scope.deptIds()).isEmpty();
    }
}
