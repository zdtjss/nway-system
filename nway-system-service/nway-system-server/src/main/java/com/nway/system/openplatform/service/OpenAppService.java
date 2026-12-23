package com.nway.system.openplatform.service;

import com.alibaba.fastjson2.JSON;
import com.nway.system.configcenter.NwayConfigService;
import com.nway.system.tenant.service.TenantNameResolver;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.util.ConverterUtil;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.openplatform.dao.SysOpenAppDao;
import com.nway.system.openplatform.entity.SysOpenApp;
import com.nway.system.openplatform.web.model.OpenAppVo;
import com.nway.system.authorization.dao.ResourceDao;
import com.nway.system.authorization.entity.SysResource;
import com.nway.system.authorization.entity.SysResourceAction;
import com.nway.system.authorization.service.grant.AuthorizationGuard;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 开放平台应用服务。
 * <p>
 * 负责应用 CRUD、密钥生成/重置（BCrypt）、scope 授权、数据范围配置。
 *
 * @author nway
 */
@Service
public class OpenAppService {

    private static final BCryptPasswordEncoder BCRYPT = new BCryptPasswordEncoder();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int SECRET_LENGTH = 32; // 32 bytes = 64 hex chars

    /** 开放平台内置模块 scope（资源目录之外的固定 scope，如发送消息、数据权限校验）。 */
    private static final java.util.Set<String> BASE_SCOPES = java.util.Set.of(
            "user:read", "user:write", "org:read", "org:write", "dept:read", "dept:write",
            "position:read", "position:write", "role:read", "role:write",
            "tenant:read", "tenant:write", "dict:read", "dict:write",
            "menu:read", "menu:write", "msg:read", "msg:write", "msg:send",
            "msg:sms:send", "msg:email:send", "msg:wxwork:send", "msg:dingtalk:send",
            "dp:check", "file:read", "file:write", "app:read", "app:write",
            "webhook:read", "webhook:write",
            "permission:read", "permission:self");

    @Autowired
    private SysOpenAppDao sysOpenAppDao;

    @Autowired
    private TenantNameResolver tenantNameResolver;

    @Autowired
    private ResourceDao resourceDao;

    @Autowired
    private AuthorizationGuard authorizationGuard;

    @Autowired
    private NwayConfigService configService;

    /**
     * 创建应用，自动生成 appSecret（明文仅返回一次，DB 存 BCrypt 哈希）。
     *
     * @param app 应用信息（appCode, appName, grantedScopes, dataScopeType, ...）
     * @return 明文密钥（仅此一次可见）
     */
    @Transactional(rollbackFor = Exception.class)
    public String createApp(SysOpenApp app) {
        authorizationGuard.assertAllowed("nway-system", "open_app", "create");
        if (!StringUtils.hasText(app.getAppCode()) || !StringUtils.hasText(app.getAppName())) {
            throw new NwaySystemException("应用编码和名称不能为空");
        }
        // 检查 appCode 唯一（编码全局唯一，需跨租户查询）
        SysOpenApp existing = TenantUtil.callAsSystem(() -> sysOpenAppDao.queryByCode(app.getAppCode()));
        if (existing != null) {
            throw new NwaySystemException("应用编码已存在: " + app.getAppCode());
        }
        boolean superAdmin = TenantUtil.isSuperAdmin();
        assertScopesAllowed(app.getGrantedScopes(), superAdmin);
        if (!superAdmin) {
            // 租户自建应用：只能挂在自身租户，默认无 scope、NONE 数据范围、禁用，待平台管理员审批后启用
            app.setTenantCode(TenantUtil.currentTenantCode());
            app.setGrantedScopes("[]");
            app.setDataScopeType("NONE");
            app.setStatus("disabled");
            app.setBundleScopeType(OpenBundleScopeGuard.SCOPE_APP_TENANT);
            app.setBundleTenantCodes(null);
            app.setAllowSuperAdminBundle(Boolean.FALSE);
        } else {
            if (!StringUtils.hasText(app.getStatus())) {
                app.setStatus("using");
            }
            if (!StringUtils.hasText(app.getDataScopeType())) {
                app.setDataScopeType("NONE");
            }
            if (!StringUtils.hasText(app.getBundleScopeType())) {
                app.setBundleScopeType(OpenBundleScopeGuard.SCOPE_APP_TENANT);
            }
        }
        // 生成明文密钥
        String plainSecret = generateSecret();
        app.setAppSecret(BCRYPT.encode(plainSecret));
        app.setSecretVersion(1);
        if (app.getAllowSuperAdminBundle() == null) {
            app.setAllowSuperAdminBundle(Boolean.FALSE);
        }
        // 库表这些列 NOT NULL 且无默认值：新建时给空数组，避免插入失败
        if (!StringUtils.hasText(app.getGrantedScopes())) {
            app.setGrantedScopes("[]");
        }
        if (!StringUtils.hasText(app.getDataScopeDeptIds())) {
            app.setDataScopeDeptIds("[]");
        }
        if (!StringUtils.hasText(app.getAllowedIps())) {
            app.setAllowedIps("[]");
        }
        // JSON 序列化 scope / deptIds / ips
        normalizeJsonFields(app);
        normalizeSsoRedirectUris(app);
        sysOpenAppDao.insert(app);
        return plainSecret;
    }

