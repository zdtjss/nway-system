package com.nway.system.authorization.web.interceptor;

import com.nway.system.authorization.service.decision.AuthzDecisionService;
import com.nway.system.authorization.service.decision.SubjectContext;
import com.nway.system.authorization.service.decision.SubjectContextResolver;
import com.nway.system.authorization.service.resource.PermissionRequirementResolver;
import com.nway.system.authorization.service.resource.PermissionRequirementResolver.PermissionRequirement;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.common.web.SecurityResponses;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.List;
import java.util.Optional;

/**
 * 统一权限拦截器（注解直读版）。
 * <p>
 * 所需权限完全由 {@link PermissionRequirementResolver} 从 {@link HandlerMethod} 上的注解解析，
 * 不再按 URL 重新匹配资源清单；appCode / resourceCode / action 均由服务端裁定。
 * <p>
 * 判定顺序：
 * <ol>
 *   <li>处理器不是 {@link HandlerMethod}（静态资源、预检请求等）→ 放行；</li>
 *   <li>标注 {@code @PublicApi} → 放行；</li>
 *   <li>无登录上下文 → 401；</li>
 *   <li>超级管理员 → 放行；</li>
 *   <li>交给唯一决策内核 {@link AuthzDecisionService}：DENY 优先、ALLOW 并集；全部拒绝 → 403。</li>
 * </ol>
 * 租户配额由独立的 {@code TenantQuotaInterceptor} 在本拦截器之后执行；
 * 非业务处理器（开放接口、内部服务、actuator、接口文档）由 {@code ApiPathPatterns} 排除。
 */
@Slf4j
@Component
public class PermissionInterceptor implements HandlerInterceptor {

    /** 403 响应头：决策id，便于用户/管理员反馈问题 */
    public static final String DECISION_HEADER = "X-Decision-Id";

    private final AuthzDecisionService authzDecisionService;
    private final SubjectContextResolver subjectContextResolver;
    private final PermissionRequirementResolver requirementResolver;
    private final SecurityResponses securityResponses;

    public PermissionInterceptor(AuthzDecisionService authzDecisionService,
                                 SubjectContextResolver subjectContextResolver,
                                 PermissionRequirementResolver requirementResolver,
                                 SecurityResponses securityResponses) {
        this.authzDecisionService = authzDecisionService;
        this.subjectContextResolver = subjectContextResolver;
        this.requirementResolver = requirementResolver;
        this.securityResponses = securityResponses;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }

        // 登录用户通用接口（当前用户菜单、消息轮询、字典通用查询等）
        if (requirementResolver.isPublicApi(handlerMethod)) {
            return true;
        }

        LoginUser loginUser = LoginUserContext.current();
        if (loginUser == null) {
            securityResponses.unauthorized(response, "未登录");
            return false;
        }

        // 超管放行
        if (loginUser.isSuperAdmin()) {
            return true;
        }

        Optional<PermissionRequirement> resolved = requirementResolver.resolve(handlerMethod);
        if (resolved.isEmpty()) {
            log.warn("权限拒绝：接口未声明资源或动作 path={} handler={} user={}",
                    request.getServletPath(), handlerMethod.getMethod().getName(), loginUser.getEmployeeId());
            securityResponses.forbidden(response, "接口未授权，请联系管理员配置资源权限");
            return false;
        }
        PermissionRequirement requirement = resolved.get();
        List<String> candidates = requirement.actions();
        if (candidates.isEmpty()) {
            log.warn("权限拒绝：接口未声明动作 path={} handler={} user={}",
                    request.getServletPath(), handlerMethod.getMethod().getName(), loginUser.getEmployeeId());
            securityResponses.forbidden(response, "接口未授权，请联系管理员配置资源权限");
            return false;
        }

        SubjectContext subject = subjectContextResolver.from(loginUser);
        AuthzDecisionService.Decision last = null;
        for (String action : candidates) {
            last = authzDecisionService.decide(subject, requirement.appCode(),
                    requirement.resourceCode(), action);
            if (last.allow()) {
                response.setHeader(DECISION_HEADER, last.decisionId());
                return true;
            }
        }
        String decisionId = last == null ? null : last.decisionId();
        if (decisionId != null) {
            response.setHeader(DECISION_HEADER, decisionId);
        }
        log.debug("权限拒绝：用户={} 无 {}:{} 的 {} 操作权限（reason={}）",
                loginUser.getEmployeeId(), requirement.appCode(), requirement.resourceCode(), candidates,
                last == null ? "n/a" : last.reason());
        String missing = requirement.resourceCode() + ":" + String.join("/", candidates);
        securityResponses.forbidden(response, "无权限访问：缺少 " + missing, requirement.appCode(),
                requirement.resourceCode(), candidates, decisionId);
        return false;
    }
}
