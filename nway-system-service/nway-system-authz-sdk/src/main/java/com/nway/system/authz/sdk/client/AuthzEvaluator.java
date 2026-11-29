package com.nway.system.authz.sdk.client;

import com.nway.system.authz.sdk.model.AuthzBundle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 策略包的本地判定（纯函数，便于契约测试）。
 * <p>
 * 语义与平台决策内核一致：精确资源优先于 {@code *}；动作 {@code *} 表示全部；
 * 未匹配 → 拒绝（fail-closed）。
 */
public final class AuthzEvaluator {

    private AuthzEvaluator() {
    }

    public static boolean allows(AuthzBundle bundle, String resourceCode, String action) {
        AuthzBundle.ResourceGrant grant = find(bundle, resourceCode);
        if (grant == null) {
            return false;
        }
        List<String> actions = grant.actions();
        return actions != null && (actions.contains(AuthzBundle.ALL_ACTIONS) || actions.contains(action));
    }

    /**
     * 按动作取数据谓词：同一资源不同动作可有不同数据范围。
     * 未指定动作或未命中动作时，取所有动作谓词的最严交集（禁止取第一组）。
     */
    public static List<AuthzBundle.DataPredicate> predicates(AuthzBundle bundle, String resourceCode,
                                                              String action) {
        AuthzBundle.ResourceGrant grant = find(bundle, resourceCode);
        if (grant == null) {
            return List.of();
        }
        Map<String, List<AuthzBundle.DataPredicate>> byAction = grant.actionPredicates();
        if (byAction != null && !byAction.isEmpty()) {
            if (action != null && !action.isBlank()) {
                List<AuthzBundle.DataPredicate> exact = byAction.get(action);
                if (exact != null) {
                    return exact;
                }
                List<AuthzBundle.DataPredicate> wildcard = byAction.get(AuthzBundle.ALL_ACTIONS);
                if (wildcard != null) {
                    return wildcard;
                }
            }
            return intersect(byAction);
        }
        return grant.predicates() == null ? List.of() : grant.predicates();
    }

    /** 兼容入口：无动作信息时取全部动作谓词的最严交集。 */
    public static List<AuthzBundle.DataPredicate> predicates(AuthzBundle bundle, String resourceCode) {
        return predicates(bundle, resourceCode, null);
    }

    /**
     * 多动作谓词取最严交集：保留所有动作都出现的 kind，值取交集；任一动作 ALL 时忽略该项。
     */
    private static List<AuthzBundle.DataPredicate> intersect(
            Map<String, List<AuthzBundle.DataPredicate>> byAction) {
        List<Set<String>> kindsPerAction = new ArrayList<>();
        Map<String, List<Set<String>>> values = new LinkedHashMap<>();
        for (List<AuthzBundle.DataPredicate> predicates : byAction.values()) {
            List<AuthzBundle.DataPredicate> effective = predicates == null ? List.of() : predicates;
            boolean all = effective.stream()
                    .anyMatch(p -> AuthzBundle.DataPredicate.ALL.equals(p.kind()));
            if (all) {
                continue; // ALL ∩ X = X
            }
            if (effective.isEmpty()) {
                return List.of(); // 无谓词 = 拒绝
            }
            Set<String> kinds = new LinkedHashSet<>();
            for (AuthzBundle.DataPredicate predicate : effective) {
                if (predicate == null || predicate.kind() == null) {
                    continue;
                }
                kinds.add(predicate.kind());
                values.computeIfAbsent(predicate.kind(), k -> new ArrayList<>())
                        .add(new LinkedHashSet<>(predicate.values() == null ? List.of() : predicate.values()));
            }
            if (kinds.isEmpty()) {
                return List.of();
            }
            kindsPerAction.add(kinds);
        }
        if (kindsPerAction.isEmpty()) {
            return List.of(new AuthzBundle.DataPredicate(AuthzBundle.DataPredicate.ALL, List.of()));
        }
        Set<String> commonKinds = new LinkedHashSet<>(kindsPerAction.get(0));
        for (Set<String> kinds : kindsPerAction) {
            commonKinds.retainAll(kinds);
        }
        if (commonKinds.isEmpty()) {
            return List.of();
        }
        List<AuthzBundle.DataPredicate> result = new ArrayList<>();
        for (String kind : commonKinds) {
            List<Set<String>> sets = values.get(kind);
            if (sets == null || sets.size() != kindsPerAction.size()) {
                continue;
            }
            Set<String> intersection = new LinkedHashSet<>(sets.get(0));
            for (Set<String> valuesOfAction : sets) {
                intersection.retainAll(valuesOfAction);
            }
            if (intersection.isEmpty()) {
                continue;
            }
            result.add(new AuthzBundle.DataPredicate(kind, List.copyOf(intersection)));
        }
        return result;
    }

    /**
     * 精确资源优先，其次应用级通配。不能依赖列表顺序。
     */
    public static AuthzBundle.ResourceGrant find(AuthzBundle bundle, String resourceCode) {
        if (bundle == null || bundle.resources() == null) {
            return null;
        }
        AuthzBundle.ResourceGrant exact = bundle.resources().stream()
                .filter(r -> resourceCode.equals(r.resourceCode()))
                .findFirst()
                .orElse(null);
        if (exact != null) {
            return exact;
        }
        return bundle.resources().stream()
                .filter(r -> AuthzBundle.WILDCARD_RESOURCE.equals(r.resourceCode()))
                .findFirst()
                .orElse(null);
    }
}
