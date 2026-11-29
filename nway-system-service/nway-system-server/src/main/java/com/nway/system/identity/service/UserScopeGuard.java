package com.nway.system.identity.service;

import com.nway.system.authorization.entity.SysGrant;
import com.nway.system.authorization.service.decision.AuthzDecisionService;
import com.nway.system.authorization.service.decision.SubjectContext;
import com.nway.system.authorization.service.decision.SubjectContextResolver;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.identity.dao.SysDeptDao;
import com.nway.system.identity.entity.SysDept;
import com.nway.system.identity.entity.User;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 用户数据范围守卫（P1-04）。
 * <p>
 * 列表查询的数据范围不能代表单个目标可见：按 ID 读取/编辑/禁用/重置密码等入口，
 * 必须对目标用户再做一次数据谓词校验，否则拥有本部门范围的管理员可以操作任意工号。
 * <p>
 * 数据范围语义：ALL &gt; DEPT_TREE（部门子树）&gt; DEPT/DEPT_LIST（指定部门）&gt; SELF &gt; NONE。
 *
 * @author nway
 */
@Component
public class UserScopeGuard {

    private static final String APP_CODE = "nway-system";

    private static final String RESOURCE_CODE = "user";

    private final AuthzDecisionService decisionService;
    private final SubjectContextResolver subjectResolver;
    private final SysDeptDao sysDeptDao;

    public UserScopeGuard(AuthzDecisionService decisionService,
                          SubjectContextResolver subjectResolver,
                          SysDeptDao sysDeptDao) {
        this.decisionService = decisionService;
        this.subjectResolver = subjectResolver;
        this.sysDeptDao = sysDeptDao;
    }

    /**
     * 校验当前调用方可对目标用户执行指定动作。
     *
     * @param target 目标用户
     * @param action 动作：view/edit/reset/create
     */
    public void assertCanAccess(User target, String action) {
        if (target == null) {
            throw new NwaySystemException(404, "用户不存在");
        }
        LoginUser current = LoginUserContext.current();
        if (current == null) {
            throw new NwaySystemException(401, "未登录");
        }
        if (current.isSuperAdmin()) {
            return;
        }
        AuthzDecisionService.Decision decision = decide(current, action);
        if (!decision.allow()) {
            throw new NwaySystemException(403, "无权限操作该用户");
        }
        if (!matchesUser(decision.dataPredicates(), target, current.getEmployeeId())) {
            throw new NwaySystemException(403, "目标用户不在当前数据范围内");
        }
    }

    /**
     * 新建用户前校验目标部门是否在调用方数据范围内。
     */
    public void assertCanCreateInDept(String deptId) {
        LoginUser current = LoginUserContext.current();
        if (current == null) {
            throw new NwaySystemException(401, "未登录");
        }
        if (current.isSuperAdmin()) {
            return;
        }
        String deptCode = resolveDeptCode(deptId);
        AuthzDecisionService.Decision decision = decide(current, "create");
        if (!decision.allow()
                || !matchesDept(decision.dataPredicates(), deptCode, null, current.getEmployeeId())) {
            throw new NwaySystemException(403, "无权在该部门下创建用户");
        }
    }

    private AuthzDecisionService.Decision decide(LoginUser current, String action) {
        SubjectContext subject = subjectResolver.from(current);
        return decisionService.decide(subject, APP_CODE, RESOURCE_CODE, action);
    }

    private boolean matchesUser(List<AuthzDecisionService.DataPredicate> predicates,
                                User target, String currentEmployeeId) {
        String deptCode = resolveDeptCode(target.getDeptId());
        return matchesDept(predicates, deptCode, target.getEmployeeId(), currentEmployeeId);
    }

    private boolean matchesDept(List<AuthzDecisionService.DataPredicate> predicates, String deptCode,
                                String targetEmployeeId, String currentEmployeeId) {
        if (predicates == null || predicates.isEmpty()) {
            return false;
        }
        for (AuthzDecisionService.DataPredicate predicate : predicates) {
            if (predicate == null || predicate.kind() == null) {
                continue;
            }
            switch (predicate.kind()) {
                case SysGrant.SCOPE_ALL -> {
                    return true;
                }
                case SysGrant.SCOPE_SELF -> {
                    if (targetEmployeeId != null && targetEmployeeId.equals(currentEmployeeId)) {
                        return true;
                    }
                }
                case SysGrant.SCOPE_DEPT, SysGrant.SCOPE_DEPT_LIST -> {
                    if (StringUtils.isNotBlank(deptCode)
                            && predicate.values() != null
                            && predicate.values().contains(deptCode)) {
                        return true;
                    }
                }
                case SysGrant.SCOPE_DEPT_TREE -> {
                    if (StringUtils.isNotBlank(deptCode) && predicate.values() != null) {
                        for (String prefix : predicate.values()) {
                            if (StringUtils.isNotBlank(prefix) && deptCode.startsWith(prefix)) {
                                return true;
                            }
                        }
                    }
                }
                default -> {
                    // NONE / 未知范围：不产生可见性
                }
            }
        }
        return false;
    }

    private String resolveDeptCode(String deptId) {
        if (StringUtils.isBlank(deptId)) {
            return null;
        }
        SysDept dept = TenantUtil.callAsSystem(() -> sysDeptDao.queryById(deptId));
        return dept == null ? null : dept.getDeptCode();
    }
}
