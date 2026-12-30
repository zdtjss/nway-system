package com.nway.system.authorization.datapermission;

import com.nway.system.common.datapermission.DataScopeContext;
import com.nway.system.common.datapermission.ResolvedDataScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 门面：withPermissions 正常/异常恢复、嵌套覆盖、runWithPermissions、ignorePermissions、解析失败按 NONE。
 */
class DataPermissionsTest {

    private final DataScopeResolver resolver = mock(DataScopeResolver.class);
    private final DataPermissions dataPermissions = new DataPermissions(resolver);

    @AfterEach
    void cleanup() {
        DataScopeContext.clear();
    }

    @Test
    @DisplayName("withPermissions 正常执行并恢复上下文")
    void withPermissionsNormalAndRestore() {
        ResolvedDataScope self = ResolvedDataScope.self("E1");
        when(resolver.resolve("nway-system", "user", "view")).thenReturn(self);

        String result = dataPermissions.withPermissions("user", "view", () -> {
            assertThat(DataScopeContext.current()).isSameAs(self);
            return "ok";
        });

        assertThat(result).isEqualTo("ok");
        assertThat(DataScopeContext.current()).isNull();
    }

    @Test
    @DisplayName("withPermissions 异常时恢复外层上下文")
    void withPermissionsRestoresOnException() {
        ResolvedDataScope outer = ResolvedDataScope.self("OUTER");
        when(resolver.resolve("nway-system", "user", "view")).thenReturn(ResolvedDataScope.self("E1"));

        DataScopeContext.run(outer, () -> {
            assertThatThrownBy(() -> dataPermissions.<String>withPermissions("user", "view", () -> {
                throw new IllegalStateException("boom");
            })).isInstanceOf(IllegalStateException.class);
            assertThat(DataScopeContext.current()).isSameAs(outer);
        });

        assertThat(DataScopeContext.current()).isNull();
    }

    @Test
    @DisplayName("嵌套 withPermissions：内层覆盖外层，结束后恢复外层")
    void nestedWithPermissionsOverridesAndRestores() {
        ResolvedDataScope self = ResolvedDataScope.self("E1");
        ResolvedDataScope dept = ResolvedDataScope.dept(List.of("d1"));
        when(resolver.resolve("nway-system", "user", "view")).thenReturn(self);
        when(resolver.resolve("nway-system", "dept", "view")).thenReturn(dept);

        dataPermissions.withPermissions("user", "view", () -> {
            assertThat(DataScopeContext.current()).isSameAs(self);
            dataPermissions.withPermissions("dept", "view", () -> {
                assertThat(DataScopeContext.current()).isSameAs(dept);
                return "inner";
            });
            assertThat(DataScopeContext.current()).isSameAs(self);
            return null;
        });

        assertThat(DataScopeContext.current()).isNull();
    }

    @Test
    @DisplayName("runWithPermissions 执行无返回值任务并恢复上下文")
    void runWithPermissionsExecutes() {
        ResolvedDataScope self = ResolvedDataScope.self("E1");
        when(resolver.resolve("nway-system", "user", "edit")).thenReturn(self);
        AtomicReference<ResolvedDataScope> seen = new AtomicReference<>();

        dataPermissions.runWithPermissions("user", "edit", () -> seen.set(DataScopeContext.current()));

        assertThat(seen.get()).isSameAs(self);
        assertThat(DataScopeContext.current()).isNull();
    }

    @Test
    @DisplayName("ignorePermissions / runIgnoringPermissions 仅跳过内层数据权限")
    void ignorePermissionsSkipsInnerOnly() {
        ResolvedDataScope outer = ResolvedDataScope.self("OUTER");

        DataScopeContext.run(outer, () -> {
            String kind = dataPermissions.ignorePermissions(() -> DataScopeContext.current().kind().name());
            assertThat(kind).isEqualTo("IGNORE");
            assertThat(DataScopeContext.current()).isSameAs(outer);

            AtomicReference<ResolvedDataScope.Kind> kindRef = new AtomicReference<>();
            dataPermissions.runIgnoringPermissions(() -> kindRef.set(DataScopeContext.current().kind()));
            assertThat(kindRef.get()).isEqualTo(ResolvedDataScope.Kind.IGNORE);
            assertThat(DataScopeContext.current()).isSameAs(outer);
        });

        assertThat(DataScopeContext.current()).isNull();
    }

    @Test
    @DisplayName("解析失败按 NONE 执行（fail-closed）")
    void resolveFailureRunsWithNone() {
        when(resolver.resolve("nway-system", "user", "view")).thenThrow(new IllegalStateException("boom"));

        String result = dataPermissions.withPermissions("user", "view", () -> {
            assertThat(DataScopeContext.current().kind()).isEqualTo(ResolvedDataScope.Kind.NONE);
            return "done";
        });

        assertThat(result).isEqualTo("done");
        assertThat(DataScopeContext.current()).isNull();
    }
}
