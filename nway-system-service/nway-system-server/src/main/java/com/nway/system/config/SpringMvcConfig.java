package com.nway.system.config;

import com.nway.system.common.security.interceptor.InternalServiceInterceptor;
import com.nway.system.common.web.ApiPathPatterns;
import com.nway.system.identity.web.interceptor.LoginInterceptor;
import com.nway.system.openplatform.web.interceptor.OpenApiInterceptor;
import com.nway.system.authorization.web.interceptor.PermissionInterceptor;
import com.nway.system.tenant.web.interceptor.TenantQuotaInterceptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@EnableAsync
public class SpringMvcConfig implements WebMvcConfigurer {

    @Autowired
    private LoginInterceptor loginInterceptor;

    @Autowired
    private OpenApiInterceptor openApiInterceptor;

    @Autowired
    private PermissionInterceptor permissionInterceptor;

    @Autowired
    private TenantQuotaInterceptor tenantQuotaInterceptor;

    @Autowired
    private InternalServiceInterceptor internalServiceInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 1. 登录认证拦截器（JWT 验签 + 用户上下文）
        registry.addInterceptor(loginInterceptor)
                .excludePathPatterns(ApiPathPatterns.NON_BUSINESS);

        // 2. 权限拦截器（直接读取 HandlerMethod 上的注解判定；未声明资源一律拒绝）
        //    只排除非业务处理器；登录、当前用户菜单、文件票据等业务接口统一用 @PublicApi 声明
        registry.addInterceptor(permissionInterceptor)
                .excludePathPatterns(ApiPathPatterns.NON_BUSINESS);

        // 3. 租户配额（流量保护，注册在权限拦截器之后；失败返回 429）
        registry.addInterceptor(tenantQuotaInterceptor)
                .excludePathPatterns(ApiPathPatterns.NON_BUSINESS);

        // 4. 开放平台拦截器（AppKey+Secret 鉴权）
        registry.addInterceptor(openApiInterceptor)
                .addPathPatterns("/open/**")
                .excludePathPatterns("/open/token");

        // 5. 内部服务拦截器（平台内服务令牌：iss/aud/scope/租户 校验）
        registry.addInterceptor(internalServiceInterceptor)
                .addPathPatterns("/internal/**");
    }
}
