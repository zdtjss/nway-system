package com.nway.system.tenant.web.interceptor;

import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.common.web.SecurityResponses;
import com.nway.system.tenant.support.TenantQuotaGuard;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 租户级请求配额拦截器。
 * <p>
 * 从权限拦截器中拆出：配额是流量保护，不是授权判定，二者失败语义不同（429 vs 403）。
 * 注册在权限拦截器之后，超管与公共接口不参与限流。
 */
@Slf4j
@Component
public class TenantQuotaInterceptor implements HandlerInterceptor {

    private final TenantQuotaGuard tenantQuotaGuard;
    private final SecurityResponses securityResponses;

    public TenantQuotaInterceptor(TenantQuotaGuard tenantQuotaGuard, SecurityResponses securityResponses) {
        this.tenantQuotaGuard = tenantQuotaGuard;
        this.securityResponses = securityResponses;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }
        LoginUser loginUser = LoginUserContext.current();
        if (loginUser == null || loginUser.isSuperAdmin()) {
            return true;
        }
        if (!tenantQuotaGuard.tryAcquire(loginUser.getTenantCode())) {
            log.warn("租户 {} 触发请求配额限制 path={}", loginUser.getTenantCode(), request.getServletPath());
            securityResponses.tooManyRequests(response, "请求过于频繁，请稍后重试");
            return false;
        }
        return true;
    }
}
