package com.nway.system.authorization.service.grant;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.nway.system.authorization.service.decision.SubjectContext;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.authorization.dao.GrantDao;
import com.nway.system.authorization.entity.SysGrant;
import com.nway.system.identity.dao.SysUserPositionDao;
import com.nway.system.identity.entity.SysUserPosition;
import com.nway.system.identity.dao.UserRoleDao;
import com.nway.system.identity.entity.UserRole;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 用户授权加载与缓存。
 * <p>
 * 两条缓存：
 * <ol>
 *   <li>工号 → 原始有效授权（状态/时间窗已过滤），供既有调用方使用；</li>
 *   <li>「工号 + 有效租户」→ 已按租户与资源作用域预过滤、并按应用/资源建好索引的快照，
 *       判定时只取与该资源相关的少量授权。</li>
 * </ol>
 * 两者都以<b>全局授权版本</b>整体失效：版本变化（授权写入）后首个请求触发清空；
 * TTL 仅作兜底。时间窗在判定时逐条复核，保持“授权到期后立即拒绝”。
 */
@Service
public class GrantCacheService {

    private static final Logger log = LoggerFactory.getLogger(GrantCacheService.class);

    /** 通配符：资源或动作维度的“全部” */
    private static final String WILDCARD = "*";

    private final GrantDao grantDao;
    private final UserRoleDao userRoleDao;
    private final SysUserPositionDao userPositionDao;
    private final AuthzVersionService versionService;
    private final GrantScopeFilter scopeFilter;

    private final com.github.benmanes.caffeine.cache.Cache<String, List<SysGrant>> cache =
            Caffeine.newBuilder()
                    .maximumSize(10_000)
                    .expireAfterWrite(Duration.ofSeconds(30))
                    .build();

    private final com.github.benmanes.caffeine.cache.Cache<SnapshotKey, EffectiveGrants> snapshotCache =
            Caffeine.newBuilder()
                    .maximumSize(10_000)
                    .expireAfterWrite(Duration.ofSeconds(30))
                    .build();

    private volatile long knownVersion = Long.MIN_VALUE;

    public GrantCacheService(GrantDao grantDao, UserRoleDao userRoleDao,
                             SysUserPositionDao userPositionDao, AuthzVersionService versionService,
                             GrantScopeFilter scopeFilter) {
        this.grantDao = grantDao;
        this.userRoleDao = userRoleDao;
        this.userPositionDao = userPositionDao;
        this.versionService = versionService;
        this.scopeFilter = scopeFilter;
    }

    public List<SysGrant> effectiveGrants(String employeeId) {
        if (employeeId == null || employeeId.isBlank()) {
            return List.of();
        }
        refreshIfVersionChanged();
        return cache.get(employeeId, this::load);
    }

    /**
     * 有效权限快照：按「工号 + 有效租户」缓存，已做租户/资源作用域收敛并建好索引。
     */
    public EffectiveGrants snapshot(SubjectContext subject) {
        if (subject == null || subject.employeeId() == null || subject.employeeId().isBlank()) {
            return EffectiveGrants.empty();
        }
        refreshIfVersionChanged();
        SnapshotKey key = new SnapshotKey(subject.employeeId(), scopeFilter.effectiveTenant(subject));
        return snapshotCache.get(key, k -> build(subject));
    }

    private EffectiveGrants build(SubjectContext subject) {
        List<SysGrant> applicable = new ArrayList<>();
        for (SysGrant grant : effectiveGrants(subject.employeeId())) {
            if (grant == null || grant.getResourceCode() == null) {
                continue;
            }
            if (scopeFilter.applies(grant, subject)) {
                applicable.add(grant);
            }
        }
        if (log.isDebugEnabled()) {
            log.debug("构建授权快照 employeeId={}, tenant={}, 有效 {} 条",
                    subject.employeeId(), scopeFilter.effectiveTenant(subject), applicable.size());
        }
        return EffectiveGrants.of(applicable);
    }

    private void refreshIfVersionChanged() {
        long version = versionService.current();
        if (version >= 0 && version != knownVersion) {
            cache.invalidateAll();
            snapshotCache.invalidateAll();
            knownVersion = version;
        }
    }

    /** 显式失效（授权写入后立即调用，避免等待版本缓存 2 秒）。 */
    public void invalidateAll() {
        cache.invalidateAll();
        snapshotCache.invalidateAll();
        knownVersion = Long.MIN_VALUE;
    }

