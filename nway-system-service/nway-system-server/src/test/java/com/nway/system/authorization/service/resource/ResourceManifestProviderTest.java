package com.nway.system.authorization.service.resource;

import com.nway.system.common.security.PublicApi;
import com.nway.system.authorization.annotation.RequiresPermission;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 接口资源清单构建：注解声明、公共接口识别、未声明标记、类级默认动作。
 */
class ResourceManifestProviderTest {

    @Test
    @DisplayName("类级资源 + 方法级动作：清单取合并结果")
    void classLevelResourceWithMethodActions() throws Exception {
        ResourceManifest manifest = build(
                entry("/user/save", "POST", UserController.class, "save"),
                entry("/user/queryPage", "GET", UserController.class, "queryPage"));

        ResourceManifest.Entry save = find(manifest, "/user/save");
        assertThat(save.source()).isEqualTo(ResourceManifest.Source.ANNOTATION);
        assertThat(save.resourceCode()).isEqualTo("user");
        assertThat(save.actions()).containsExactly("create", "edit");

        ResourceManifest.Entry query = find(manifest, "/user/queryPage");
        assertThat(query.actions()).containsExactly("view");
    }

    @Test
    @DisplayName("方法级注解完全覆盖类级资源")
    void methodLevelOverridesResource() throws Exception {
        ResourceManifest manifest = build(
                entry("/user/resetPassword", "POST", UserController.class, "resetPassword"));

        ResourceManifest.Entry entry = find(manifest, "/user/resetPassword");
        assertThat(entry.resourceCode()).isEqualTo("role");
        assertThat(entry.actions()).containsExactly("assign");
    }

    @Test
    @DisplayName("类级默认动作：未单独声明的方法继承")
    void classLevelDefaultAction() throws Exception {
        ResourceManifest manifest = build(
                entry("/audit/list", "GET", AuditController.class, "list"));

        ResourceManifest.Entry entry = find(manifest, "/audit/list");
        assertThat(entry.resourceCode()).isEqualTo("audit_log");
        assertThat(entry.actions()).containsExactly("view");
    }

    @Test
    @DisplayName("PublicApi：识别为公共接口，不参与资源授权")
    void publicApiEntry() throws Exception {
        ResourceManifest manifest = build(
                entry("/login", "POST", PublicController.class, "login"));

        ResourceManifest.Entry entry = find(manifest, "/login");
        assertThat(entry.source()).isEqualTo(ResourceManifest.Source.PUBLIC);
        assertThat(entry.covered()).isFalse();
    }

    @Test
    @DisplayName("未声明注解：标记 UNCOVERED，启动校验阻断")
    void uncoveredEntry() throws Exception {
        ResourceManifest manifest = build(
                entry("/unknown/endpoint", "GET", PlainController.class, "plain"));

        ResourceManifest.Entry entry = find(manifest, "/unknown/endpoint");
        assertThat(entry.source()).isEqualTo(ResourceManifest.Source.UNCOVERED);
        assertThat(entry.covered()).isFalse();
    }

    @Test
    @DisplayName("注解覆盖率：公共接口不计入分母")
    void annotationCoverage() throws Exception {
        ResourceManifest manifest = build(
                entry("/user/save", "POST", UserController.class, "save"),
                entry("/login", "POST", PublicController.class, "login"));

        assertThat(manifest.annotationCoverage()).isEqualTo(1.0);
        assertThat(manifest.count(ResourceManifest.Source.PUBLIC)).isEqualTo(1);
    }

    // ====== 辅助 ======

    private static ResourceManifest.Entry find(ResourceManifest manifest, String pattern) {
        return manifest.entries().stream()
                .filter(entry -> pattern.equals(entry.pattern()))
                .findFirst()
                .orElseThrow();
    }

    private static Map.Entry<RequestMappingInfo, HandlerMethod> entry(String pattern, String httpMethod,
                                                                      Class<?> beanType, String methodName)
            throws Exception {
        Method method = findMethod(beanType, methodName);
        RequestMappingInfo info = RequestMappingInfo.paths(pattern)
                .methods(org.springframework.web.bind.annotation.RequestMethod.valueOf(httpMethod))
                .build();
        return Map.entry(info, new HandlerMethod(beanType.getDeclaredConstructor().newInstance(), method));
    }

    private static Method findMethod(Class<?> type, String name) throws NoSuchMethodException {
        for (Method method : type.getDeclaredMethods()) {
            if (method.getName().equals(name)) {
                return method;
            }
        }
        throw new NoSuchMethodException(name);
    }

    private static ResourceManifest build(Map.Entry<RequestMappingInfo, HandlerMethod>... entries) throws Exception {
        Map<RequestMappingInfo, HandlerMethod> handlers = new LinkedHashMap<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : entries) {
            handlers.put(entry.getKey(), entry.getValue());
        }
        RequestMappingHandlerMapping mapping = mock(RequestMappingHandlerMapping.class);
        when(mapping.getHandlerMethods()).thenReturn(handlers);
        ObjectProvider<RequestMappingHandlerMapping> provider = new ObjectProvider<>() {
            @Override
            public RequestMappingHandlerMapping getObject() {
                return mapping;
            }
        };
        return new ResourceManifestProvider(provider, new PermissionRequirementResolver()).get();
    }

    // ====== 测试用 Controller ======

    @RequiresPermission(resource = "user")
    @RequestMapping("user")
    static class UserController {
        @RequiresPermission(action = {"create", "edit"})
        @PostMapping("save")
        public void save() {
        }

        @RequiresPermission(action = "view")
        @GetMapping("queryPage")
        public void queryPage() {
        }

        @RequiresPermission(resource = "role", action = "assign")
        @PostMapping("resetPassword")
        public void resetPassword() {
        }
    }

    @RequiresPermission(resource = "audit_log", action = "view")
    @RequestMapping("audit")
    static class AuditController {
        @GetMapping("list")
        public void list() {
        }
    }

    @PublicApi(reason = "登录")
    @RequestMapping("login")
    static class PublicController {
        @PostMapping
        public void login() {
        }
    }

    static class PlainController {
        @GetMapping("/unknown/endpoint")
        public void plain() {
        }
    }
}
