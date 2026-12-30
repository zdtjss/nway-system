package com.nway.system.common.datapermission;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 已解析的数据范围模型。
 * <p>
 * 只承载行级“部门 + 人员”两个维度：{@code DEPT_TREE} / {@code DEPT} / {@code DEPT_LIST}
 * 在解析阶段统一归一为 {@link Kind#DEPT}（部门 id 集合），翻译层不需要感知部门树。
 * 不变量由工厂方法保证：
 * <ul>
 *   <li>{@code SELF}：{@code employeeId} 非空；空白工号归一为 {@code NONE}；</li>
 *   <li>{@code DEPT}：{@code deptIds} 非空；空集合归一为 {@code NONE}；</li>
 *   <li>{@code ALL} / {@code NONE} / {@code IGNORE}：{@code employeeId == null} 且 {@code deptIds} 为空。</li>
 * </ul>
 */
public record ResolvedDataScope(Kind kind, String employeeId, List<String> deptIds) {

    public enum Kind {
        /** 显式忽略数据权限（仅用于内部查询） */
        IGNORE,
        /** 不限制 */
        ALL,
        /** 仅本人：employeeId 必填 */
        SELF,
        /** 部门集合：deptIds 已由部门编码展开为部门 id，必填非空 */
        DEPT,
        /** 无数据（fail-closed） */
        NONE
    }

    public ResolvedDataScope {
        deptIds = deptIds == null ? List.of() : List.copyOf(deptIds);
    }

    public static ResolvedDataScope ignore() {
        return new ResolvedDataScope(Kind.IGNORE, null, List.of());
    }

    public static ResolvedDataScope all() {
        return new ResolvedDataScope(Kind.ALL, null, List.of());
    }

    public static ResolvedDataScope self(String employeeId) {
        if (employeeId == null || employeeId.isBlank()) {
            return none();
        }
        return new ResolvedDataScope(Kind.SELF, employeeId, List.of());
    }

    public static ResolvedDataScope dept(Collection<String> deptIds) {
        if (deptIds == null || deptIds.isEmpty()) {
            return none();
        }
        Set<String> distinct = new LinkedHashSet<>();
        for (String deptId : deptIds) {
            if (deptId != null && !deptId.isBlank()) {
                distinct.add(deptId);
            }
        }
        if (distinct.isEmpty()) {
            return none();
        }
        return new ResolvedDataScope(Kind.DEPT, null, List.copyOf(distinct));
    }

    public static ResolvedDataScope none() {
        return new ResolvedDataScope(Kind.NONE, null, List.of());
    }
}
