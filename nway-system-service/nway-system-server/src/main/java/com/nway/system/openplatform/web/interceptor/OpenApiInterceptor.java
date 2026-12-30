package com.nway.system.openplatform.web.interceptor;

import com.nway.system.common.web.interceptor.RateLimiter;
import com.alibaba.fastjson2.JSON;
import com.nway.system.openplatform.service.OpenApiLogService;
import com.nway.system.openplatform.service.OpenAppService;
import com.nway.system.openplatform.service.OpenTokenService;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.util.ClientIpResolver;
import com.nway.system.common.security.JwtUtil;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.common.datapermission.DataScopeContext;
import com.nway.system.openplatform.web.context.OpenAppContext;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.openplatform.entity.SysOpenApp;
import com.nway.system.identity.dao.UserDao;
import com.nway.system.identity.entity.User;
import com.nway.system.tenant.support.TenantStatusCache;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.List;

/**
 * 开放平台 API 拦截器。
 * <p>
 * 负责：Token 验证 → scope 推断与校验 → IP 白名单 → 限流 → 设置上下文 → 审计日志。
 *
 * @author nway
 */
@Slf4j
@Component
public class OpenApiInterceptor implements HandlerInterceptor {

    @Autowired
    private OpenTokenService openTokenService;
    @Autowired
    private OpenAppService openAppService;
    @Autowired
    private OpenApiLogService openApiLogService;
    @Autowired
    private RateLimiter rateLimiter;
    @Autowired
    private ClientIpResolver clientIpResolver;
    @Autowired
    private UserDao userDao;
    @Autowired
    private TenantStatusCache tenantStatusCache;

    @Value("${server.servlet.context-path}")
    private String contextPath;

    private static final String START_TIME_ATTR = "openApiStartTime";

    /** 应用自身身份（client_credentials 模式）在租户隔离上下文中的占位工号 */
    private static final String OPEN_SYSTEM_EMPLOYEE_ID = "open-system";

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        // 清理可能残留的上下文，避免线程复用导致身份/租户串号
        LoginUserContext.clean();
        DataScopeContext.clear();
        OpenAppContext.clear();
        request.setAttribute(START_TIME_ATTR, System.currentTimeMillis());
        String requestUri = request.getRequestURI();
        String apiPath = requestUri.startsWith(contextPath) ? requestUri.substring(contextPath.length()) : requestUri;

        // 1. 跳过 /open/token（认证端点）
        if ("/open/token".equals(apiPath)) {
            return true;
        }

        // 2. 验证应用 Token
        String authorization = request.getHeader("Authorization");
        if (StringUtils.isBlank(authorization) || !authorization.startsWith("Bearer ")) {
            sendError(response, 401, "缺少 Authorization Bearer Token");
            return false;
        }
        String token = authorization.substring(7);
        Claims claims = openTokenService.verifyToken(token);
        if (claims == null) {
            sendError(response, 401, "Token 无效或已过期");
            return false;
        }

        String appCode = JwtUtil.getAppCode(claims);
        String tenantCode = JwtUtil.getTenantCode(claims);
        List<String> grantedScopes = JwtUtil.getGrantedScopes(claims);
        String dataScopeType = JwtUtil.getDataScopeType(claims);
        List<String> dataScopeDeptIds = JwtUtil.getDataScopeDeptIds(claims);
        String employeeId = JwtUtil.getDelegateEmployeeId(claims);

        // 2.1 租户作用域必须存在：缺失时拒绝（避免退化为跨租户访问）
        if (StringUtils.isBlank(tenantCode)) {
            sendError(response, 403, "应用未归属租户，禁止访问开放接口");
            return false;
        }

