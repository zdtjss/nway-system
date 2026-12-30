package com.nway.system.authorization.datapermission;

import com.nway.system.authorization.service.decision.AuthzDecisionService;
import com.nway.system.authorization.service.decision.DataScopeRule;
import com.nway.system.authorization.service.decision.SubjectContext;
import com.nway.system.authorization.service.decision.SubjectContextResolver;
import com.nway.system.common.datapermission.DataScopeContext;
import com.nway.system.common.datapermission.ResolvedDataScope;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.identity.dao.SysDeptDao;
import com.nway.system.identity.entity.SysDept;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 范围解析：未登录/超管/拒绝/无谓词/各档位映射/部门编码与子树/异常/解析期 bypass。
 */
class DataScopeResolverTest {

    private final AuthzDecisionService decisionService = mock(AuthzDecisionService.class);
    private final SubjectContextResolver subjectResolver = mock(SubjectContextResolver.class);
    private final SysDeptDao sysDeptDao = mock(SysDeptDao.class);
    private final DataScopeRule dataScopeRule = new DataScopeRule();
    private final DataScopeResolver resolver =
            new DataScopeResolver(decisionService, dataScopeRule, subjectResolver, sysDeptDao);

    @BeforeEach
    void setUp() {
        LoginUserContext.clean();
        DataScopeContext.clear();
    }

    @AfterEach
    void cleanup() {
        LoginUserContext.clean();
        DataScopeContext.clear();
    }

    private static LoginUser login(String employeeId, boolean superAdmin) {
        LoginUser user = new LoginUser();
        user.setEmployeeId(employeeId);
        user.setTenantCode("t1");
        user.setSuperAdmin(superAdmin);
        LoginUserContext.set(user);
        return user;
    }

    private static SubjectContext subject(String... deptCodes) {
        return new SubjectContext("E1", "t1", null, false, List.of(deptCodes));
    }

    private static AuthzDecisionService.DataPredicate predicate(String kind, String... values) {
        return new AuthzDecisionService.DataPredicate(kind, List.of(values));
    }

    private static AuthzDecisionService.Decision allow(AuthzDecisionService.DataPredicate... predicates) {
        return new AuthzDecisionService.Decision(true, "allow-grant", "d1",
                List.of(predicates), List.of("g1"), 1L);
    }

    private static AuthzDecisionService.Decision deny() {
        return new AuthzDecisionService.Decision(false, "deny-grant", "d2",
                List.of(), List.of("g1"), 1L);
    }

    private static SysDept dept(String id, String code) {
        SysDept dept = new SysDept();
        dept.setId(id);
        dept.setDeptCode(code);
        return dept;
    }

    @Test
    @DisplayName("未登录返回 NONE（fail-closed）")
    void noLoginYieldsNone() {
        ResolvedDataScope scope = resolver.resolve("user", "view");
        assertThat(scope.kind()).isEqualTo(ResolvedDataScope.Kind.NONE);
        verifyNoInteractions(subjectResolver, decisionService, sysDeptDao);
    }

    @Test
    @DisplayName("超管返回 ALL，不查主体与决策")
    void superAdminYieldsAll() {
        login("E0", true);
        ResolvedDataScope scope = resolver.resolve("user", "view");
        assertThat(scope.kind()).isEqualTo(ResolvedDataScope.Kind.ALL);
        verifyNoInteractions(subjectResolver, decisionService, sysDeptDao);
    }

    @Test
    @DisplayName("系统上下文（callAsSystem）的超管身份返回 ALL")
    void systemSuperAdminYieldsAll() {
        ResolvedDataScope scope = TenantUtil.callAsSystem(() -> resolver.resolve("user", "view"));
        assertThat(scope.kind()).isEqualTo(ResolvedDataScope.Kind.ALL);
        verifyNoInteractions(subjectResolver, decisionService, sysDeptDao);
    }

    @Test
    @DisplayName("决策拒绝返回 NONE")
    void decisionDeniedYieldsNone() {
        login("E1", false);
        when(subjectResolver.from(any(LoginUser.class))).thenReturn(subject("D01"));
        when(decisionService.decide(any(), anyString(), anyString(), anyString())).thenReturn(deny());

        assertThat(resolver.resolve("user", "view").kind()).isEqualTo(ResolvedDataScope.Kind.NONE);
    }

