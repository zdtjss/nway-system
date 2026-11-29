package com.nway.system.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Actuator 端点访问令牌过滤器（可选）。
 * <p>
 * 配置 {@code nway.security.actuator-token} 后，{@code /actuator/**} 必须携带
 * {@code X-Actuator-Token}；未配置时保持现状（由网关兜底），并在启动时提示风险。
 * <p>
 * 管理端口场景同样生效；令牌为空表示不启用，避免影响本地联调。
 *
 * @author nway
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class ActuatorTokenFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ActuatorTokenFilter.class);

    private static final String HEADER = "X-Actuator-Token";

    private final String actuatorToken;

    public ActuatorTokenFilter(@Value("${nway.security.actuator-token:}") String actuatorToken) {
        this.actuatorToken = actuatorToken;
        if (StringUtils.isBlank(actuatorToken)) {
            log.warn("Actuator 访问令牌未配置（nway.security.actuator-token）：请确保网关/Ingress 不对外转发 /actuator/**");
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        String servletPath = contextPath != null && path.startsWith(contextPath)
                ? path.substring(contextPath.length()) : path;
        return StringUtils.isBlank(actuatorToken) || !servletPath.startsWith("/actuator");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String provided = request.getHeader(HEADER);
        if (!actuatorToken.equals(provided)) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":401,\"msg\":\"缺少或错误的 Actuator 访问令牌\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }
}
