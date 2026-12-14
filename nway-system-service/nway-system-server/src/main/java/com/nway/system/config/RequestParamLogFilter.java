package com.nway.system.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 请求参数调试日志过滤器。
 * <p>
 * Spring MVC 的 {@code spring.mvc.log-request-details} 是全局开关，无法按接口屏蔽参数，
 * 因此由本过滤器接管该行日志：命中 {@code nway.web.request-log.mask-paths} 的接口输出
 * {@code parameters={masked}}，其余接口输出真实参数；参数名命中敏感清单时值固定脱敏。
 * <p>
 * 仅在 DEBUG 级别开启时才读取参数，未开启时对请求零影响；
 * multipart 请求不读取参数（提前解析会消费请求体，导致文件上传失败）。
 *
 * @author nway
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class RequestParamLogFilter extends OncePerRequestFilter {

    /** 敏感参数名（小写比对）：无论是否命中屏蔽路径，值一律脱敏 */
    private static final Set<String> SENSITIVE_NAMES = Set.of(
            "password", "oldpassword", "newpassword", "confirmpassword",
            "token", "secret", "clientsecret", "privatekey", "authorization");

    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    /** 需要隐藏请求参数的接口（Ant 风格，逗号分隔） */
    private final List<String> maskPaths;

    public RequestParamLogFilter(@Value("${nway.web.request-log.mask-paths:/login/**}") List<String> maskPaths) {
        this.maskPaths = maskPaths;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {
        if (log.isDebugEnabled()) {
            logRequest(request);
        }
        filterChain.doFilter(request, response);
    }

    private void logRequest(HttpServletRequest request) {
        String method = request.getMethod();
        String uri = request.getRequestURI();
        if (isMasked(toPath(request))) {
            log.debug("{} \"{}\", parameters={{masked}}", method, uri);
            return;
        }
        String contentType = request.getContentType();
        if (contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith("multipart/")) {
            log.debug("{} \"{}\", parameters={{multipart}}", method, uri);
            return;
        }
        log.debug("{} \"{}\", parameters={}", method, uri, "{" + formatParameters(request.getParameterMap()) + "}");
    }

    /** 去掉 context path，得到用于路径匹配的部分 */
    private String toPath(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        return contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)
                ? path.substring(contextPath.length()) : path;
    }

    private boolean isMasked(String path) {
        for (String pattern : maskPaths) {
            if (pathMatcher.match(pattern, path)) {
                return true;
            }
        }
        return false;
    }

    private String formatParameters(Map<String, String[]> parameterMap) {
        return parameterMap.entrySet().stream()
                .map(entry -> entry.getKey() + ": " + formatValues(entry.getKey(), entry.getValue()))
                .collect(Collectors.joining(", "));
    }

    private String formatValues(String name, String[] values) {
        return SENSITIVE_NAMES.contains(name.toLowerCase(Locale.ROOT)) ? "[******]" : Arrays.toString(values);
    }
}