    /**
     * 更新应用基本信息（不含密钥）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateApp(SysOpenApp app) {
        authorizationGuard.assertAllowed("nway-system", "open_app", "edit");
        SysOpenApp existing = sysOpenAppDao.getById(app.getId());
        if (existing == null) {
            throw new NwaySystemException("应用不存在");
        }
        normalizeJsonFields(app);
        // SSO 白名单：null 表示本次未提交该字段，保留库中原值；显式 "[]" 表示清空（禁止 SSO）
        if (app.getSsoRedirectUris() == null) {
            app.setSsoRedirectUris(existing.getSsoRedirectUris());
        }
        normalizeSsoRedirectUris(app);
        // 不允许修改 appCode 和 appSecret
        app.setAppCode(existing.getAppCode());
        app.setAppSecret(existing.getAppSecret());
        // 归属租户不可通过更新接口变更：以库中记录为准并校验写权限
        app.setTenantCode(existing.getTenantCode());
        TenantUtil.assertAdminCanManageTenant(existing.getTenantCode());
        if (StringUtils.hasText(app.getGrantedScopes())) {
            assertScopesAllowed(app.getGrantedScopes(), TenantUtil.isSuperAdmin());
        }
        // 安全字段不随更新请求覆盖
        app.setSecretVersion(existing.getSecretVersion());
        if (!TenantUtil.isSuperAdmin()) {
            app.setBundleScopeType(existing.getBundleScopeType());
            app.setBundleTenantCodes(existing.getBundleTenantCodes());
            app.setAllowSuperAdminBundle(existing.getAllowSuperAdminBundle());
        }
        sysOpenAppDao.updateById(app);
    }

    /**
     * 重置密钥，返回新的明文密钥（仅此一次可见）。
     */
    @Transactional(rollbackFor = Exception.class)
    public String resetSecret(String appId) {
        SysOpenApp app = sysOpenAppDao.getById(appId);
        if (app == null) {
            throw new NwaySystemException("应用不存在");
        }
        authorizationGuard.assertAllowed("nway-system", "open_app", "reset");
        TenantUtil.assertAdminCanManageTenant(app.getTenantCode());
        String plainSecret = generateSecret();
        app.setAppSecret(BCRYPT.encode(plainSecret));
        // 密钥版本递增：旧 Token 在下一次请求时被拦截器判定失效
        app.setSecretVersion(nextSecretVersion(app));
        sysOpenAppDao.updateById(app);
        return plainSecret;
    }

    /**
     * 验证密钥是否匹配。
     */
    public boolean verifySecret(SysOpenApp app, String plainSecret) {
        if (app == null || !StringUtils.hasText(plainSecret)) {
            return false;
        }
        return BCRYPT.matches(plainSecret, app.getAppSecret());
    }

    /**
     * 配置 scope 授权。
     *
     * @param appId    应用id
     * @param scopes   scope 列表
     */
    @Transactional(rollbackFor = Exception.class)
    public void grantScopes(String appId, List<String> scopes) {
        SysOpenApp app = sysOpenAppDao.getById(appId);
        if (app == null) {
            throw new NwaySystemException("应用不存在");
        }
        authorizationGuard.assertAllowed("nway-system", "open_app", "grant");
        TenantUtil.assertAdminCanManageTenant(app.getTenantCode());
        assertScopesAllowed(JSON.toJSONString(scopes), TenantUtil.isSuperAdmin());
        app.setGrantedScopes(JSON.toJSONString(scopes));
        sysOpenAppDao.updateById(app);
    }