    private List<SysGrant> load(String employeeId) {
        LocalDateTime now = LocalDateTime.now();
        List<SysGrant> grants = new ArrayList<>();
        // 缓存 key 为全局工号，加载必须显式跨租户，避免被调用方租户上下文过滤
        List<SysGrant> all = TenantUtil.callAsSystem(() -> {
            List<SysGrant> result = new ArrayList<>(grantDao.queryByUser(employeeId));
            List<String> roleIds = userRoleDao.queryByUser(List.of(employeeId)).stream().map(UserRole::getRoleId).distinct().collect(Collectors.toList());
            result.addAll(grantDao.queryBySubjects("ROLE", roleIds));
            List<String> positionIds = userPositionDao.queryByEmployee(employeeId).stream().map(SysUserPosition::getPositionId).distinct().collect(Collectors.toList());
            result.addAll(grantDao.queryBySubjects("POSITION", positionIds));
            return result;
        });
        for (SysGrant grant : all) {
            if (grant != null && grant.isEffectiveAt(now)) {
                grants.add(grant);
            }
        }
        if (log.isDebugEnabled()) {
            log.debug("加载用户授权 employeeId={}, 有效 {} 条", employeeId, grants.size());
        }
        return List.copyOf(grants);
    }

    private static String indexKey(String appCode, String resourceCode) {
        return appCode + "\u0000" + resourceCode;
    }

    private record SnapshotKey(String employeeId, String tenant) {
    }

    /**
     * 有效权限快照：参与判定的授权 + 精确资源索引 + 通配/前缀通配授权。
     */
    public static final class EffectiveGrants {

        private static final EffectiveGrants EMPTY = new EffectiveGrants(List.of(), Map.of(), List.of());

        private final List<SysGrant> grants;
        private final Map<String, List<SysGrant>> exact;
        private final List<SysGrant> wildcards;

        private EffectiveGrants(List<SysGrant> grants, Map<String, List<SysGrant>> exact,
                                List<SysGrant> wildcards) {
            this.grants = grants;
            this.exact = exact;
            this.wildcards = wildcards;
        }

        public static EffectiveGrants empty() {
            return EMPTY;
        }

        /**
         * 由已收敛的授权集合构建索引（快照构建与单元测试共用）。
         */
        public static EffectiveGrants of(List<SysGrant> scopedGrants) {
            Map<String, List<SysGrant>> exact = new HashMap<>();
            List<SysGrant> wildcards = new ArrayList<>();
            List<SysGrant> applicable = new ArrayList<>();
            for (SysGrant grant : scopedGrants) {
                if (grant == null || grant.getResourceCode() == null) {
                    continue;
                }
                applicable.add(grant);
                if (grant.getResourceCode().contains(WILDCARD)) {
                    wildcards.add(grant);
                } else {
                    exact.computeIfAbsent(indexKey(grant.getAppCode(), grant.getResourceCode()),
                            k -> new ArrayList<>()).add(grant);
                }
            }
            return new EffectiveGrants(List.copyOf(applicable), exact, List.copyOf(wildcards));
        }

        /** 参与判定的全部授权（已做租户与资源作用域收敛）。 */
        public List<SysGrant> grants() {
            return grants;
        }

        /**
         * 参与某个资源判定的授权：精确匹配的授权 + 该应用下的通配与前缀通配授权。
         */
        public List<SysGrant> candidates(String appCode, String resourceCode) {
            if (appCode == null || resourceCode == null) {
                return List.of();
            }
            List<SysGrant> result = new ArrayList<>(
                    exact.getOrDefault(indexKey(appCode, resourceCode), List.of()));
            for (SysGrant grant : wildcards) {
                if (appCode.equals(grant.getAppCode()) && resourceMatches(grant, resourceCode)) {
                    result.add(grant);
                }
            }
            return result;
        }

        private static boolean resourceMatches(SysGrant grant, String resourceCode) {
            String granted = grant.getResourceCode();
            if (granted == null) {
                return false;
            }
            if (WILDCARD.equals(granted) || granted.equals(resourceCode)) {
                return true;
            }
            return granted.endsWith(WILDCARD) && granted.length() > 1
                    && resourceCode.startsWith(granted.substring(0, granted.length() - 1));
        }
    }
}
