package com.nway.system.openplatform.service;

import com.nway.system.authorization.dao.GrantDao;
import com.nway.system.authorization.dao.ResourceDao;
import com.nway.system.authorization.entity.SysGrant;
import com.nway.system.authorization.entity.SysResource;
import com.nway.system.authorization.entity.SysResourceAction;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.JwtUtil;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.openplatform.entity.SysOpenApp;
import com.nway.system.identity.dao.UserDao;
import com.nway.system.identity.dao.UserLoginKeyDao;
import com.nway.system.identity.entity.User;
import com.nway.system.jwt.JwtTokenService;
import com.nway.system.jwt.TestJwtTokens;
import com.nway.system.tenant.support.TenantStatusCache;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 开放平台 Token 签发测试（作用域租户 + APP 策略派生 scope）。
 */
@DisplayName("OpenTokenService：targetTenantCode 作用域签发")
class OpenTokenServiceTest {

    private final OpenAppService openAppService = mock(OpenAppService.class);
    private final OpenSsoService openSsoService = mock(OpenSsoService.class);
    private final OpenTenantScopeResolver scopeResolver = mock(OpenTenantScopeResolver.class);
    private final GrantDao grantDao = mock(GrantDao.class);
    private final ResourceDao resourceDao = mock(ResourceDao.class);
    private final UserDao userDao = mock(UserDao.class);
    private final UserLoginKeyDao userLoginKeyDao = mock(UserLoginKeyDao.class);
    private final TenantStatusCache tenantStatusCache = mock(TenantStatusCache.class);

    private JwtTokenService jwtTokenService;
    private OpenTokenService service;

    @BeforeEach
    void setUp() {
        jwtTokenService = TestJwtTokens.service();
        service = new OpenTokenService();
        ReflectionTestUtils.setField(service, "openAppService", openAppService);
        ReflectionTestUtils.setField(service, "openSsoService", openSsoService);
        ReflectionTestUtils.setField(service, "jwtTokenService", jwtTokenService);
        ReflectionTestUtils.setField(service, "openTenantScopeResolver", scopeResolver);
        ReflectionTestUtils.setField(service, "grantDao", grantDao);
        ReflectionTestUtils.setField(service, "resourceDao", resourceDao);
        ReflectionTestUtils.setField(service, "userDao", userDao);
        ReflectionTestUtils.setField(service, "userLoginKeyDao", userLoginKeyDao);
        ReflectionTestUtils.setField(service, "tenantStatusCache", tenantStatusCache);
        User delegate = new User();
        delegate.setEmployeeId("e001");
        delegate.setTenantCode("a");
        delegate.setStatus("using");
        delegate.setTokenVersion(0);
        when(userDao.getByEmployeeId("e001")).thenReturn(delegate);
        when(tenantStatusCache.isUsable(any())).thenReturn(true);
    }

    private static SysOpenApp app(String appCode, String tenantCode) {
        SysOpenApp app = new SysOpenApp();
        app.setAppCode(appCode);
        app.setAppSecret("secret");
        app.setStatus("using");
        app.setTenantCode(tenantCode);
        app.setGrantedScopes("[\"menu:write\"]");
        app.setDataScopeType("ALL");
        return app;
    }

    private String userToken(String employeeId) {
        return jwtTokenService.generateUserToken(employeeId, "a", null, null, false, List.of(),
                60_000L, 0, 0, JwtUtil.generateSessionId(), false);
    }

    private String issuedTenant(SysOpenApp app, String targetTenantCode) {
        when(openAppService.getByCode(app.getAppCode())).thenReturn(app);
        when(openAppService.verifySecret(any(), any())).thenReturn(true);
        Map<String, Object> result = service.issueToken(app.getAppCode(), "secret", "user_delegate",
                userToken("e001"), null, targetTenantCode, null);
        Claims claims = jwtTokenService.parseOpenToken((String) result.get("access_token"));
        assertThat(claims).isNotNull();
        return JwtUtil.getTenantCode(claims);
    }

    @Test
    @DisplayName("不传 targetTenantCode：作用域=凭据应用租户（改造前语义不变）")
    void defaultsToAppTenant() {
        when(scopeResolver.canManage("e001", "a")).thenReturn(true);
        assertThat(issuedTenant(app("wform", "a"), null)).isEqualTo("a");
    }

    @Test
    @DisplayName("显式传可管理的 targetTenantCode：作用域=目标租户（凭据应用仍为原租户）")
    void honorsManageableTargetTenant() {
        when(scopeResolver.canManage("e001", "a")).thenReturn(true);
        when(scopeResolver.canManage("e001", "b")).thenReturn(true);
        assertThat(issuedTenant(app("wform", "a"), "b")).isEqualTo("b");
    }

