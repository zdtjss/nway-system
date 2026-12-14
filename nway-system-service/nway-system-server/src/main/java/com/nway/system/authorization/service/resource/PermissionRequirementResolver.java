package com.nway.system.authorization.service.resource;

import com.nway.system.authorization.annotation.RequiresPermission;
import com.nway.system.common.security.PublicApi;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.method.HandlerMethod;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 注解解析器（唯一实现）。
 * <p>
 * 请求期拦截器、启动期资源清单与接口扫描共用本解析器，不再各自读取注解：
 * <ul>
 *   <li>使用 {@link AnnotatedElementUtils#findMergedAnnotation}，因此支持组合注解；</li>
 *   <li>类级与方法级合并规则见 {@link RequiresPermission}；</li>
 *   <li>结果按「Bean 类型 + 方法」缓存，运行期只解析一次。</li>
 * </ul>
 * {@link #resolve} 返回 empty 表示 {@link PublicApi} 或未声明资源：调用方应先用
 * {@link #isPublicApi} 区分“登录即可访问”和“未覆盖（fail-closed）”。
 */
@Component
public class PermissionRequirementResolver {

    /** 平台内置应用编码 */
    public static final String DEFAULT_APP_CODE = "nway-system";

    /**
     * 解析结果。
     *
     * @param appCode      应用编码
     * @param resourceCode 资源标识
     * @param actions      所需动作；空集合表示未声明动作（启动期校验失败）
     */
    public record PermissionRequirement(String appCode, String resourceCode, List<String> actions) {

        public PermissionRequirement {
            actions = actions == null ? List.of() : List.copyOf(actions);
        }
    }

    private record Key(Class<?> beanType, Method method) {
    }

    private final Map<Key, Optional<PermissionRequirement>> cache = new ConcurrentHashMap<>();
    private final Map<Key, Boolean> publicCache = new ConcurrentHashMap<>();

    /**
     * 解析处理器所需权限。
     *
     * @return empty 表示 {@link PublicApi} 或未声明资源（用 {@link #isPublicApi} 区分）
     */
    public Optional<PermissionRequirement> resolve(HandlerMethod handler) {
        if (handler == null) {
            return Optional.empty();
        }
        Key key = new Key(handler.getBeanType(), handler.getMethod());
        return cache.computeIfAbsent(key, k -> Optional.ofNullable(doResolve(handler)));
    }

    /** 是否为登录即可访问的公共接口。 */
    public boolean isPublicApi(HandlerMethod handler) {
        if (handler == null) {
            return false;
        }
        Key key = new Key(handler.getBeanType(), handler.getMethod());
        return publicCache.computeIfAbsent(key, k ->
                AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(), PublicApi.class) != null
                        || AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), PublicApi.class) != null);
    }

    private PermissionRequirement doResolve(HandlerMethod handler) {
        if (isPublicApi(handler)) {
            return null;
        }
        RequiresPermission classDecl = AnnotatedElementUtils.findMergedAnnotation(
                handler.getBeanType(), RequiresPermission.class);
        RequiresPermission methodDecl = AnnotatedElementUtils.findMergedAnnotation(
                handler.getMethod(), RequiresPermission.class);
        if (classDecl == null && methodDecl == null) {
            return null;
        }
        String resource = methodDecl != null && StringUtils.hasText(methodDecl.resource())
                ? methodDecl.resource()
                : classDecl != null ? classDecl.resource() : null;
        if (!StringUtils.hasText(resource)) {
            return null;
        }
        String appCode = resolveAppCode(classDecl, methodDecl);
        List<String> actions = resolveActions(classDecl, methodDecl);
        return new PermissionRequirement(appCode, resource.trim(), actions);
    }

    /**
     * 应用编码：类级为基础；方法级显式写了非默认值时覆盖。
     * 方法级注解未写 {@code appCode} 时取默认值，此时继承类级声明。
     */
    private static String resolveAppCode(RequiresPermission classDecl, RequiresPermission methodDecl) {
        String appCode = classDecl != null ? classDecl.appCode() : DEFAULT_APP_CODE;
        if (methodDecl != null && !DEFAULT_APP_CODE.equals(methodDecl.appCode())) {
            appCode = methodDecl.appCode();
        }
        return StringUtils.hasText(appCode) ? appCode : DEFAULT_APP_CODE;
    }

    /** 动作：方法级非空则优先，否则继承类级默认动作。 */
    private static List<String> resolveActions(RequiresPermission classDecl, RequiresPermission methodDecl) {
        String[] declared = methodDecl != null && methodDecl.action().length > 0
                ? methodDecl.action()
                : classDecl != null ? classDecl.action() : new String[0];
        LinkedHashSet<String> actions = new LinkedHashSet<>();
        for (String action : declared) {
            if (StringUtils.hasText(action)) {
                actions.add(action.trim());
            }
        }
        return new ArrayList<>(actions);
    }
}