        // 2.2 应用与 Token 版本校验（P1-08）：禁用/删除/重置密钥后旧 Token 立即失效
        // 此处尚未设置租户作用域上下文（应用可能注册在任意租户），按应用编码全局查询，显式声明系统上下文
        SysOpenApp app = TenantUtil.callAsSystem(() -> openAppService.getByCode(appCode));
        if (app == null) {
            sendError(response, 401, "应用不存在或已删除");
            return false;
        }
        if (!"using".equalsIgnoreCase(StringUtils.defaultString(app.getStatus()))) {
            sendError(response, 401, "应用已禁用");
            return false;
        }
        if (app.getExpireTime() != null && app.getExpireTime().isBefore(java.time.LocalDateTime.now())) {
            sendError(response, 401, "应用已过期");
            return false;
        }
        int appSecretVersion = app.getSecretVersion() == null ? 1 : app.getSecretVersion();
        if (JwtUtil.getSecretVersion(claims) != appSecretVersion) {
            sendError(response, 401, "Token 已失效，请重新换发");
            return false;
        }

        // 2.3 代理用户状态/版本校验
        if (StringUtils.isNotBlank(employeeId)) {
            User delegate = TenantUtil.callAsSystem(() -> userDao.getByEmployeeId(employeeId));
            if (delegate == null || !"using".equalsIgnoreCase(StringUtils.defaultString(delegate.getStatus()))) {
                sendError(response, 401, "代理用户不存在或已禁用");
                return false;
            }
            int currentVersion = delegate.getTokenVersion() == null ? 0 : delegate.getTokenVersion();
            if (JwtUtil.getUserTokenVersion(claims) != currentVersion) {
                sendError(response, 401, "代理用户 Token 已失效");
                return false;
            }
        }
        if (!tenantStatusCache.isUsable(tenantCode)) {
            sendError(response, 401, "租户不可用");
            return false;
        }

        // 3. 方法收敛：开放接口为服务端到服务端调用，不接受浏览器预检；
        //    OPTIONS 默认拒绝，TRACE/CONNECT 返回 405，避免绕过 scope 校验
        String httpMethod = request.getMethod();
        if ("OPTIONS".equalsIgnoreCase(httpMethod)) {
            sendError(response, 403, "不支持 OPTIONS");
            return false;
        }
        if ("TRACE".equalsIgnoreCase(httpMethod) || "CONNECT".equalsIgnoreCase(httpMethod)) {
            sendError(response, 405, "不支持的请求方法");
            return false;
        }

        // 3.1 从路径 + HTTP 方法推断 scope（HEAD 与 GET 同权）
        String requiredScope = resolveScope(apiPath, httpMethod);
        if (requiredScope != null && !hasScope(grantedScopes, requiredScope)) {
            sendError(response, 403, "缺少 scope: " + requiredScope);
            return false;
        }

        // 4. IP 白名单校验
        if (app != null && StringUtils.isNotBlank(app.getAllowedIps())) {
            String clientIp = getClientIp(request);
            List<String> allowedIps = JSON.parseArray(app.getAllowedIps(), String.class);
            if (allowedIps != null && !allowedIps.isEmpty() && !allowedIps.contains(clientIp)) {
                sendError(response, 403, "IP 不在白名单");
                return false;
            }
        }

        // 5. 限流
        if (app != null) {
            if (!rateLimiter.checkRateLimit(appCode, app.getRateLimit(), app.getDailyLimit())) {
                sendError(response, 429, "请求过于频繁");
                return false;
            }
        }

        // 6. 设置 OpenAppContext
        OpenAppContext.OpenAppInfo appInfo = new OpenAppContext.OpenAppInfo(
                appCode, app.getAppName(), tenantCode, grantedScopes, dataScopeType, dataScopeDeptIds, employeeId);
        OpenAppContext.set(appInfo);

