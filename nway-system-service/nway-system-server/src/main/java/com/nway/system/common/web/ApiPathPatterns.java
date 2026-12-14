package com.nway.system.common.web;

import java.util.List;

/**
 * 非业务处理器的统一路径清单。
 * <p>
 * 这些路径由各自的拦截器或框架处理，不参与登录态与资源授权的判定：
 * <ul>
 *   <li>{@code /open/**}：开放平台，由 {@code OpenApiInterceptor} 独立鉴权；</li>
 *   <li>{@code /internal/**}：内部服务，由 {@code InternalServiceInterceptor} 校验服务令牌；</li>
 *   <li>其余为 actuator、错误转发与接口文档。</li>
 * </ul>
 * 登录、当前用户菜单、文件票据等业务接口一律通过 {@code @PublicApi} 声明，不再使用路径排除。
 */
public final class ApiPathPatterns {

    /** 非业务处理器路径（Spring MVC 拦截器排除 + 资源清单忽略共用同一份事实源） */
    public static final String[] NON_BUSINESS = {
            "/open/**", "/internal/**", "/actuator/**", "/error",
            "/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**"
    };

    /** 资源清单忽略的路径前缀（由 {@link #NON_BUSINESS} 派生，另含静态资源） */
    private static final List<String> IGNORED_PREFIXES =
            List.of("/open/", "/internal/", "/actuator", "/error",
                    "/swagger-ui", "/v3/api-docs", "/favicon");

    private ApiPathPatterns() {
    }

    /** 资源清单是否忽略该映射路径。 */
    public static boolean isIgnored(String pattern) {
        if (pattern == null) {
            return true;
        }
        for (String prefix : IGNORED_PREFIXES) {
            if (pattern.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }
}