    @Test
    @DisplayName("public 凭据应用 + 显式可管理作用域：允许跨租户代理（平台级集成应用）")
    void publicCredentialAppAllowsCrossTenantScope() {
        when(scopeResolver.canManage("e001", "b")).thenReturn(true);
        assertThat(issuedTenant(app("wform", TenantUtil.PUBLIC_TENANT_CODE), "b")).isEqualTo("b");
    }

    @Test
    @DisplayName("public 凭据应用 + 不可管理的作用域：仍拒绝（4.2 恒不放宽）")
    void publicCredentialAppRejectsUnmanageableTarget() {
        when(openAppService.getByCode("wform")).thenReturn(app("wform", TenantUtil.PUBLIC_TENANT_CODE));
        when(openAppService.verifySecret(any(), any())).thenReturn(true);
        when(scopeResolver.canManage("e001", "c")).thenReturn(false);

        assertThatThrownBy(() -> service.issueToken("wform", "secret", "user_delegate",
                userToken("e001"), null, "c", null))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("无权以该租户为数据作用域签发 Token");
    }

    @Test
    @DisplayName("非 public 凭据应用跨租户：仍拒绝（放宽仅限 public 集成应用）")
    void nonPublicCredentialAppRejectsCrossTenantScope() {
        when(openAppService.getByCode("wform")).thenReturn(app("wform", "a"));
        when(openAppService.verifySecret(any(), any())).thenReturn(true);
        when(scopeResolver.canManage("e001", "a")).thenReturn(false);
        when(scopeResolver.canManage("e001", "b")).thenReturn(true);

        assertThatThrownBy(() -> service.issueToken("wform", "secret", "user_delegate",
                userToken("e001"), null, "b", null))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("禁止代理授权");
    }

    @Test
    @DisplayName("public 凭据应用不传作用域：仍按原规则校验（不可管理 public 则拒绝）")
    void publicCredentialAppWithoutTargetKeepsOriginalCheck() {
        when(openAppService.getByCode("wform")).thenReturn(app("wform", TenantUtil.PUBLIC_TENANT_CODE));
        when(openAppService.verifySecret(any(), any())).thenReturn(true);
        when(scopeResolver.canManage("e001", TenantUtil.PUBLIC_TENANT_CODE)).thenReturn(false);

        assertThatThrownBy(() -> service.issueToken("wform", "secret", "user_delegate",
                userToken("e001"), null, null, null))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("禁止代理授权");
    }

    @Test
    @DisplayName("目标租户不可管理：拒绝签发")
    void rejectsUnmanageableTargetTenant() {
        when(openAppService.getByCode("wform")).thenReturn(app("wform", "a"));
        when(openAppService.verifySecret(any(), any())).thenReturn(true);
        when(scopeResolver.canManage("e001", "a")).thenReturn(true);
        when(scopeResolver.canManage("e001", "c")).thenReturn(false);

        assertThatThrownBy(() -> service.issueToken("wform", "secret", "user_delegate",
                userToken("e001"), null, "c", null))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("无权以该租户为数据作用域签发 Token");
    }

    @Test
    @DisplayName("凭据应用租户不在代理用户可管理范围：拒绝签发")
    void rejectsUnmanageableCredentialApp() {
        when(openAppService.getByCode("wform")).thenReturn(app("wform", "a"));
        when(openAppService.verifySecret(any(), any())).thenReturn(true);
        when(scopeResolver.canManage("e001", "a")).thenReturn(false);

        assertThatThrownBy(() -> service.issueToken("wform", "secret", "user_delegate",
                userToken("e001"), null, null, null))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("禁止代理授权");
    }

    @Test
    @DisplayName("client_credentials 不接受与凭据应用租户不同的作用域租户")
    void rejectsScopeForClientCredentials() {
        when(openAppService.getByCode("wform")).thenReturn(app("wform", "a"));
        when(openAppService.verifySecret(any(), any())).thenReturn(true);

        assertThatThrownBy(() -> service.issueToken("wform", "secret", "client_credentials",
                null, null, "b", null))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("仅 user_delegate 模式支持指定数据作用域租户");
    }

    @Test
    @DisplayName("client_credentials：作用域恒为应用所属租户")
    void clientCredentialsKeepsAppTenant() {
        when(openAppService.getByCode("wform")).thenReturn(app("wform", "a"));
        when(openAppService.verifySecret(any(), any())).thenReturn(true);

        Map<String, Object> result = service.issueToken("wform", "secret", "client_credentials",
                null, null, null, null);
        Claims claims = jwtTokenService.parseOpenToken((String) result.get("access_token"));
        assertThat(JwtUtil.getTenantCode(claims)).isEqualTo("a");
        assertThat(JwtUtil.getDelegateEmployeeId(claims)).isNull();
    }

    @Test
    @DisplayName("应用未归属租户：拒绝签发")
    void rejectsAppWithoutTenant() {
        when(openAppService.getByCode("wform")).thenReturn(app("wform", null));
        when(openAppService.verifySecret(any(), any())).thenReturn(true);

        assertThatThrownBy(() -> service.issueToken("wform", "secret", "client_credentials",
                null, null, null, null))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("应用未归属租户");
    }

