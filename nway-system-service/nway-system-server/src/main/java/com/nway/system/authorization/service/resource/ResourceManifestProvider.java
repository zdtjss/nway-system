package com.nway.system.authorization.service.resource;

import com.nway.system.authorization.service.resource.PermissionRequirementResolver.PermissionRequirement;
import com.nway.system.common.web.ApiPathPatterns;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 构建接口资源清单（manifest）。
 * <p>
 * 清单只服务启动期报表与校验，运行期鉴权直接读取 {@link HandlerMethod} 上的注解。
 * 声明来源：
 * <ol>
 *   <li>{@code @PublicApi} → 登录态通用接口（不参与资源授权）；</li>
 *   <li>{@link com.nway.system.authorization.annotation.RequiresPermission} → 代码即事实；</li>
 *   <li>都没有 → {@code UNCOVERED}（运行期 fail-closed，启动期按配置阻断）。</li>
 * </ol>
 * 开放平台接口（{@code /open/**}）由 OpenApiInterceptor 独立鉴权，不纳入本清单。
 */
@Component
public class ResourceManifestProvider {

    private final ObjectProvider<RequestMappingHandlerMapping> handlerMappingProvider;
    private final PermissionRequirementResolver requirementResolver;

    private volatile ResourceManifest manifest;

    public ResourceManifestProvider(
            @Qualifier("requestMappingHandlerMapping") ObjectProvider<RequestMappingHandlerMapping> handlerMappingProvider,
            PermissionRequirementResolver requirementResolver) {
        this.handlerMappingProvider = handlerMappingProvider;
        this.requirementResolver = requirementResolver;
    }

    /** 获取（首次访问时构建）资源清单。 */
    public ResourceManifest get() {
        ResourceManifest current = manifest;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (manifest == null) {
                manifest = build();
            }
            return manifest;
        }
    }

    /** 强制重建（资源变更后刷新）。 */
    public synchronized ResourceManifest rebuild() {
        manifest = build();
        return manifest;
    }

    private ResourceManifest build() {
        RequestMappingHandlerMapping handlerMapping = handlerMappingProvider.getObject();
        List<ResourceManifest.Entry> entries = new ArrayList<>();
        handlerMapping.getHandlerMethods().forEach((info, handler) -> {
            for (String pattern : patternsOf(info)) {
                if (ApiPathPatterns.isIgnored(pattern)) {
                    continue;
                }
                entries.addAll(toEntries(pattern, info, handler));
            }
        });
        return new ResourceManifest(entries);
    }

    private List<ResourceManifest.Entry> toEntries(String pattern, RequestMappingInfo info,
                                                   HandlerMethod handler) {
        Set<String> methods = methodsOf(info);
        if (requirementResolver.isPublicApi(handler)) {
            return List.of(new ResourceManifest.Entry(pattern, PermissionRequirementResolver.DEFAULT_APP_CODE,
                    null, List.of(), ResourceManifest.Source.PUBLIC, methods));
        }
        Optional<PermissionRequirement> resolved = requirementResolver.resolve(handler);
        if (resolved.isEmpty()) {
            return List.of(new ResourceManifest.Entry(pattern, null, null, List.of(),
                    ResourceManifest.Source.UNCOVERED, methods));
        }
        PermissionRequirement requirement = resolved.get();
        return List.of(new ResourceManifest.Entry(pattern, requirement.appCode(), requirement.resourceCode(),
                requirement.actions(), ResourceManifest.Source.ANNOTATION, methods));
    }

    /** 映射声明的方法集合；未声明时用 {@code *}（任意方法）。 */
    private static Set<String> methodsOf(RequestMappingInfo info) {
        if (info.getMethodsCondition() == null || info.getMethodsCondition().getMethods().isEmpty()) {
            return Set.of("*");
        }
        Set<String> methods = new LinkedHashSet<>();
        info.getMethodsCondition().getMethods().forEach(method -> methods.add(method.name()));
        return methods.isEmpty() ? Set.of("*") : methods;
    }

    /**
     * 取映射信息中的路径模板。
     * <p>{@code getPatternValues()} 会按当前生效的条件（PathPattern 或 Ant 风格）
     * 统一返回字符串模板；{@code getPatternsCondition()} 自 Spring 7.0 起已标记移除。
     */
    private static Set<String> patternsOf(RequestMappingInfo info) {
        return info.getPatternValues();
    }
}
