package com.nway.system.authorization.service.grant;

import com.nway.system.authorization.service.decision.AuthzDecisionService;
import com.nway.system.authorization.service.decision.SubjectContext;
import com.nway.system.authorization.service.decision.SubjectContextResolver;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.common.tenant.TenantUtil;
import org.springframework.stereotype.Component;

/**
 * 动作级二次鉴权。
 * <p>
 * Controller 上的粗粒度注解只能表达"这个接口受某资源保护"；同一个 {@code save} 入口
 * 同时承担新增与编辑时，必须在服务层按实际动作再判定一次，避免 create/edit 互相越权。
 * <p>
 * 无登录上下文（初始化/系统任务）与超管直接放行；系统占位身份不放行普通业务动作，
 * 由调用方使用显式系统上下文。
 *
 * @author nway
 */
@Component
public class AuthorizationGuard {

    private final AuthzDecisionService decisionService;
    private final SubjectContextResolver subjectResolver;

    public AuthorizationGuard(AuthzDecisionService decisionService,
                              SubjectContextResolver subjectResolver) {
        this.decisionService = decisionService;
        this.subjectResolver = subjectResolver;
    }

    /**
     * 断言当前调用方拥有指定动作；无权限抛 403。
     */
    public void assertAllowed(String appCode, String resourceCode, String action) {
        if (!allows(appCode, resourceCode, action)) {
            throw new NwaySystemException(403, "无权限执行：" + resourceCode + ":" + action);
        }
    }

    /**
     * 当前调用方是否拥有指定动作（无登录上下文视为内部调用，放行）。
     */
    public boolean allows(String appCode, String resourceCode, String action) {
        LoginUser current = LoginUserContext.current();
        if (current == null || TenantUtil.SYSTEM_EMPLOYEE_ID.equals(current.getEmployeeId())) {
            return true;
        }
        if (current.isSuperAdmin()) {
            return true;
        }
        SubjectContext subject = subjectResolver.from(current);
        return decisionService.decide(subject, appCode, resourceCode, action).allow();
    }
}