    @Test
    @DisplayName("缺省 target 且凭据应用租户 == 代理用户所属租户：行为与改造前一致")
    void defaultPathStaysCompatible() {
        when(scopeResolver.canManage(eq("e001"), eq("a"))).thenReturn(true);
        assertThat(issuedTenant(app("wform", "a"), "")).isEqualTo("a");
    }

    // ====== APP 主体授权 → grantedScopes（统一授权模型） ======

    private List<String> issuedScopes(SysOpenApp app) {
        when(openAppService.getByCode(app.getAppCode())).thenReturn(app);
        when(openAppService.verifySecret(any(), any())).thenReturn(true);
        Map<String, Object> result = service.issueToken(app.getAppCode(), "secret", "client_credentials",
                null, null, null, null);
        Claims claims = jwtTokenService.parseOpenToken((String) result.get("access_token"));
        assertThat(claims).isNotNull();
        return JwtUtil.getGrantedScopes(claims);
    }

    private static SysGrant appGrant(String resourceCode, String actionsJson) {
        SysGrant grant = new SysGrant();
        grant.setSubjectType("APP");
        grant.setAppCode("nway-system");
        grant.setResourceCode(resourceCode);
        grant.setActions(actionsJson);
        grant.setEffect(SysGrant.EFFECT_ALLOW);
        grant.setStatus(SysGrant.STATUS_ACTIVE);
        grant.setDataScope("SELF");
        return grant;
    }

    @Test
    @DisplayName("无 APP 授权：grantedScopes 与存量配置逐项一致（零行为变更）")
    void withoutAppGrantsKeepsLegacyScopes() {
        when(grantDao.queryBySubject("APP", "wform")).thenReturn(List.of());

        assertThat(issuedScopes(app("wform", "a"))).containsExactly("menu:write");
    }

    @Test
    @DisplayName("有 APP 授权：与存量 scope 取并集（增量为授权，不剥夺存量）")
    void appGrantsAreMergedWithLegacyScopes() {
        when(grantDao.queryBySubject("APP", "wform")).thenReturn(List.of(
                appGrant("user", "[\"read\"]"),
                appGrant("org", "[\"read\",\"write\"]")));

        assertThat(issuedScopes(app("wform", "a")))
                .containsExactlyInAnyOrder("menu:write", "user:read", "org:read", "org:write");
    }

    @Test
    @DisplayName("actions 为 null：不派生任何 scope（动作必填，fail-closed）")
    void nullActionsProduceNoScope() {
        when(grantDao.queryBySubject("APP", "wform")).thenReturn(List.of(appGrant("dict", null)));

        assertThat(issuedScopes(app("wform", "a"))).containsExactly("menu:write");
    }

    @Test
    @DisplayName("actions 为空数组：不派生任何 scope（显式不授予）")
    void emptyActionsProduceNoScope() {
        when(grantDao.queryBySubject("APP", "wform")).thenReturn(List.of(appGrant("dict", "[]")));

        assertThat(issuedScopes(app("wform", "a"))).containsExactly("menu:write");
    }

    @Test
    @DisplayName("资源为 * ：派生通配 scope（拦截器据此外放行任意 scope）")
    void wildcardResourceProducesWildcardScope() {
        when(grantDao.queryBySubject("APP", "wform")).thenReturn(List.of(appGrant("*", "[\"*\"]")));

        assertThat(issuedScopes(app("wform", "a"))).contains("menu:write", "*");
    }

    @Test
    @DisplayName("动作 * ：展开为资源目录中该资源的全部动作")
    void wildcardActionsExpandFromCatalog() {
        SysResource resource = new SysResource();
        resource.setId("res_user");
        resource.setAppCode("nway-system");
        resource.setResourceCode("user");
        SysResourceAction read = new SysResourceAction();
        read.setAction("read");
        SysResourceAction write = new SysResourceAction();
        write.setAction("write");
        when(grantDao.queryBySubject("APP", "wform")).thenReturn(List.of(appGrant("user", "[\"*\"]")));
        when(resourceDao.getByAppAndCode("nway-system", "user")).thenReturn(resource);
        when(resourceDao.listActions("res_user")).thenReturn(List.of(read, write));

        assertThat(issuedScopes(app("wform", "a")))
                .containsExactlyInAnyOrder("menu:write", "user:read", "user:write");
    }

    @Test
    @DisplayName("同资源多条授权/重复动作：scope 去重")
    void duplicateScopesAreDeduplicated() {
        when(grantDao.queryBySubject("APP", "wform")).thenReturn(List.of(
                appGrant("user", "[\"read\"]"),
                appGrant("user", "[\"read\"]")));

        assertThat(issuedScopes(app("wform", "a"))).containsExactly("menu:write", "user:read");
    }
}