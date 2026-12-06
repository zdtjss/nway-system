package com.nway.system.authorization.service.grant;

import com.alibaba.fastjson2.JSON;
import com.nway.system.authorization.dao.GrantDao;
import com.nway.system.authorization.dao.ResourceDao;
import com.nway.system.authorization.entity.SysGrant;
import com.nway.system.authorization.entity.SysGrantChange;
import com.nway.system.authorization.entity.SysResource;
import com.nway.system.authorization.service.decision.AuthzPreviewService;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.identity.dao.RoleDao;
import com.nway.system.identity.dao.SysPositionDao;
import com.nway.system.identity.dao.UserDao;
import com.nway.system.identity.entity.Role;
import com.nway.system.portal.dao.MenuDao;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 角色权限弹窗的 ALLOW-only 差量写入口。
 * <p>
 * 不变量：DENY/通配/时间窗/不可转授行由服务端保留；未变化行不校验；DRY-RUN 不落库。
 */
@DisplayName("GrantCommandService：角色 ALLOW 差量替换")
class GrantCommandServiceReplaceRoleAllowTest {

    private final GrantDao grantDao = mock(GrantDao.class);
    private final ResourceDao resourceDao = mock(ResourceDao.class);
    private final RoleDao roleDao = mock(RoleDao.class);
    private final UserDao userDao = mock(UserDao.class);
    private final SysPositionDao positionDao = mock(SysPositionDao.class);
    private final MenuDao menuDao = mock(MenuDao.class);
    private final AuthzVersionService versionService = mock(AuthzVersionService.class);
    private final GrantActionAdvisor actionAdvisor = mock(GrantActionAdvisor.class);
    private final GrantDelegationGuard delegationGuard = mock(GrantDelegationGuard.class);
    private final TargetScopeGuard targetScopeGuard = mock(TargetScopeGuard.class);
    private final RoleAppScopeGuard roleAppScopeGuard = mock(RoleAppScopeGuard.class);
    private final AuthzPreviewService previewService = mock(AuthzPreviewService.class);
    private final AuthzCacheInvalidationService invalidationService = mock(AuthzCacheInvalidationService.class);

    private GrantCommandService service;

    @BeforeEach
    void setUp() {
        service = new GrantCommandService(grantDao, resourceDao, roleDao, userDao, positionDao, menuDao,
                versionService, actionAdvisor, delegationGuard, targetScopeGuard, roleAppScopeGuard,
                previewService, invalidationService);
        Role role = new Role();
        role.setId("r1");
        role.setRoleCode("clerk");
        role.setTenantCode("t1");
        role.setAppCode("wform");
        when(roleDao.queryById("r1")).thenReturn(role);
        when(previewService.affectedUsers("ROLE", "r1")).thenReturn(List.of("e1", "e2"));
    }

    @AfterEach
    void tearDown() {
        com.nway.system.common.security.LoginUserContext.clean();
    }

    private static SysGrant grant(String id, String resourceCode, String effect, String actions,
                                  String dataScope) {
        SysGrant grant = new SysGrant();
        grant.setId(id);
        grant.setSubjectType("ROLE");
        grant.setSubjectId("r1");
        grant.setAppCode("wform");
        grant.setResourceCode(resourceCode);
        grant.setEffect(effect);
        grant.setActions(actions);
        grant.setDataScope(dataScope);
        grant.setStatus(SysGrant.STATUS_ACTIVE);
        grant.setTenantCode("t1");
        grant.setVersion(1L);
        return grant;
    }

    private void stubResource(String resourceCode) {
        SysResource resource = new SysResource();
        resource.setId("res-" + resourceCode);
        resource.setAppCode("wform");
        resource.setResourceCode(resourceCode);
        when(resourceDao.getByAppAndCode("wform", resourceCode)).thenReturn(resource);
        when(resourceDao.listActions(resource.getId())).thenReturn(List.of());
    }

    @Test
    @DisplayName("保存空清单：删除可管理 ALLOW，DENY 原样保留且不进入留痕快照")
    void preservesDenyWhenClearingAllow() {
        SysGrant allow = grant("g1", "order", SysGrant.EFFECT_ALLOW, "[\"view\"]", SysGrant.SCOPE_SELF);
        SysGrant deny = grant("g2", "secret", SysGrant.EFFECT_DENY, "[\"*\"]", SysGrant.SCOPE_ALL);
        when(grantDao.queryByRole("r1")).thenReturn(List.of(allow, deny));
        when(grantDao.getById("g1")).thenReturn(allow);
        when(delegationGuard.canDelegate(allow)).thenReturn(true);
        when(versionService.bump()).thenReturn(9L);

        service.replaceRoleAllowGrants("r1", List.of(), "角色权限配置", null);

        verify(grantDao).deleteById("g1");
        verify(grantDao, never()).deleteById("g2");
        verify(grantDao, never()).updateById(any());

        ArgumentCaptor<SysGrantChange> change = ArgumentCaptor.forClass(SysGrantChange.class);
        verify(grantDao).insertChange(change.capture());
        assertThat(change.getValue().getBeforeJson()).doesNotContain("DENY");
        assertThat(change.getValue().getAfterJson()).doesNotContain("DENY");
        verify(invalidationService).invalidateAfterCommit();
    }

