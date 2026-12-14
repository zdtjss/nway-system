package com.nway.system.authorization.service.decision;

import com.nway.system.authorization.entity.SysGrant;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 数据谓词解释规则（唯一实现）。
 * <p>
 * 消费 {@link AuthzDecisionService.DataPredicate}，按“取最宽一类”得到数据范围：
 * {@code ALL > DEPT_TREE（部门及下级） > DEPT/DEPT_LIST（指定部门） > SELF（仅本人） > NONE（无数据）}。
 * 用户列表、部门权限树、开放平台代理用户范围三处共用本规则，避免各自手写导致语义分叉。
 * <p>
 * 本组件只负责“哪一类生效”，部门编码到部门实体的查询与子树展开由调用方按各自输出形态完成。
 *
 * @author nway
 */
@Component
public class DataScopeRule {

    /** 数据范围档位，声明顺序即从宽到窄。 */
    public enum Kind { ALL, DEPT_TREE, DEPT, SELF, NONE }

    /**
     * 谓词解释结果。
     *
     * @param kind      生效档位
     * @param deptCodes {@code DEPT_TREE}/{@code DEPT} 时的部门编码集合（DEPT_TREE 为子树根编码）；其余为空
     */
    public record Scope(Kind kind, List<String> deptCodes) {

        static Scope of(Kind kind, List<String> deptCodes) {
            return new Scope(kind, deptCodes == null ? List.of() : List.copyOf(deptCodes));
        }
    }

    private static final Scope ALL = new Scope(Kind.ALL, List.of());
    private static final Scope SELF = new Scope(Kind.SELF, List.of());
    private static final Scope NONE = new Scope(Kind.NONE, List.of());

    /**
     * 解释决策内核下发的数据谓词，返回最宽的一类。
     *
     * @param predicates 数据谓词，可为 null
     * @return 生效范围；无谓词时为 {@link Kind#NONE}
     */
    public Scope resolve(List<AuthzDecisionService.DataPredicate> predicates) {
        if (predicates == null || predicates.isEmpty()) {
            return NONE;
        }
        if (firstOf(predicates, SysGrant.SCOPE_ALL) != null) {
            return ALL;
        }
        AuthzDecisionService.DataPredicate deptTree = firstOf(predicates, SysGrant.SCOPE_DEPT_TREE);
        if (deptTree != null) {
            return Scope.of(Kind.DEPT_TREE, deptTree.values());
        }
        // DEPT 优先于 DEPT_LIST：与原有实现保持一致的档位优先级
        AuthzDecisionService.DataPredicate dept =
                firstOf(predicates, SysGrant.SCOPE_DEPT, SysGrant.SCOPE_DEPT_LIST);
        if (dept != null) {
            return Scope.of(Kind.DEPT, dept.values());
        }
        if (firstOf(predicates, SysGrant.SCOPE_SELF) != null) {
            return SELF;
        }
        return NONE;
    }

    private static AuthzDecisionService.DataPredicate firstOf(
            List<AuthzDecisionService.DataPredicate> predicates, String... kinds) {
        for (String kind : kinds) {
            for (AuthzDecisionService.DataPredicate predicate : predicates) {
                if (predicate != null && kind.equals(predicate.kind())) {
                    return predicate;
                }
            }
        }
        return null;
    }
}