    @Test
    @DisplayName("无数据谓词返回 NONE")
    void noPredicatesYieldsNone() {
        login("E1", false);
        when(subjectResolver.from(any(LoginUser.class))).thenReturn(subject("D01"));
        when(decisionService.decide(any(), anyString(), anyString(), anyString())).thenReturn(allow());

        assertThat(resolver.resolve("user", "view").kind()).isEqualTo(ResolvedDataScope.Kind.NONE);
    }

    @Test
    @DisplayName("ALL 谓词映射为 ALL")
    void allPredicateMapsToAll() {
        login("E1", false);
        when(subjectResolver.from(any(LoginUser.class))).thenReturn(subject("D01"));
        when(decisionService.decide(any(), anyString(), anyString(), anyString()))
                .thenReturn(allow(predicate("ALL")));

        assertThat(resolver.resolve("user", "view").kind()).isEqualTo(ResolvedDataScope.Kind.ALL);
    }

    @Test
    @DisplayName("SELF 谓词按当前登录人工号映射")
    void selfPredicateMapsToSelf() {
        login("E1", false);
        when(subjectResolver.from(any(LoginUser.class))).thenReturn(subject("D01"));
        when(decisionService.decide(any(), anyString(), anyString(), anyString()))
                .thenReturn(allow(predicate("SELF", "E1")));

        ResolvedDataScope scope = resolver.resolve("user", "view");
        assertThat(scope.kind()).isEqualTo(ResolvedDataScope.Kind.SELF);
        assertThat(scope.employeeId()).isEqualTo("E1");
    }

    @Test
    @DisplayName("DEPT 谓词：部门编码转换为部门 id")
    void deptPredicateConvertsCodesToIds() {
        login("E1", false);
        when(subjectResolver.from(any(LoginUser.class))).thenReturn(subject("D01"));
        when(decisionService.decide(any(), anyString(), anyString(), anyString()))
                .thenReturn(allow(predicate("DEPT", "D01")));
        when(sysDeptDao.queryByCodes(List.of("D01"))).thenReturn(List.of(dept("d1", "D01")));

        ResolvedDataScope scope = resolver.resolve("user", "view");
        assertThat(scope.kind()).isEqualTo(ResolvedDataScope.Kind.DEPT);
        assertThat(scope.deptIds()).containsExactly("d1");
    }

    @Test
    @DisplayName("DEPT_TREE 谓词：子树展开并去重")
    void deptTreePredicateExpandsSubTreeAndDistincts() {
        login("E1", false);
        when(subjectResolver.from(any(LoginUser.class))).thenReturn(subject("D01"));
        when(decisionService.decide(any(), anyString(), anyString(), anyString()))
                .thenReturn(allow(predicate("DEPT_TREE", "D01")));
        when(sysDeptDao.querySubTree("D01")).thenReturn(List.of(
                dept("d1", "D01"), dept("d2", "D0101"), dept("d2", "D0101")));

        ResolvedDataScope scope = resolver.resolve("user", "view");
        assertThat(scope.kind()).isEqualTo(ResolvedDataScope.Kind.DEPT);
        assertThat(scope.deptIds()).containsExactly("d1", "d2");
    }

    @Test
    @DisplayName("DEPT_LIST 谓词：显式部门编码转换为部门 id")
    void deptListPredicateConvertsCodesToIds() {
        login("E1", false);
        when(subjectResolver.from(any(LoginUser.class))).thenReturn(subject("D01"));
        when(decisionService.decide(any(), anyString(), anyString(), anyString()))
                .thenReturn(allow(predicate("DEPT_LIST", "D01", "D02")));
        when(sysDeptDao.queryByCodes(List.of("D01", "D02"))).thenReturn(List.of(
                dept("d1", "D01"), dept("d2", "D02")));

        ResolvedDataScope scope = resolver.resolve("user", "view");
        assertThat(scope.kind()).isEqualTo(ResolvedDataScope.Kind.DEPT);
        assertThat(scope.deptIds()).containsExactly("d1", "d2");
    }