    @Test
    @DisplayName("入参含 DENY：403 拒绝")
    void rejectsDenyInput() {
        when(grantDao.queryByRole("r1")).thenReturn(List.of());

        SysGrant deny = grant(null, "order", SysGrant.EFFECT_DENY, "[\"view\"]", SysGrant.SCOPE_SELF);

        assertThatThrownBy(() -> service.replaceRoleAllowGrants("r1", List.of(deny), "x", null))
                .isInstanceOf(NwaySystemException.class)
                .extracting(e -> ((NwaySystemException) e).getCode())
                .isEqualTo(403);
        verify(grantDao, never()).insertOrRevive(any());
    }

    @Test
    @DisplayName("入参含通配动作：403 拒绝")
    void rejectsWildcardActionInput() {
        when(grantDao.queryByRole("r1")).thenReturn(List.of());

        SysGrant wildcard = grant(null, "order", SysGrant.EFFECT_ALLOW, "[\"*\"]", SysGrant.SCOPE_SELF);

        assertThatThrownBy(() -> service.replaceRoleAllowGrants("r1", List.of(wildcard), "x", null))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("通配授权");
    }

    @Test
    @DisplayName("未变化行：跳过委派校验与写库，保留原 id/version")
    void skipsUnchangedRowValidation() {
        SysGrant current = grant("g1", "order", SysGrant.EFFECT_ALLOW, "[\"view\"]", SysGrant.SCOPE_SELF);
        when(grantDao.queryByRole("r1")).thenReturn(List.of(current));
        when(delegationGuard.canDelegate(current)).thenReturn(true);

        SysGrant desired = grant(null, "order", SysGrant.EFFECT_ALLOW, "[\"view\"]", SysGrant.SCOPE_SELF);
        service.replaceRoleAllowGrants("r1", List.of(desired), "x", null);

        verify(delegationGuard, never()).assertCanDelegate(any());
        verify(roleAppScopeGuard, never()).assertAllowed(any(Role.class), anyString());
        verify(grantDao, never()).insertOrRevive(any());
        verify(grantDao, never()).updateById(any());
        verify(grantDao, never()).deleteById(anyString());
    }

    @Test
    @DisplayName("变更行：执行资源存在性、应用范围与委派校验后更新")
    void validatesChangedRow() {
        SysGrant current = grant("g1", "order", SysGrant.EFFECT_ALLOW, "[\"view\"]", SysGrant.SCOPE_SELF);
        when(grantDao.queryByRole("r1")).thenReturn(List.of(current));
        when(delegationGuard.canDelegate(current)).thenReturn(true);
        stubResource("order");

        SysGrant desired = grant(null, "order", SysGrant.EFFECT_ALLOW, "[\"view\",\"edit\"]", SysGrant.SCOPE_SELF);
        service.replaceRoleAllowGrants("r1", List.of(desired), "x", null);

        verify(delegationGuard).assertCanDelegate(desired);
        verify(roleAppScopeGuard).assertAllowed(any(Role.class), eq("wform"));
        verify(grantDao).updateById(desired);
        assertThat(desired.getId()).isEqualTo("g1");
        assertThat(desired.getVersion()).isEqualTo(2L);
    }

    @Test
    @DisplayName("受保护行（时间窗 / 不可转授）不参与删除")
    void keepsProtectedAndNonDelegableRows() {
        SysGrant timeWindow = grant("g1", "order", SysGrant.EFFECT_ALLOW, "[\"view\"]", SysGrant.SCOPE_SELF);
        timeWindow.setExpireAt(java.time.LocalDateTime.now().plusDays(1));
        SysGrant notDelegable = grant("g2", "salary", SysGrant.EFFECT_ALLOW, "[\"view\"]", SysGrant.SCOPE_SELF);
        when(grantDao.queryByRole("r1")).thenReturn(List.of(timeWindow, notDelegable));
        when(delegationGuard.canDelegate(notDelegable)).thenReturn(false);
        when(versionService.bump()).thenReturn(3L);

        service.replaceRoleAllowGrants("r1", List.of(), "x", null);

        verify(grantDao, never()).deleteById(anyString());
        verify(grantDao, never()).updateById(any());
    }

