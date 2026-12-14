package com.nway.system.authorization.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明接口所需的权限资源与动作（资源目录与请求期鉴权的唯一代码事实源）。
 * <p>
 * 可标注在 Controller 类上（该 Controller 的默认资源），也可标注在方法上（覆盖类级声明），
 * 还可用作组合注解的元注解（{@link ElementType#ANNOTATION_TYPE}）。
 * <p>
 * 声明规则：
 * <ul>
 *   <li>类级：{@code resource} 必填；{@code action} 可选，作为该类所有方法的默认动作；</li>
 *   <li>方法级：标注了本注解时必须写 {@code action}；{@code resource} 留空时继承类级；</li>
 *   <li>方法级与类级同时声明 {@code resource} 时，方法级完全覆盖类级；</li>
 *   <li>{@code action} 含多个值表示“任一命中即可放行”，由服务层按实际动作二次判定。</li>
 * </ul>
 *
 * <pre>{@code
 * @RequiresPermission(resource = "user")
 * @RestController
 * @RequestMapping("user")
 * public class UserController {
 *
 *     @RequiresPermission(action = "view")              // 继承类级资源
 *     @GetMapping("queryPage")
 *     public Result<PageVo<UserDto>> queryPage(...) { ... }
 *
 *     @RequiresPermission(action = {"create", "edit"})  // 兼具新增与编辑：任一命中即可
 *     @PostMapping("save")
 *     public Result<String> save(...) { ... }
 * }
 * }</pre>
 */
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface RequiresPermission {

    /** 资源标识（对应 sys_resource.resource_code）；方法级留空表示继承类级声明 */
    String resource() default "";

    /** 所需动作（对应 sys_resource_action.action），命中任意一个即放行 */
    String[] action() default {};

    /** 资源所属应用，默认平台内置应用 */
    String appCode() default "nway-system";
}
