package com.nway.system.authorization.service.grant;

import com.alibaba.fastjson2.JSON;
import com.nway.system.authorization.entity.SysGrant;
import com.nway.system.authorization.service.decision.AuthzDecisionService;
import com.nway.system.authorization.service.decision.SubjectContext;
import com.nway.system.authorization.service.decision.SubjectContextResolver;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.common.tenant.TenantUtil;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 授权委派上限守卫（M-01）。
 * <p>
 * 非超管只能把"自己已经拥有"的权限转授出去：
 * <ul>
 *   <li>不能授予通配资源 {@code *} 或通配动作 {@code *}；</li>
 *   <li>每个动作都必须在调用方自身在该资源上放行；</li>
 *   <li>数据范围不得比调用方更宽（ALL &gt; DEPT_TREE &gt; DEPT/DEPT_LIST &gt; SELF &gt; NONE）；</li>
 *   <li>DENY 授权仅超级管理员可写。</li>
 * </ul>
 *
 * @author nway
 */
@Component
public class GrantDelegationGuard {

    private static final String WILDCARD = "*";

    private final AuthzDecisionService decisionService;
    private final SubjectContextResolver subjectResolver;

    public GrantDelegationGuard(AuthzDecisionService decisionService,
                                SubjectContextResolver subjectResolver) {
        this.decisionService = decisionService;
        this.subjectResolver = subjectResolver;
    }

    /**
     * 调用方能否写入该授权（不抛异常版本，用于读取侧标记可编辑性）。
     */
    public boolean canDelegate(SysGrant grant) {
        try {
            assertCanDelegate(grant);
            return true;
        } catch (NwaySystemException e) {
            return false;
        }
    }

    /**
     * 校验调用方能否写入该授权。
     *
     * @throws NwaySystemException 403 越权委派
     */
    public void assertCanDelegate(SysGrant grant) {
        LoginUser current = LoginUserContext.current();
        // 初始化/系统任务：无登录上下文，由调用方与事务边界保证
        if (current == null || TenantUtil.SYSTEM_EMPLOYEE_ID.equals(current.getEmployeeId())) {
            return;
        }
        if (current.isSuperAdmin()) {
            return;
        }
        if (grant == null) {
            return;
        }
        if (WILDCARD.equals(grant.getResourceCode())) {
            throw new NwaySystemException(403, "通配资源授权仅超级管理员可操作");
        }
        List<String> actions = parseActions(grant.getActions());
        if (actions.isEmpty()) {
            throw new NwaySystemException("动作不能为空（全部动作请显式写 [\"*\"]）");
        }
        if (actions.contains(WILDCARD)) {
            throw new NwaySystemException(403, "通配动作授权仅超级管理员可操作");
        }
        SubjectContext caller = subjectResolver.from(current);
        List<AuthzDecisionService.Decision> decisions = new ArrayList<>();
        for (String action : actions) {
            AuthzDecisionService.Decision decision = decisionService.decide(
                    caller, grant.getAppCode(), grant.getResourceCode(), action);
            if (!decision.allow()) {
                throw new NwaySystemException(403,
                        "不能授予自己不具备的动作：" + grant.getResourceCode() + ":" + action);
            }
            decisions.add(decision);
        }
        assertDataScopeNotBroader(grant, decisions);
        if (!grant.isAllow()) {
            throw new NwaySystemException(403, "DENY 授权仅超级管理员可操作");
        }
    }

    /**
     * 目标数据范围必须落在调用方任一动作授权的谓词范围内。
     */
    private void assertDataScopeNotBroader(SysGrant grant,
                                           List<AuthzDecisionService.Decision> decisions) {
        String targetScope = StringUtils.defaultIfBlank(grant.getDataScope(), SysGrant.SCOPE_SELF)
                .toUpperCase(Locale.ROOT);
        if (SysGrant.SCOPE_NONE.equals(targetScope)) {
            return;
        }
        boolean all = false;
        Set<String> kinds = new LinkedHashSet<>();
        Set<String> callerDeptCodes = new LinkedHashSet<>();
        for (AuthzDecisionService.Decision decision : decisions) {
            if (decision.dataPredicates() == null) {
                continue;
            }
            for (AuthzDecisionService.DataPredicate predicate : decision.dataPredicates()) {
                if (predicate == null || predicate.kind() == null) {
                    continue;
                }
                if (SysGrant.SCOPE_ALL.equals(predicate.kind())) {
                    all = true;
                }
                kinds.add(predicate.kind());
                if (SysGrant.SCOPE_DEPT.equals(predicate.kind())
                        || SysGrant.SCOPE_DEPT_TREE.equals(predicate.kind())
                        || SysGrant.SCOPE_DEPT_LIST.equals(predicate.kind())) {
                    callerDeptCodes.addAll(predicate.values());
                }
            }
        }
        if (all) {
            return;
        }
        switch (targetScope) {
            case SysGrant.SCOPE_SELF -> {
                if (kinds.isEmpty()) {
                    throw new NwaySystemException(403, "不能授予超出自身数据范围的数据权限");
                }
            }
            case SysGrant.SCOPE_DEPT -> {
                if (!kinds.contains(SysGrant.SCOPE_DEPT)
                        && !kinds.contains(SysGrant.SCOPE_DEPT_TREE)) {
                    throw new NwaySystemException(403, "不能授予超出自身数据范围的数据权限");
                }
            }
            case SysGrant.SCOPE_DEPT_TREE -> {
                if (!kinds.contains(SysGrant.SCOPE_DEPT_TREE)) {
                    throw new NwaySystemException(403, "不能授予超出自身数据范围的数据权限");
                }
            }
            case SysGrant.SCOPE_DEPT_LIST -> {
                List<String> targetDeptCodes = parseActions(grant.getScopeDeptIds());
                if (targetDeptCodes.isEmpty()) {
                    throw new NwaySystemException("DEPT_LIST 范围必须提供部门编码列表");
                }
                boolean coversByTree = kinds.contains(SysGrant.SCOPE_DEPT)
                        || kinds.contains(SysGrant.SCOPE_DEPT_TREE);
                for (String targetCode : targetDeptCodes) {
                    boolean covered = coversByTree && callerDeptCodes.stream()
                            .anyMatch(code -> targetCode.startsWith(code));
                    if (!covered) {
                        covered = kinds.contains(SysGrant.SCOPE_DEPT_LIST)
                                && callerDeptCodes.contains(targetCode);
                    }
                    if (!covered) {
                        throw new NwaySystemException(403,
                                "不能授予超出自身数据范围的部门：" + targetCode);
                    }
                }
            }
            default -> throw new NwaySystemException(403, "不支持的数据范围：" + targetScope);
        }
    }

    private static List<String> parseActions(String json) {
        if (StringUtils.isBlank(json)) {
            return List.of();
        }
        try {
            List<String> list = JSON.parseArray(json, String.class);
            return list == null ? List.of() : list;
        } catch (RuntimeException e) {
            throw new NwaySystemException("动作必须是 JSON 字符串数组：" + json);
        }
    }
}
