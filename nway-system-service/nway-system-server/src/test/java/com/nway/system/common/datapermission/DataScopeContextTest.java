package com.nway.system.common.datapermission;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 上下文栈语义：嵌套、异常恢复、bypass、clear。
 */
class DataScopeContextTest {

    @AfterEach
    void cleanup() {
        DataScopeContext.clear();
    }

    @Test
    @DisplayName("无绑定返回 null")
    void unboundReturnsNull() {
        assertThat(DataScopeContext.current()).isNull();
    }

    @Test
    @DisplayName("push/pop 支持嵌套覆盖与逐层恢复")
    void pushPopNested() {
        ResolvedDataScope self = ResolvedDataScope.self("E1");
        ResolvedDataScope dept = ResolvedDataScope.dept(java.util.List.of("d1"));

        DataScopeContext.push(self);
        DataScopeContext.push(dept);
        assertThat(DataScopeContext.current()).isSameAs(dept);

        DataScopeContext.pop();
        assertThat(DataScopeContext.current()).isSameAs(self);

        DataScopeContext.pop();
        assertThat(DataScopeContext.current()).isNull();
    }

    @Test
    @DisplayName("run 异常时仍恢复外层上下文")
    void runRestoresOnException() {
        ResolvedDataScope self = ResolvedDataScope.self("E1");

        assertThatThrownBy(() -> DataScopeContext.run(self, () -> {
            assertThat(DataScopeContext.current()).isSameAs(self);
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(DataScopeContext.current()).isNull();
    }

    @Test
    @DisplayName("bypass 只影响内层，不影响外层")
    void bypassDoesNotAffectOuter() {
        ResolvedDataScope self = ResolvedDataScope.self("E1");

        DataScopeContext.run(self, () -> {
            String inner = DataScopeContext.bypass(() -> {
                assertThat(DataScopeContext.current().kind()).isEqualTo(ResolvedDataScope.Kind.IGNORE);
                return "ok";
            });
            assertThat(inner).isEqualTo("ok");
            assertThat(DataScopeContext.current()).isSameAs(self);
        });

        assertThat(DataScopeContext.current()).isNull();
    }

    @Test
    @DisplayName("clear 清理当前值与栈，且多次调用幂等")
    void clearResetsCurrentAndStack() {
        DataScopeContext.push(ResolvedDataScope.self("E1"));
        DataScopeContext.push(ResolvedDataScope.dept(java.util.List.of("d1")));

        DataScopeContext.clear();
        DataScopeContext.clear();

        assertThat(DataScopeContext.current()).isNull();
        // 栈已清理：pop 不会把之前的范围恢复出来
        DataScopeContext.pop();
        assertThat(DataScopeContext.current()).isNull();
    }
}
