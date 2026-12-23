package com.nway.system;

import com.nway.system.authorization.service.resource.ActionVocabulary;
import com.nway.system.common.security.PublicApi;
import com.nway.system.authorization.annotation.RequiresPermission;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 管理端接口必须显式声明资源（{@link RequiresPermission}），否则只能标记为 {@link PublicApi}。
 * <p>
 * 这是"资源代码化"的守门测试：新增 Controller 忘记声明时构建失败，而不是等到运行期 403。
 */
class ResourceAnnotationCoverageTest {

    private static final String BASE_PACKAGE = "com.nway.system";
    private static final String OPEN_PLATFORM_PACKAGE = "com.nway.system.openplatform.web.open";
    private static final String INTERNAL_PACKAGE = "com.nway.system.message.web.internal";

    @Test
    @DisplayName("管理端 Controller 全部声明了资源或显式标记为公共接口")
    void allAdminControllersDeclareResource() throws ClassNotFoundException {
        List<String> missing = new ArrayList<>();
        for (Class<?> type : scanRestControllers()) {
            if (isOpenPlatform(type) || isInternal(type)) {
                continue;
            }
            boolean declared = type.isAnnotationPresent(RequiresPermission.class)
                    || type.isAnnotationPresent(PublicApi.class);
            if (!declared) {
                missing.add(type.getSimpleName());
            }
        }
        assertThat(missing)
                .as("以下 Controller 未声明 @RequiresPermission 或 @PublicApi")
                .isEmpty();
    }

    @Test
    @DisplayName("声明的资源标识符合命名规范")
    void resourceCodesAreWellFormed() throws ClassNotFoundException {
        for (Class<?> type : scanRestControllers()) {
            RequiresPermission annotation = type.getAnnotation(RequiresPermission.class);
            if (annotation != null) {
                assertThat(annotation.resource())
                        .as(type.getSimpleName() + " 的资源标识")
                        .matches("^[A-Za-z][A-Za-z0-9_:.\\-]{0,49}$");
            }
        }
    }

    @Test
    @DisplayName("逐个接口方法：资源与动作都能解析且动作在词表内")
    void everyEndpointResolvesResourceAndAction() throws ClassNotFoundException {
        List<String> missing = new ArrayList<>();
        for (Class<?> type : scanRestControllers()) {
            if (isOpenPlatform(type) || isInternal(type) || type.isAnnotationPresent(PublicApi.class)) {
                continue;
            }
            RequiresPermission classDecl = type.getAnnotation(RequiresPermission.class);
            for (Method method : type.getDeclaredMethods()) {
                if (!AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class)) {
                    continue;
                }
                RequiresPermission methodDecl = method.getAnnotation(RequiresPermission.class);
                if (AnnotatedElementUtils.hasAnnotation(method, PublicApi.class)) {
                    continue;
                }
                String resource = methodDecl != null && StringUtils.hasText(methodDecl.resource())
                        ? methodDecl.resource() : classDecl == null ? null : classDecl.resource();
                List<String> actions = actionsOf(classDecl, methodDecl);
                String key = type.getSimpleName() + "#" + method.getName();
                if (!StringUtils.hasText(resource)) {
                    missing.add(key + " 缺少资源声明");
                    continue;
                }
                if (actions.isEmpty()) {
                    missing.add(key + " 缺少动作声明");
                    continue;
                }
                for (String action : actions) {
                    if (!ActionVocabulary.isAllowed(action)) {
                        missing.add(key + " 声明了词表外动作：" + action);
                    }
                }
            }
        }
        assertThat(missing).as("以下接口方法声明不完整").isEmpty();
    }

    /**
     * 动作数组含多个值的接口必须显式登记：新增此类接口时同步确认服务层按实际动作二次判定。
     */
    @Test
    @DisplayName("多动作接口清单固定")
    void multiActionEndpointsArePinned() throws ClassNotFoundException {
        Set<String> actual = new TreeSet<>();
        for (Class<?> type : scanRestControllers()) {
            for (Method method : type.getDeclaredMethods()) {
                RequiresPermission annotation = method.getAnnotation(RequiresPermission.class);
                if (annotation != null && annotation.action().length > 1) {
                    actual.add(type.getSimpleName() + "#" + method.getName());
                }
            }
        }
        Set<String> expected = new TreeSet<>(Set.of(
                "UserController#add",
                "UserDeptController#save",
                "UserDeptController#addSecondary",
                "DeptController#save",
                "RoleController#insert",
                "PositionController#save",
                "PositionController#saveUserPositions",
                "PositionController#saveUserPosition",
                "TenantController#save",
                "AppController#save",
                "MenuController#save",
                "DictController#saveType",
                "DictController#saveItem",
                "MessageAdminController#channels",
                "MessageAdminController#preview",
                "MessageAdminController#targetDepts",
                "MessageAdminController#targetRoles",
                "MessageAdminController#targetUsers",
                "SysConfigController#save",
                "ConfigCenterController#save",
                "ConfigCenterController#importEnv",
                "AuthzController#preview",
                "AiChatController#createConversation",
                "AiChatController#upload",
                "AiPromptController#promote",
                "AiPromptController#extract",
                "AiInterfaceController#save",
                "AiInterfaceGroupController#save",
                "ResourceController#save"));
        assertThat(actual)
                .as("多动作接口清单变化：请确认服务层已按实际动作二次判定，并同步更新本清单")
                .containsExactlyElementsOf(expected);
    }

    private static List<String> actionsOf(RequiresPermission classDecl, RequiresPermission methodDecl) {
        String[] declared = methodDecl != null && methodDecl.action().length > 0
                ? methodDecl.action()
                : classDecl == null ? new String[0] : classDecl.action();
        LinkedHashSet<String> actions = new LinkedHashSet<>();
        for (String action : declared) {
            if (StringUtils.hasText(action)) {
                actions.add(action.trim());
            }
        }
        return new ArrayList<>(actions);
    }

    private static List<Class<?>> scanRestControllers() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        List<Class<?>> types = new ArrayList<>();
        for (BeanDefinition definition : scanner.findCandidateComponents(BASE_PACKAGE)) {
            types.add(Class.forName(definition.getBeanClassName()));
        }
        return types;
    }

    private static boolean isOpenPlatform(Class<?> type) {
        return type.getPackageName().startsWith(OPEN_PLATFORM_PACKAGE);
    }

    private static boolean isInternal(Class<?> type) {
        return type.getPackageName().startsWith(INTERNAL_PACKAGE);
    }
}
