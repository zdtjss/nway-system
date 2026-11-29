package com.nway.system.openplatform.service;

import com.alibaba.fastjson2.JSON;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.identity.dao.UserDao;
import com.nway.system.identity.entity.User;
import com.nway.system.openplatform.entity.SysOpenApp;
import com.nway.system.openplatform.web.context.OpenAppContext;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * 开放平台策略包目标范围守卫（P0-03）。
 * <p>
 * {@code /open/permission/**} 只凭应用身份即可查询任意工号；若应用还持有 {@code permission:read}
 * 或 {@code *}，还会下发超管通配权限。此处按应用配置收敛查询目标：
 * <ul>
 *   <li>代理模式（user_delegate/authorization_code）：只能查询代理用户本人；</li>
 *   <li>client_credentials：按 {@code bundle_scope_type} 限定目标租户；</li>
 *   <li>超管目标：仅平台级（public/default）应用显式开启 {@code allow_super_admin_bundle} 时返回通配。</li>
 * </ul>
 * 不通过时调用方返回空 bundle / false，不返回 403/404，避免通过错误差异枚举工号是否存在。
 *
 * @author nway
 */
@Component
public class OpenBundleScopeGuard {

    private static final Logger log = LoggerFactory.getLogger(OpenBundleScopeGuard.class);

    public static final String SCOPE_SELF = "SELF";
    public static final String SCOPE_APP_TENANT = "APP_TENANT";
    public static final String SCOPE_CONFIGURED = "CONFIGURED";
    public static final String SCOPE_ALL = "ALL";

    private final OpenAppService openAppService;
    private final UserDao userDao;

    public OpenBundleScopeGuard(OpenAppService openAppService, UserDao userDao) {
        this.openAppService = openAppService;
        this.userDao = userDao;
    }

    /**
     * 查询判定结果。
     *
     * @param allowed                是否允许查询
     * @param allowSuperAdminWildcard 是否允许向超管目标下发通配权限
     * @param reason                 拒绝/放行原因（审计用）
     */
    public record ScopeDecision(boolean allowed, boolean allowSuperAdminWildcard, String reason) {

        static ScopeDecision deny(String reason) {
            return new ScopeDecision(false, false, reason);
        }

        static ScopeDecision allow(boolean wildcard, String reason) {
            return new ScopeDecision(true, wildcard, reason);
        }
    }

    /**
     * 判断该应用是否可查询目标工号的策略包。
     */
    public ScopeDecision check(OpenAppContext.OpenAppInfo appInfo, String targetEmployeeId) {
        if (appInfo == null || StringUtils.isBlank(appInfo.getAppCode())) {
            return ScopeDecision.deny("no-app");
        }
        if (StringUtils.isBlank(targetEmployeeId)) {
            return ScopeDecision.deny("no-target");
        }
        String appCode = appInfo.getAppCode();
        SysOpenApp app = TenantUtil.callAsSystem(() -> openAppService.getByCode(appCode));
        if (app == null) {
            return ScopeDecision.deny("app-not-found");
        }
        if (!"using".equalsIgnoreCase(StringUtils.defaultString(app.getStatus()))
                || (app.getExpireTime() != null && app.getExpireTime().isBefore(java.time.LocalDateTime.now()))) {
            return ScopeDecision.deny("app-unavailable");
        }
        User target = TenantUtil.callAsSystem(() -> userDao.getByEmployeeId(targetEmployeeId));
        boolean targetSuperAdmin = target != null && Boolean.TRUE.equals(target.getIsSuperAdmin());
        String proxyEmployeeId = appInfo.getEmployeeId();

        List<String> scopes = appInfo.getGrantedScopes();
        boolean crossUserAllowed = scopes != null
                && (scopes.contains("*") || scopes.contains("permission:read"));

        ScopeDecision decision;
        if (StringUtils.isNotBlank(proxyEmployeeId)) {
            // 代理模式：目标必须等于代理用户本人；本人超管时按自身身份返回通配
            decision = proxyEmployeeId.equals(targetEmployeeId)
                    ? ScopeDecision.allow(targetSuperAdmin, "delegate-self")
                    : ScopeDecision.deny("delegate-only-self");
        } else if (!crossUserAllowed) {
            // client_credentials 仅有 permission:self 时不存在"自身"可查
            decision = ScopeDecision.deny("permission-self-only");
        } else if (target == null) {
            decision = ScopeDecision.deny("target-not-found");
        } else if (targetSuperAdmin) {
            boolean allowed = Boolean.TRUE.equals(app.getAllowSuperAdminBundle()) && isPlatformApp(app);
            decision = allowed
                    ? ScopeDecision.allow(true, "platform-app-super-admin")
                    : ScopeDecision.deny("super-admin-not-allowed");
        } else {
            decision = checkClientScope(app, target);
        }
        log.info("开放策略包范围判定 appCode={}, targetEmployeeId={}, proxyEmployeeId={}, allowed={}, reason={}",
                appCode, targetEmployeeId, proxyEmployeeId, decision.allowed(), decision.reason());
        return decision;
    }

    private ScopeDecision checkClientScope(SysOpenApp app, User target) {
        String scopeType = StringUtils.upperCase(
                StringUtils.defaultIfBlank(app.getBundleScopeType(), SCOPE_APP_TENANT), Locale.ROOT);
        return switch (scopeType) {
            case SCOPE_SELF -> ScopeDecision.deny("client-credentials-self");
            case SCOPE_APP_TENANT -> {
                if (StringUtils.isBlank(target.getTenantCode())
                        || !target.getTenantCode().equals(app.getTenantCode())) {
                    yield ScopeDecision.deny("target-outside-app-tenant");
                }
                yield ScopeDecision.allow(false, "app-tenant");
            }
            case SCOPE_CONFIGURED -> {
                List<String> tenants = parseTenants(app.getBundleTenantCodes());
                if (StringUtils.isBlank(target.getTenantCode()) || !tenants.contains(target.getTenantCode())) {
                    yield ScopeDecision.deny("target-outside-configured-tenants");
                }
                yield ScopeDecision.allow(false, "configured-tenant");
            }
            case SCOPE_ALL -> {
                if (!isPlatformApp(app)) {
                    yield ScopeDecision.deny("all-scope-requires-platform-app");
                }
                yield ScopeDecision.allow(false, "all-tenants");
            }
            default -> ScopeDecision.deny("unknown-bundle-scope");
        };
    }

    private static boolean isPlatformApp(SysOpenApp app) {
        return TenantUtil.PUBLIC_TENANT_CODE.equals(app.getTenantCode())
                || TenantUtil.DEFAULT_TENANT_CODE.equals(app.getTenantCode());
    }

    private static List<String> parseTenants(String json) {
        if (StringUtils.isBlank(json)) {
            return List.of();
        }
        try {
            List<String> list = JSON.parseArray(json, String.class);
            return list == null ? List.of() : list;
        } catch (RuntimeException e) {
            return List.of();
        }
    }
}
