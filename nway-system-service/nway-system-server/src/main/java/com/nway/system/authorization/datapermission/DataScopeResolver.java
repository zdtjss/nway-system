package com.nway.system.authorization.datapermission;

import com.nway.system.authorization.service.decision.AuthzDecisionService;
import com.nway.system.authorization.service.decision.DataScopeRule;
import com.nway.system.authorization.service.decision.SubjectContext;
import com.nway.system.authorization.service.decision.SubjectContextResolver;
import com.nway.system.common.datapermission.DataScopeContext;
import com.nway.system.common.datapermission.ResolvedDataScope;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.identity.dao.SysDeptDao;
import com.nway.system.identity.entity.SysDept;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 数据范围解析：把当前登录人、资源、动作解析为可直接翻译为 SQL 的 {@link ResolvedDataScope}。
 * <p>
 * 复用决策内核 {@link AuthzDecisionService} 与 {@link DataScopeRule}（取最宽一类），
 * 部门编码 → 部门 id 的转换与子树展开在此完成；解析期间使用
 * {@link DataScopeContext#bypass} 绕过外层数据范围，避免内部查询被误过滤或递归。
 */
@Component
public class DataScopeResolver {

    private static final Logger log = LoggerFactory.getLogger(DataScopeResolver.class);

    private static final String DEFAULT_APP_CODE = "nway-system";

    private final AuthzDecisionService authzDecisionService;
    private final DataScopeRule dataScopeRule;
    private final SubjectContextResolver subjectContextResolver;
    private final SysDeptDao sysDeptDao;

    public DataScopeResolver(AuthzDecisionService authzDecisionService,
                             DataScopeRule dataScopeRule,
                             SubjectContextResolver subjectContextResolver,
                             SysDeptDao sysDeptDao) {
        this.authzDecisionService = authzDecisionService;
        this.dataScopeRule = dataScopeRule;
        this.subjectContextResolver = subjectContextResolver;
        this.sysDeptDao = sysDeptDao;
    }

    public ResolvedDataScope resolve(String resourceCode, String action) {
        return resolve(DEFAULT_APP_CODE, resourceCode, action);
    }

    public ResolvedDataScope resolve(String appCode, String resourceCode, String action) {
        // 解析期间内部会查 sys_user / sys_dept / sys_grant，必须绕过当前已绑定的数据范围
        return DataScopeContext.bypass(() -> doResolve(appCode, resourceCode, action));
    }

    private ResolvedDataScope doResolve(String appCode, String resourceCode, String action) {
        LoginUser user = LoginUserContext.current();
        try {
            if (user == null) {
                return ResolvedDataScope.none();
            }
            if (user.isSuperAdmin()) {
                return ResolvedDataScope.all();
            }
            SubjectContext subject = subjectContextResolver.from(user);
            if (subject == null) {
                return ResolvedDataScope.none();
            }
            AuthzDecisionService.Decision decision =
                    authzDecisionService.decide(subject, appCode, resourceCode, action);
            if (decision == null || !decision.allow()) {
                return ResolvedDataScope.none();
            }
            DataScopeRule.Scope scope = dataScopeRule.resolve(decision.dataPredicates());
            if (scope == null || scope.kind() == null) {
                return ResolvedDataScope.none();
            }
            return switch (scope.kind()) {
                case ALL -> ResolvedDataScope.all();
                case SELF -> ResolvedDataScope.self(user.getEmployeeId());
                case DEPT -> {
                    List<String> codes = nonBlank(scope.deptCodes());
                    yield codes.isEmpty()
                            ? ResolvedDataScope.none()
                            : deptScope(sysDeptDao.queryByCodes(codes));
                }
                case DEPT_TREE -> deptScope(expandDeptTree(scope.deptCodes()));
                case NONE -> ResolvedDataScope.none();
            };
        } catch (Exception e) {
            log.error("数据范围解析失败，按无数据处理: app={}, resource={}, action={}, user={}",
                    appCode, resourceCode, action, user == null ? null : user.getEmployeeId(), e);
            return ResolvedDataScope.none();
        }
    }

    private static List<String> nonBlank(List<String> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        return values.stream().filter(StringUtils::isNotBlank).toList();
    }

    private List<SysDept> expandDeptTree(List<String> deptCodes) {
        List<String> codes = nonBlank(deptCodes);
        if (codes.isEmpty()) {
            return List.of();
        }
        List<SysDept> result = new ArrayList<>();
        for (String code : codes) {
            List<SysDept> subTree = sysDeptDao.querySubTree(code);
            if (subTree != null) {
                result.addAll(subTree);
            }
        }
        return result;
    }

    private static ResolvedDataScope deptScope(List<SysDept> depts) {
        if (depts == null || depts.isEmpty()) {
            return ResolvedDataScope.none();
        }
        Set<String> ids = new LinkedHashSet<>();
        for (SysDept dept : depts) {
            if (dept != null && StringUtils.isNotBlank(dept.getId())) {
                ids.add(dept.getId());
            }
        }
        return ids.isEmpty() ? ResolvedDataScope.none() : ResolvedDataScope.dept(ids);
    }
}