        // 7. 统一设置租户作用域上下文：无论哪种授权模式，/open/** 的数据访问都收敛到应用所属租户
        //    （client_credentials 无代理用户时同样生效，避免 ORM 隔离整体失效）
        LoginUser scopeUser = new LoginUser();
        scopeUser.setEmployeeId(StringUtils.isNotBlank(employeeId) ? employeeId : OPEN_SYSTEM_EMPLOYEE_ID);
        scopeUser.setTenantCode(tenantCode);
        scopeUser.setSuperAdmin(false);
        scopeUser.setAdmin(false);
        LoginUserContext.set(scopeUser);

        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) throws Exception {
        try {
            // 记录调用审计日志
            OpenAppContext.OpenAppInfo appInfo = OpenAppContext.get();
            if (appInfo != null) {
                String requestUri = request.getRequestURI();
                String apiPath = requestUri.startsWith(contextPath) ? requestUri.substring(contextPath.length()) : requestUri;
                long startTime = (long) request.getAttribute(START_TIME_ATTR);
                long duration = System.currentTimeMillis() - startTime;
                String params = request.getQueryString();
                String errorMsg = ex != null ? ex.getMessage() : null;
                String ip = getClientIp(request);

                openApiLogService.logAsync(
                        appInfo.getAppCode(),
                        apiPath,
                        request.getMethod(),
                        params,
                        response.getStatus(),
                        duration,
                        ip,
                        appInfo.getEmployeeId(),
                        errorMsg,
                        appInfo.getTenantCode()
                );
            }
        } finally {
            OpenAppContext.clear();
            LoginUserContext.clean();
            DataScopeContext.clear();
        }
    }

    // ==================== Private ====================

    /**
     * scope 校验：{@code *} 通配放行；{@code permission:self} 允许查询策略包（目标仍由业务守卫限制）。
     */
    private boolean hasScope(List<String> grantedScopes, String requiredScope) {
        if (grantedScopes == null) {
            return false;
        }
        if (grantedScopes.contains("*") || grantedScopes.contains(requiredScope)) {
            return true;
        }
        return requiredScope.startsWith("permission:") && grantedScopes.contains("permission:self");
    }

    /**
     * 从路径 + HTTP 方法推断所需 scope。
     * <p>
     * GET /open/{module}/* → {module}:read
     * POST /open/{module}/* → {module}:write（特殊：msg → msg:send, dp → dp:check）
     * <p>
     * 例外：{@code /open/meta/*}（应用自描述，如资源目录）返回 null = 不要求 scope。
     * 该接口描述的是调用方自身可用的资源，若也要求 scope，就形成"想知道自己有哪些权限
     * 必须先拥有该权限"的循环；身份仍由前面的 Token 校验把关。
     */
    private String resolveScope(String apiPath, String method) {
        // 去掉 /open/ 前缀
        String path = apiPath.startsWith("/open/") ? apiPath.substring(6) : apiPath;
        String[] parts = path.split("/");
        if (parts.length < 1 || parts[0].isEmpty()) {
            return null;
        }
        String module = parts[0];
        if ("meta".equals(module)) {
            return null;
        }
        return switch (method.toUpperCase()) {
            // HEAD 由 Spring 映射到 GET，必须同权校验，不能因方法名缺省而放行
            case "GET", "HEAD" -> module + ":read";
            case "POST" -> switch (module) {
                // 消息发送按渠道细分 scope（msg:send / msg:sms:send / msg:email:send / msg:wxwork:send / msg:dingtalk:send），
                // 由消息发送服务按请求渠道逐项校验（缺 scope 返回 403 并提示缺失 scope）
                case "msg" -> (parts.length >= 2 && "send".equals(parts[1])) ? null : "msg:send";
                case "dp" -> "dp:check";
                default -> module + ":write";
            };
            case "PUT", "PATCH" -> module + ":write";
            case "DELETE" -> module + ":write";
            default -> null;
        };
    }

    /**
     * 客户端真实 IP（仅当直连方为可信代理时才采信 X-Forwarded-For / X-Real-IP）。
     */
    private String getClientIp(HttpServletRequest request) {
        return clientIpResolver.resolve(request);
    }

    private void sendError(HttpServletResponse response, int status, String msg) throws Exception {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(JSON.toJSONString(java.util.Map.of("code", status, "msg", msg)));
    }
}