    @Test
    @DisplayName("通配授权行：即使可转授也由服务端保留，不参与删除")
    void keepsWildcardRows() {
        SysGrant wildcardResource = grant("g1", "*", SysGrant.EFFECT_ALLOW, "[\"view\"]", SysGrant.SCOPE_SELF);
        SysGrant wildcardAction = grant("g2", "order", SysGrant.EFFECT_ALLOW, "[\"*\"]", SysGrant.SCOPE_SELF);
        when(grantDao.queryByRole("r1")).thenReturn(List.of(wildcardResource, wildcardAction));
        when(delegationGuard.canDelegate(wildcardResource)).thenReturn(true);
        when(delegationGuard.canDelegate(wildcardAction)).thenReturn(true);
        when(versionService.bump()).thenReturn(2L);

        service.replaceRoleAllowGrants("r1", List.of(), "x", null);

        verify(grantDao, never()).deleteById(anyString());
        verify(grantDao, never()).updateById(any());
    }

    @Test
    @DisplayName("角色含通配授权时保存普通资源：通配保留且普通资源正常写入")
    void savesNormalResourceWhileKeepingWildcard() {
        SysGrant wildcard = grant("g1", "*", SysGrant.EFFECT_ALLOW, "[\"view\"]", SysGrant.SCOPE_SELF);
        when(grantDao.queryByRole("r1")).thenReturn(List.of(wildcard));
        when(delegationGuard.canDelegate(wildcard)).thenReturn(true);
        stubResource("order");

        SysGrant desired = grant(null, "order", SysGrant.EFFECT_ALLOW, "[\"view\"]", SysGrant.SCOPE_SELF);
        service.replaceRoleAllowGrants("r1", List.of(desired), "x", null);

        verify(grantDao, never()).deleteById("g1");
        verify(grantDao).insertOrRevive(desired);
    }

    @Test
    @DisplayName("revision 不一致：409")
    void rejectsStaleRevision() {
        when(grantDao.queryByRole("r1")).thenReturn(List.of());

        assertThatThrownBy(() -> service.replaceRoleAllowGrants("r1", List.of(), "x", "stale"))
                .isInstanceOf(NwaySystemException.class)
                .extracting(e -> ((NwaySystemException) e).getCode())
                .isEqualTo(409);
    }

    @Test
    @DisplayName("预演：不写库、不递增版本、不留痕，且返回差异")
    void dryRunDoesNotPersist() {
        SysGrant current = grant("g1", "order", SysGrant.EFFECT_ALLOW, "[\"view\"]", SysGrant.SCOPE_SELF);
        when(grantDao.queryByRole("r1")).thenReturn(List.of(current));
        when(delegationGuard.canDelegate(current)).thenReturn(true);
        stubResource("order");

        GrantCommandService.RoleAllowResult result = service.previewRoleAllowGrants("r1",
                List.of(grant(null, "order", SysGrant.EFFECT_ALLOW, "[\"view\",\"edit\"]", SysGrant.SCOPE_SELF)),
                null);

        assertThat(result.affectedUsers()).isEqualTo(2);
        assertThat(result.diffs()).hasSize(1);
        assertThat(result.diffs().get(0).added()).containsExactly("edit");
        assertThat(result.diffs().get(0).changeType()).isEqualTo("UPDATE");
        verify(grantDao, never()).insertOrRevive(any());
        verify(grantDao, never()).updateById(any());
        verify(grantDao, never()).deleteById(anyString());
        verify(grantDao, never()).insertChange(any());
        verify(versionService, never()).bump();
    }

    @Test
    @DisplayName("模板/回滚入口：未出现在入参中的 DENY 同样保留")
    void legacyReplacePreservesDeny() {
        SysGrant allow = grant("g1", "order", SysGrant.EFFECT_ALLOW, "[\"view\"]", SysGrant.SCOPE_SELF);
        SysGrant deny = grant("g2", "secret", SysGrant.EFFECT_DENY, "[\"*\"]", SysGrant.SCOPE_ALL);
        when(grantDao.queryByRole("r1")).thenReturn(List.of(allow, deny));
        when(grantDao.getById("g1")).thenReturn(allow);
        when(versionService.bump()).thenReturn(5L);

        service.replaceRoleGrants("r1", List.of(), "模板应用");

        verify(grantDao).deleteById("g1");
        verify(grantDao, never()).deleteById("g2");
    }

    @Test
    @DisplayName("revision 覆盖 DENY：仅改 DENY 也会使前端令牌失效")
    void revisionCoversDenyRows() {
        SysGrant allow = grant("g1", "order", SysGrant.EFFECT_ALLOW, "[\"view\"]", SysGrant.SCOPE_SELF);
        SysGrant deny = grant("g2", "secret", SysGrant.EFFECT_DENY, "[\"view\"]", SysGrant.SCOPE_ALL);
        when(grantDao.queryByRole("r1")).thenReturn(List.of(allow, deny));

        String withDeny = GrantCommandService.revisionOf(List.of(allow, deny));
        String withoutDeny = GrantCommandService.revisionOf(List.of(allow));

        assertThat(withDeny).isNotEqualTo(withoutDeny);
        assertThat(JSON.toJSONString(List.of(allow, deny))).contains("DENY");
    }
}
