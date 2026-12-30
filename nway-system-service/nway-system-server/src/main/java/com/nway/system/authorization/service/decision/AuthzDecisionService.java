package com.nway.system.authorization.service.decision;

import com.nway.system.authorization.service.grant.AuthzVersionService;
import com.nway.system.authorization.service.grant.GrantCacheService;
import com.nway.system.authorization.service.grant.GrantCacheService.EffectiveGrants;
import com.nway.system.authorization.service.grant.GrantScopeFilter;
import com.nway.system.authorization.dao.ResourceDao;
import com.nway.system.authorization.entity.SysGrant;
import com.nway.system.authorization.entity.SysResource;
import com.nway.system.authorization.entity.SysResourceAction;
import com.nway.system.common.tenant.TenantUtil;
import com.alibaba.fastjson2.JSON;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 唯一决策内核（PDP）。
 * <p>
 * 语义（与 {@code contracts/authz-semantics.md} 对齐）：
 * <ol>
 *   <li>超管 → ALLOW(ALL)；</li>
 *   <li>取主体有效授权快照（租户/资源作用域已收敛）；</li>
 *   <li>任一 DENY 命中 → DENY，理由为命中的授权 id；</li>
 *   <li>任一 ALLOW 命中 → ALLOW，数据谓词取各命中授权的并集；</li>
 *   <li>否则 DENY(no-grant)。</li>
 * </ol>
 * 每次决策产出 {@code decisionId}、命中授权与授权版本，供 403 诊断与审计关联。
 * <p>
 * 本类同时是“有效权限”的唯一派生入口：{@link #allowedActions}、{@link #permissionKeys}、
 * {@link #effectiveResources} 供菜单、前端权限键与诊断接口复用，避免各处手写合并逻辑。
 */
@Service
public class AuthzDecisionService {

    private static final Logger log = LoggerFactory.getLogger(AuthzDecisionService.class);

    public static final String ALL_ACTIONS = "*";
    private static final String PLATFORM_APP_CODE = "nway-system";

    private final GrantCacheService grantCacheService;
    private final AuthzVersionService versionService;
    private final GrantScopeFilter scopeFilter;
    private final ResourceDao resourceDao;

    public AuthzDecisionService(GrantCacheService grantCacheService, AuthzVersionService versionService,
                                GrantScopeFilter scopeFilter, ResourceDao resourceDao) {
        this.grantCacheService = grantCacheService;
        this.versionService = versionService;
        this.scopeFilter = scopeFilter;
        this.resourceDao = resourceDao;
    }

    /**
     * 数据谓词：PEP 只翻译，不再自行推导。
     * <ul>
     *   <li>{@code ALL}：不限制；</li>
     *   <li>{@code SELF}：仅本人（值=工号）；</li>
     *   <li>{@code DEPT}/{@code DEPT_TREE}：值=主体主部门 + 兼职部门编码集合（子树由消费方按组织路径展开）；</li>
     *   <li>{@code DEPT_LIST}：值=显式部门编码列表；</li>
     *   <li>{@code NONE}：无数据。</li>
     * </ul>
     */
    public record DataPredicate(String kind, List<String> values) {
    }

    public record Decision(boolean allow, String reason, String decisionId,
                           List<DataPredicate> dataPredicates,
                           List<String> matchedGrantIds, long version) {
    }

    /** 某资源上扣除 DENY 后的有效动作集合。 */
    public record EffectiveResource(String appCode, String resourceCode, List<String> actions,
                                    List<DataPredicate> dataPredicates) {
    }

    public Decision decide(SubjectContext subject, String appCode, String resourceCode, String action) {
        if (subject == null) {
            return new Decision(false, "no-subject", newDecisionId(), List.of(), List.of(),
                    versionService.current());
        }
        if (subject.superAdmin()) {
            return decideWith(subject, List.of(), appCode, resourceCode, action);
        }
        EffectiveGrants snapshot = grantCacheService.snapshot(subject);
        return decideWith(subject, snapshot.candidates(appCode, resourceCode), appCode, resourceCode, action);
    }

    /**
     * 用调用方已加载的授权做判定（bundle 等批量场景复用，避免“每个 action 重新加载一遍”）。
     * <p>
     * 语义与 {@link #decide} 完全一致：租户收敛 → resource/action 匹配 → DENY 优先 →
     * ALLOW 并集取谓词。
     */
    public Decision decideWith(SubjectContext subject, List<SysGrant> grants,
                               String appCode, String resourceCode, String action) {
        long version = versionService.current();
        String decisionId = newDecisionId();
        if (subject == null) {
            return new Decision(false, "no-subject", decisionId, List.of(), List.of(), version);
        }
        if (subject.superAdmin()) {
            return new Decision(true, "super-admin", decisionId,
                    List.of(new DataPredicate(SysGrant.SCOPE_ALL, List.of())), List.of(), version);
        }
        if (grants == null) {
            grants = List.of();
        }
        // 租户/资源作用域收敛复用 GrantScopeFilter（与策略包 bundle 同一实现）。
        // 时间窗/状态在决策时复核：缓存命中期间授权到期也必须立即拒绝。
        LocalDateTime now = LocalDateTime.now();
        List<SysGrant> matched = new ArrayList<>();
        for (SysGrant grant : grants) {
            if (!grant.isEffectiveAt(now)) {
                continue;
            }
            if (!scopeFilter.applies(grant, subject)) {
                continue;
            }
            if (resourceMatches(grant, appCode, resourceCode) && actionMatches(grant, action)) {
                matched.add(grant);
            }
        }
        List<SysGrant> denies = matched.stream().filter(g -> !g.isAllow()).toList();
        if (!denies.isEmpty()) {
            List<String> ids = denies.stream().map(SysGrant::getId).toList();
            log.debug("授权拒绝（DENY）employee={}, {}:{}, action={}, grants={}", subject.employeeId(), appCode, resourceCode, action, ids);
            return new Decision(false, "deny-grant", decisionId, List.of(), ids, version);
        }
        List<SysGrant> allows = matched.stream().filter(SysGrant::isAllow).toList();
        if (allows.isEmpty()) {
            return new Decision(false, "no-grant", decisionId, List.of(), List.of(), version);
        }
        return new Decision(true, "allow-grant", decisionId,
                predicates(allows, subject), allows.stream().map(SysGrant::getId).toList(), version);
    }

    /** 便捷判定：仅关心是否放行。 */
    public boolean allows(SubjectContext subject, String appCode, String resourceCode, String action) {
        return decide(subject, appCode, resourceCode, action).allow();
    }

    /**
     * 批量判定项。{@code action} 为空表示“该资源上任意动作放行即可”（菜单可见性场景）。
     */
    public record Check(String key, String appCode, String resourceCode, String action) {
    }

    /**
     * 批量判定：<b>只加载一次授权</b>，逐项复用；返回放行的 key 集合。
     */
    public Set<String> decideBatch(SubjectContext subject, List<Check> checks) {
        if (subject == null || checks == null || checks.isEmpty()) {
            return Set.of();
        }
        if (subject.superAdmin()) {
            return checks.stream().map(Check::key).collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        }
        EffectiveGrants snapshot = grantCacheService.snapshot(subject);
        Set<String> allowed = new LinkedHashSet<>();
        for (Check check : checks) {
            List<SysGrant> candidates = snapshot.candidates(check.appCode(), check.resourceCode());
            boolean ok = check.action() == null || check.action().isBlank()
                    ? allowsAnyWith(subject, candidates, check.appCode(), check.resourceCode())
                    : decideWith(subject, candidates, check.appCode(), check.resourceCode(), check.action()).allow();
            if (ok) {
                allowed.add(check.key());
            }
        }
        return allowed;
    }

    /**
     * 该资源上是否至少有一个动作放行（DENY 优先）。
     */
    public boolean allowsAnyWith(SubjectContext subject, List<SysGrant> grants,
                                 String appCode, String resourceCode) {
        if (subject == null) {
            return false;
        }
        if (subject.superAdmin()) {
            return true;
        }
        if (grants == null) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now();
        boolean allowed = false;
        for (SysGrant grant : grants) {
            if (!grant.isEffectiveAt(now)) {
                continue;
            }
            if (!scopeFilter.applies(grant, subject)) {
                continue;
            }
            if (!resourceMatches(grant, appCode, resourceCode)) {
                continue;
            }
            if (!grant.isAllow()) {
                return false;
            }
            allowed = true;
        }
        return allowed;
    }

    /**
     * 某资源上扣除 DENY 后的动作集合；通配动作按资源目录展开。
     */
    public List<String> allowedActions(SubjectContext subject, String appCode, String resourceCode) {
        if (subject == null) {
            return List.of();
        }
        if (subject.superAdmin()) {
            return List.of(ALL_ACTIONS);
        }
        EffectiveGrants snapshot = grantCacheService.snapshot(subject);
        LocalDateTime now = LocalDateTime.now();
        Set<String> allowed = new LinkedHashSet<>();
        Set<String> denied = new LinkedHashSet<>();
        for (SysGrant grant : snapshot.candidates(appCode, resourceCode)) {
            if (!grant.isEffectiveAt(now)) {
                continue;
            }
            Set<String> actions = parseActions(grant.getActions());
            if (grant.isAllow()) {
                allowed.addAll(actions);
            } else {
                denied.addAll(actions);
            }
        }
        if (denied.contains(ALL_ACTIONS)) {
            return List.of();
        }
        allowed.removeAll(denied);
        if (allowed.isEmpty()) {
            return List.of();
        }
        if (allowed.contains(ALL_ACTIONS)) {
            List<String> registered = registeredActions(appCode, resourceCode);
            if (registered.isEmpty()) {
                return List.of(ALL_ACTIONS);
            }
            return registered.stream().filter(action -> !denied.contains(action)).toList();
        }
        return List.copyOf(allowed);
    }

    /**
     * 前端按钮权限键（{@code 资源:动作}）：通配按资源目录展开后再扣除 DENY。
     * <p>
     * 超管返回 {@code ["*"]}；应用级通配（资源 {@code *} + 动作 {@code *}）同样返回 {@code ["*"]}。
     */
    public List<String> permissionKeys(SubjectContext subject) {
        if (subject == null) {
            return List.of();
        }
        if (subject.superAdmin()) {
            return List.of(ALL_ACTIONS);
        }
        EffectiveGrants snapshot = grantCacheService.snapshot(subject);
        LocalDateTime now = LocalDateTime.now();
        Map<String, String> keyApps = new LinkedHashMap<>();
        for (SysGrant grant : snapshot.grants()) {
            if (!grant.isAllow() || !grant.isEffectiveAt(now)) {
                continue;
            }
            List<String> actions = List.copyOf(parseActions(grant.getActions()));
            String resource = grant.getResourceCode();
            if (resource == null) {
                continue;
            }
            if (ALL_ACTIONS.equals(resource)) {
                if (actions.contains(ALL_ACTIONS)) {
                    return List.of(ALL_ACTIONS);
                }
                for (String code : registeredResources(grant.getAppCode())) {
                    addKeys(keyApps, grant.getAppCode(), code, actions);
                }
                continue;
            }
            if (resource.endsWith(ALL_ACTIONS)) {
                // 前缀通配（如 ai:*）：按资源目录展开为同前缀资源
                String prefix = resource.substring(0, resource.length() - 1);
                for (String code : registeredResources(grant.getAppCode())) {
                    if (!code.startsWith(prefix)) {
                        continue;
                    }
                    if (actions.contains(ALL_ACTIONS)) {
                        addKeys(keyApps, grant.getAppCode(), code,
                                registeredActions(grant.getAppCode(), code));
                    } else {
                        addKeys(keyApps, grant.getAppCode(), code, actions);
                    }
                }
                continue;
            }
            if (actions.contains(ALL_ACTIONS)) {
                List<String> registered = registeredActions(grant.getAppCode(), resource);
                if (registered.isEmpty()) {
                    keyApps.putIfAbsent(resource + ":" + ALL_ACTIONS, grant.getAppCode());
                } else {
                    addKeys(keyApps, grant.getAppCode(), resource, registered);
                }
            } else {
                addKeys(keyApps, grant.getAppCode(), resource, actions);
            }
        }
        if (keyApps.isEmpty()) {
            return List.of();
        }
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, String> entry : keyApps.entrySet()) {
            String key = entry.getKey();
            int idx = key.lastIndexOf(':');
            if (idx <= 0) {
                continue;
            }
            String resource = key.substring(0, idx);
            String action = key.substring(idx + 1);
            if (!isDenied(snapshot, entry.getValue(), resource, action, now)) {
                keys.add(key);
            }
        }
        return List.copyOf(keys);
    }

    /**
     * 按资源分组的有效权限与数据谓词（已做租户收敛），供诊断接口使用。
     */
    public List<EffectiveResource> effectiveResources(SubjectContext subject) {
        if (subject == null) {
            return List.of();
        }
        if (subject.superAdmin()) {
            return List.of(new EffectiveResource(PLATFORM_APP_CODE, ALL_ACTIONS, List.of(ALL_ACTIONS),
                    List.of(new DataPredicate(SysGrant.SCOPE_ALL, List.of()))));
        }
        EffectiveGrants snapshot = grantCacheService.snapshot(subject);
        LocalDateTime now = LocalDateTime.now();
        Map<String, String[]> resources = new LinkedHashMap<>();
        for (SysGrant grant : snapshot.grants()) {
            if (!grant.isAllow() || !grant.isEffectiveAt(now) || grant.getResourceCode() == null) {
                continue;
            }
            if (ALL_ACTIONS.equals(grant.getResourceCode())) {
                for (String code : registeredResources(grant.getAppCode())) {
                    resources.putIfAbsent(grant.getAppCode() + "\u0000" + code,
                            new String[]{grant.getAppCode(), code});
                }
            } else if (grant.getResourceCode().endsWith(ALL_ACTIONS)) {
                // 前缀通配（如 ai:*）：按资源目录展开为同前缀资源
                String prefix = grant.getResourceCode().substring(0, grant.getResourceCode().length() - 1);
                for (String code : registeredResources(grant.getAppCode())) {
                    if (code.startsWith(prefix)) {
                        resources.putIfAbsent(grant.getAppCode() + "\u0000" + code,
                                new String[]{grant.getAppCode(), code});
                    }
                }
            } else {
                resources.putIfAbsent(grant.getAppCode() + "\u0000" + grant.getResourceCode(),
                        new String[]{grant.getAppCode(), grant.getResourceCode()});
            }
        }
        List<EffectiveResource> result = new ArrayList<>();
        for (String[] item : resources.values()) {
            String appCode = item[0];
            String resourceCode = item[1];
            List<String> actions = allowedActions(subject, appCode, resourceCode);
            if (actions.isEmpty()) {
                continue;
            }
            List<DataPredicate> predicates = List.of();
            for (String action : actions) {
                Decision decision = decideWith(subject, snapshot.candidates(appCode, resourceCode),
                        appCode, resourceCode, action);
                if (decision.allow()) {
                    predicates = mergePredicates(predicates, decision.dataPredicates());
                }
            }
            result.add(new EffectiveResource(appCode, resourceCode, actions, predicates));
        }
        return List.copyOf(result);
    }

    // ==================== 内部 ====================

    private static void addKeys(Map<String, String> keyApps, String appCode, String resource,
                                List<String> actions) {
        if (actions == null || actions.isEmpty()) {
            return;
        }
        for (String action : actions) {
            keyApps.putIfAbsent(resource + ":" + action, appCode);
        }
    }

    private boolean isDenied(EffectiveGrants snapshot, String appCode, String resource,
                             String action, LocalDateTime now) {
        for (SysGrant grant : snapshot.candidates(appCode, resource)) {
            if (grant.isAllow() || !grant.isEffectiveAt(now)) {
                continue;
            }
            Set<String> actions = parseActions(grant.getActions());
            if (actions.contains(ALL_ACTIONS) || actions.contains(action)) {
                return true;
            }
        }
        return false;
    }

    private List<String> registeredResources(String appCode) {
        return TenantUtil.callAsSystem(() -> resourceDao.listByApp(appCode).stream()
                .map(SysResource::getResourceCode)
                .filter(java.util.Objects::nonNull)
                .toList());
    }

    private List<String> registeredActions(String appCode, String resourceCode) {
        if (ALL_ACTIONS.equals(resourceCode)) {
            return List.of();
        }
        return TenantUtil.callAsSystem(() -> {
            SysResource resource = resourceDao.getByAppAndCode(appCode, resourceCode);
            if (resource == null) {
                return List.of();
            }
            return resourceDao.listActions(resource.getId()).stream()
                    .map(SysResourceAction::getAction)
                    .filter(java.util.Objects::nonNull)
                    .toList();
        });
    }

    private static List<DataPredicate> mergePredicates(List<DataPredicate> left, List<DataPredicate> right) {
        if (right == null || right.isEmpty()) {
            return left;
        }
        Map<String, Set<String>> merged = new LinkedHashMap<>();
        for (DataPredicate predicate : left) {
            if (SysGrant.SCOPE_ALL.equals(predicate.kind())) {
                return List.of(predicate);
            }
            merged.computeIfAbsent(predicate.kind(), k -> new LinkedHashSet<>()).addAll(predicate.values());
        }
        for (DataPredicate predicate : right) {
            if (SysGrant.SCOPE_ALL.equals(predicate.kind())) {
                return List.of(predicate);
            }
            merged.computeIfAbsent(predicate.kind(), k -> new LinkedHashSet<>()).addAll(predicate.values());
        }
        List<DataPredicate> result = new ArrayList<>();
        merged.forEach((kind, values) -> result.add(new DataPredicate(kind, List.copyOf(values))));
        return result;
    }

    private static boolean resourceMatches(SysGrant grant, String appCode, String resourceCode) {
        if (!appCode.equals(grant.getAppCode())) {
            return false;
        }
        String granted = grant.getResourceCode();
        if (granted == null) {
            return false;
        }
        // * 表示该应用全部资源；ai:* 这类前缀通配只覆盖同前缀资源
        if (ALL_ACTIONS.equals(granted) || granted.equals(resourceCode)) {
            return true;
        }
        return granted.endsWith(ALL_ACTIONS) && granted.length() > 1
                && resourceCode.startsWith(granted.substring(0, granted.length() - 1));
    }

    private static boolean actionMatches(SysGrant grant, String action) {
        Set<String> actions = parseActions(grant.getActions());
        return actions.contains(ALL_ACTIONS) || actions.contains(action);
    }

    private static Set<String> parseActions(String json) {
        if (json == null || json.isBlank()) {
            return Set.of();
        }
        try {
            List<String> list = JSON.parseArray(json, String.class);
            return list == null ? Set.of() : new LinkedHashSet<>(list);
        } catch (RuntimeException e) {
            // 动作 JSON 损坏：按无动作处理（fail-closed），并留痕便于修复
            log.warn("授权动作 JSON 解析失败，按无动作处理：{}", json);
            return Set.of();
        }
    }

    /**
     * 合并数据谓词：任一条 ALL 即不限制；否则按 kind 归并（同 kind 值取并集）。
     */
    private static List<DataPredicate> predicates(List<SysGrant> grants, SubjectContext subject) {
        Map<String, Set<String>> merged = new LinkedHashMap<>();
        for (SysGrant grant : grants) {
            String scope = grant.getDataScope() == null ? SysGrant.SCOPE_SELF : grant.getDataScope();
            switch (scope) {
                case SysGrant.SCOPE_ALL -> {
                    return List.of(new DataPredicate(SysGrant.SCOPE_ALL, List.of()));
                }
                case SysGrant.SCOPE_SELF ->
                        merged.computeIfAbsent(SysGrant.SCOPE_SELF, k -> new LinkedHashSet<>())
                                .add(subject.employeeId());
                case SysGrant.SCOPE_DEPT, SysGrant.SCOPE_DEPT_TREE ->
                        merged.computeIfAbsent(scope, k -> new LinkedHashSet<>())
                                .addAll(subject.deptCodes());
                case SysGrant.SCOPE_DEPT_LIST ->
                        merged.computeIfAbsent(SysGrant.SCOPE_DEPT_LIST, k -> new LinkedHashSet<>())
                                .addAll(parseActions(grant.getScopeDeptIds()));
                default -> {
                    // NONE / 未知范围：不产生数据可见性
                }
            }
        }
        List<DataPredicate> result = new ArrayList<>();
        merged.forEach((kind, values) -> {
            if (!values.isEmpty() || SysGrant.SCOPE_ALL.equals(kind)) {
                result.add(new DataPredicate(kind, List.copyOf(values)));
            }
        });
        return result;
    }

    private static String newDecisionId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
}