    /**
     * 配置数据范围。
     */
    @Transactional(rollbackFor = Exception.class)
    public void configureDataScope(String appId, String scopeType, List<String> deptIds) {
        SysOpenApp app = sysOpenAppDao.getById(appId);
        if (app == null) {
            throw new NwaySystemException("应用不存在");
        }
        authorizationGuard.assertAllowed("nway-system", "open_app", "edit");
        TenantUtil.assertAdminCanManageTenant(app.getTenantCode());
        if ("ALL".equalsIgnoreCase(scopeType) && !TenantUtil.isSuperAdmin()) {
            throw new NwaySystemException(403, "ALL 数据范围仅超级管理员可配置");
        }
        app.setDataScopeType(scopeType);
        if ("CUSTOM".equalsIgnoreCase(scopeType)) {
            if (CollectionUtils.isEmpty(deptIds)) {
                throw new NwaySystemException("自定义数据范围必须指定部门");
            }
            app.setDataScopeDeptIds(JSON.toJSONString(deptIds));
        } else {
            app.setDataScopeDeptIds(null);
        }
        sysOpenAppDao.updateById(app);
    }

    /**
     * 启用/禁用应用。
     */
    @Transactional(rollbackFor = Exception.class)
    public void toggleStatus(String appId, boolean enable) {
        SysOpenApp app = sysOpenAppDao.getById(appId);
        if (app == null) {
            throw new NwaySystemException("应用不存在");
        }
        authorizationGuard.assertAllowed("nway-system", "open_app", "edit");
        TenantUtil.assertAdminCanManageTenant(app.getTenantCode());
        if (!enable && !canApproveOpenApp()) {
            // 启用/禁用是平台审批动作，租户只能申请，不能自行启用
            throw new NwaySystemException(403, "开放应用启用/禁用仅平台管理员可操作");
        }
        app.setStatus(enable ? "using" : "disabled");
        if (!enable) {
            app.setSecretVersion(nextSecretVersion(app));
        }
        sysOpenAppDao.updateById(app);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteApp(String appId) {
        SysOpenApp app = sysOpenAppDao.getById(appId);
        if (app == null) {
            return;
        }
        authorizationGuard.assertAllowed("nway-system", "open_app", "delete");
        TenantUtil.assertAdminCanManageTenant(app.getTenantCode());
        app.setSecretVersion(nextSecretVersion(app));
        sysOpenAppDao.updateById(app);
        sysOpenAppDao.deleteById(appId);
    }

    public SysOpenApp getById(String appId) {
        return sysOpenAppDao.getById(appId);
    }

    public SysOpenApp getByCode(String appCode) {
        return sysOpenAppDao.queryByCode(appCode);
    }

    public List<OpenAppVo> queryAll() {
        List<SysOpenApp> apps = sysOpenAppDao.queryAll();
        if (CollectionUtils.isEmpty(apps)) {
            return List.of();
        }
        List<OpenAppVo> voList = ConverterUtil.convert(apps, OpenAppVo.class);
        Map<String, String> tenantNameMap = tenantNameResolver.resolveNames(
                voList.stream().map(OpenAppVo::getTenantCode).collect(Collectors.toSet()));
        voList.forEach(vo -> {
            if (StringUtils.hasText(vo.getTenantCode())) {
                vo.setTenantName(tenantNameMap.getOrDefault(vo.getTenantCode(), ""));
            }
        });
        return voList;
    }

    // ==================== Private ====================

    /**
     * scope 白名单校验：未知 scope 拒绝；{@code *} 仅超管可配置。
     */
    private void assertScopesAllowed(String grantedScopesJson, boolean superAdmin) {
        if (!StringUtils.hasText(grantedScopesJson)) {
            return;
        }
        List<String> scopes;
        try {
            scopes = JSON.parseArray(grantedScopesJson, String.class);
        } catch (RuntimeException e) {
            throw new NwaySystemException("scope 必须是 JSON 字符串数组");
        }
        if (CollectionUtils.isEmpty(scopes)) {
            return;
        }
        Set<String> allowed = allowedScopes();
        for (String scope : scopes) {
            if (!StringUtils.hasText(scope)) {
                continue;
            }
            if ("*".equals(scope)) {
                if (!superAdmin) {
                    throw new NwaySystemException(403, "通配 scope 仅超级管理员可配置");
                }
                continue;
            }
            if (!allowed.contains(scope)) {
                throw new NwaySystemException("未知 scope：" + scope);
            }
        }
    }

    /**
     * 可用 scope = 平台模块固定 scope ∪ 资源目录中 nway-system 的已登记动作。
     */
    private Set<String> allowedScopes() {
        Set<String> allowed = new java.util.LinkedHashSet<>(BASE_SCOPES);
        List<SysResource> resources = resourceDao.listByApp("nway-system");
        for (SysResource resource : resources) {
            if ("*".equals(resource.getResourceCode())) {
                continue;
            }
            for (SysResourceAction action : resourceDao.listActions(resource.getId())) {
                allowed.add(resource.getResourceCode() + ":" + action.getAction());
            }
        }
        return allowed;
    }

    private static int nextSecretVersion(SysOpenApp app) {
        return app.getSecretVersion() == null ? 2 : app.getSecretVersion() + 1;
    }

    /**
     * 平台管理员：超管或持有 public 管理授权的管理员（开放应用审批）。
     */
    private static boolean canApproveOpenApp() {
        if (TenantUtil.isSuperAdmin()) {
            return true;
        }
        return TenantUtil.isAdmin()
                && TenantUtil.currentAdminTenantCodes().contains(TenantUtil.PUBLIC_TENANT_CODE);
    }

    private String generateSecret() {
        byte[] bytes = new byte[SECRET_LENGTH];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private void normalizeJsonFields(SysOpenApp app) {
        // grantedScopes: 如果传入的是 List 则序列化
        // 这里假设前端已传 JSON 字符串，若不是则兼容处理
    }

    /**
     * 归一化并校验 SSO 回调白名单。
     * <p>
     * 规则：绝对 URL；scheme 仅 http/https（生产禁止 http，localhost 除外）；
     * 禁止 userinfo 与 fragment；通配只允许结尾 {@code *}。空数组等价于未配置（禁止 SSO）。
     */
    private void normalizeSsoRedirectUris(SysOpenApp app) {
        String raw = app.getSsoRedirectUris();
        if (!StringUtils.hasText(raw)) {
            app.setSsoRedirectUris(null);
            return;
        }
        List<String> uris;
        try {
            uris = JSON.parseArray(raw, String.class);
        } catch (RuntimeException e) {
            throw new NwaySystemException("ssoRedirectUris 必须是 JSON 字符串数组");
        }
        if (CollectionUtils.isEmpty(uris)) {
            app.setSsoRedirectUris(null);
            return;
        }
        List<String> normalized = new ArrayList<>();
        for (String value : uris) {
            if (!StringUtils.hasText(value)) {
                continue;
            }
            String uri = value.trim();
            boolean prefixWildcard = uri.endsWith("*");
            String target = prefixWildcard ? uri.substring(0, uri.length() - 1) : uri;
            if (target.contains("*")) {
                throw new NwaySystemException("SSO 回调地址只允许结尾 * 通配：" + uri);
            }
            URI parsed;
            try {
                parsed = URI.create(target);
            } catch (RuntimeException e) {
                throw new NwaySystemException("SSO 回调地址不是合法 URL：" + uri);
            }
            if (!parsed.isAbsolute() || parsed.getHost() == null) {
                throw new NwaySystemException("SSO 回调地址必须是绝对 URL：" + uri);
            }
            String scheme = parsed.getScheme() == null ? "" : parsed.getScheme().toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                throw new NwaySystemException("SSO 回调地址仅支持 http/https：" + uri);
            }
            if (parsed.getUserInfo() != null || parsed.getFragment() != null) {
                throw new NwaySystemException("SSO 回调地址禁止包含用户名/密码或 fragment：" + uri);
            }
            boolean loopback = "localhost".equalsIgnoreCase(parsed.getHost())
                    || "127.0.0.1".equals(parsed.getHost()) || "::1".equals(parsed.getHost());
            boolean allowHttpRedirect = configService.getBoolean("nway.open.sso.allow-http-redirect", false);
            if ("http".equals(scheme) && !allowHttpRedirect && !loopback) {
                throw new NwaySystemException("生产环境禁止 http 回调地址（仅本地联调可开启 allow-http-redirect）：" + uri);
            }
            normalized.add(uri);
        }
        app.setSsoRedirectUris(normalized.isEmpty() ? null : JSON.toJSONString(normalized));
    }
}