    @Test
    @DisplayName("多部门并集（主部门 + 兼职部门）全部转换为部门 id")
    void multiDeptUnionConvertsAll() {
        login("E1", false);
        when(subjectResolver.from(any(LoginUser.class))).thenReturn(subject("D01", "D02"));
        when(decisionService.decide(any(), anyString(), anyString(), anyString()))
                .thenReturn(allow(predicate("DEPT", "D01", "D02")));
        when(sysDeptDao.queryByCodes(List.of("D01", "D02"))).thenReturn(List.of(
                dept("d1", "D01"), dept("d2", "D02")));

        ResolvedDataScope scope = resolver.resolve("user", "view");
        assertThat(scope.kind()).isEqualTo(ResolvedDataScope.Kind.DEPT);
        assertThat(scope.deptIds()).containsExactly("d1", "d2");
    }

    @Test
    @DisplayName("NONE 谓词映射为 NONE")
    void nonePredicateMapsToNone() {
        login("E1", false);
        when(subjectResolver.from(any(LoginUser.class))).thenReturn(subject("D01"));
        when(decisionService.decide(any(), anyString(), anyString(), anyString()))
                .thenReturn(allow(predicate("NONE")));

        assertThat(resolver.resolve("user", "view").kind()).isEqualTo(ResolvedDataScope.Kind.NONE);
    }

    @Test
    @DisplayName("部门编码查不到 → NONE")
    void unknownDeptCodesYieldNone() {
        login("E1", false);
        when(subjectResolver.from(any(LoginUser.class))).thenReturn(subject("D01"));
        when(decisionService.decide(any(), anyString(), anyString(), anyString()))
                .thenReturn(allow(predicate("DEPT", "D99")));
        when(sysDeptDao.queryByCodes(List.of("D99"))).thenReturn(List.of());

        assertThat(resolver.resolve("user", "view").kind()).isEqualTo(ResolvedDataScope.Kind.NONE);
    }

    @Test
    @DisplayName("子树为空 → NONE")
    void emptySubTreeYieldsNone() {
        login("E1", false);
        when(subjectResolver.from(any(LoginUser.class))).thenReturn(subject("D01"));
        when(decisionService.decide(any(), anyString(), anyString(), anyString()))
                .thenReturn(allow(predicate("DEPT_TREE", "D01")));
        when(sysDeptDao.querySubTree("D01")).thenReturn(List.of());

        assertThat(resolver.resolve("user", "view").kind()).isEqualTo(ResolvedDataScope.Kind.NONE);
    }

    @Test
    @DisplayName("解析异常 → NONE（fail-closed）")
    void exceptionYieldsNone() {
        login("E1", false);
        when(subjectResolver.from(any(LoginUser.class))).thenReturn(subject("D01"));
        when(decisionService.decide(any(), anyString(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("boom"));

        assertThat(resolver.resolve("user", "view").kind()).isEqualTo(ResolvedDataScope.Kind.NONE);
    }

    @Test
    @DisplayName("解析期间上下文为 IGNORE，结束后恢复外层范围")
    void resolveRunsUnderIgnoreAndRestoresOuter() {
        login("E1", false);
        List<ResolvedDataScope> seenDuringResolve = new ArrayList<>();
        when(subjectResolver.from(any(LoginUser.class))).thenAnswer(inv -> {
            seenDuringResolve.add(DataScopeContext.current());
            return subject("D01");
        });
        when(decisionService.decide(any(), anyString(), anyString(), anyString()))
                .thenReturn(allow(predicate("DEPT", "D01")));
        when(sysDeptDao.queryByCodes(List.of("D01"))).thenAnswer(inv -> {
            seenDuringResolve.add(DataScopeContext.current());
            return List.of(dept("d1", "D01"));
        });

        ResolvedDataScope outer = ResolvedDataScope.self("OUTER");
        DataScopeContext.run(outer, () -> {
            ResolvedDataScope result = resolver.resolve("user", "view");
            assertThat(result.kind()).isEqualTo(ResolvedDataScope.Kind.DEPT);
            assertThat(DataScopeContext.current()).isSameAs(outer);
        });

        assertThat(DataScopeContext.current()).isNull();
        assertThat(seenDuringResolve).isNotEmpty();
        assertThat(seenDuringResolve).allMatch(scope ->
                scope != null && scope.kind() == ResolvedDataScope.Kind.IGNORE);
        verify(subjectResolver).from(any(LoginUser.class));
    }
}
