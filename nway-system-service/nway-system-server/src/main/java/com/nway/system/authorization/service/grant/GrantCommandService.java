package com.nway.system.authorization.service.grant;

import com.alibaba.fastjson2.JSON;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.authorization.dao.GrantDao;
import com.nway.system.authorization.entity.SysGrant;
import com.nway.system.authorization.entity.SysGrantChange;
import com.nway.system.authorization.entity.SysResource;
import com.nway.system.authorization.entity.SysResourceAction;
import com.nway.system.authorization.service.decision.AuthzPreviewService;
import com.nway.system.identity.dao.SysPositionDao;
import com.nway.system.identity.entity.SysPosition;
import com.nway.system.authorization.dao.ResourceDao;
import com.nway.system.identity.dao.RoleDao;
import com.nway.system.identity.entity.Role;
import com.nway.system.identity.dao.UserDao;
import com.nway.system.identity.entity.User;
import com.nway.system.portal.dao.MenuDao;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 授权写命令（唯一写入口）。
 * <p>
 * 每次写入在同一事务内完成：授权行 → 变更留痕 → 全局版本 +1；提交后清空授权缓存。
 * 这样"谁在什么时候把什么权限给了谁"永远可追溯，且缓存不会出现"旧权限长期不失效"。
 * <p>
 * 安全约束：写入前完成动作级委派上限校验；按主体/资源删除时必须带租户条件；
 * 回滚只按变更快照精确恢复，禁止按主体无差别清空。
 */
@Service
public class GrantCommandService {

    private static final Set<String> SUBJECT_TYPES = Set.of("ROLE", "USER", "POSITION", "APP");
    private static final Set<String> EFFECTS = Set.of(SysGrant.EFFECT_ALLOW, SysGrant.EFFECT_DENY);
    private static final Set<String> SCOPES = Set.of(SysGrant.SCOPE_ALL, SysGrant.SCOPE_SELF,
            SysGrant.SCOPE_DEPT, SysGrant.SCOPE_DEPT_TREE, SysGrant.SCOPE_DEPT_LIST, SysGrant.SCOPE_NONE);
    private static final String WILDCARD_RESOURCE = "*";
    private static final String WILDCARD_ACTION = "*";

    private final GrantDao grantDao;
    private final ResourceDao resourceDao;
    private final RoleDao roleDao;
    private final UserDao userDao;
    private final SysPositionDao positionDao;
    private final MenuDao menuDao;
    private final AuthzVersionService versionService;
    private final GrantActionAdvisor actionAdvisor;
    private final GrantDelegationGuard delegationGuard;
    private final TargetScopeGuard targetScopeGuard;
    private final RoleAppScopeGuard roleAppScopeGuard;
    private final AuthzPreviewService previewService;
    private final AuthzCacheInvalidationService invalidationService;

    public GrantCommandService(GrantDao grantDao, ResourceDao resourceDao, RoleDao roleDao,
                               UserDao userDao, SysPositionDao positionDao, MenuDao menuDao,
                               AuthzVersionService versionService, GrantActionAdvisor actionAdvisor,
                               GrantDelegationGuard delegationGuard, TargetScopeGuard targetScopeGuard,
                               RoleAppScopeGuard roleAppScopeGuard, AuthzPreviewService previewService,
                               AuthzCacheInvalidationService invalidationService) {
        this.grantDao = grantDao;
        this.resourceDao = resourceDao;
        this.roleDao = roleDao;
        this.userDao = userDao;
        this.positionDao = positionDao;
        this.menuDao = menuDao;
        this.versionService = versionService;
        this.actionAdvisor = actionAdvisor;
        this.delegationGuard = delegationGuard;
        this.targetScopeGuard = targetScopeGuard;
        this.roleAppScopeGuard = roleAppScopeGuard;
        this.previewService = previewService;
        this.invalidationService = invalidationService;
    }

    /**
     * 保存单条授权（新增或更新）。
     */
    @Transactional(rollbackFor = Exception.class)
    public String save(SysGrant grant, String reason) {
        validate(grant);
        SysGrant before = StringUtils.isBlank(grant.getId()) ? null : grantDao.getById(grant.getId());
        if (before == null && StringUtils.isBlank(grant.getId())) {
            // upsert：同一主体+资源+效果已有记录时更新，而不是撞唯一键
            before = grantDao.findByKey(grant.getSubjectType(), grant.getSubjectId(),
                    grant.getAppCode(), grant.getResourceCode(), grant.getEffect());
            if (before != null) {
                grant.setId(before.getId());
            }
        }
        if (before != null) {
            // DENY 行只能由超管改写，防止用 save 把封禁授权覆盖成 ALLOW
            if (!before.isAllow() && !TenantUtil.isSuperAdmin()) {
                throw new NwaySystemException(403, "DENY 授权仅超级管理员可操作");
            }
            // 唯一键不可变：否则可把可读到的他人授权行改挂到自己的主体上
            if (!sameGrantKey(before, grant)) {
                throw new NwaySystemException(403, "授权主体/应用/资源/效果不可修改，请删除后重新授权");
            }
            grant.setTenantCode(before.getTenantCode());
            grant.setVersion((before.getVersion() == null ? 0 : before.getVersion()) + 1);
        } else {
            grant.setTenantCode(resolveSubjectTenant(grant.getSubjectType(), grant.getSubjectId()));
            grant.setVersion(1L);
        }
        normalize(grant);
        assertCanManage(grant.getTenantCode());

        if (before == null) {
            grantDao.insertOrRevive(grant);
        } else {
            grantDao.updateById(grant);
        }
        long version = versionService.bump();
        writeChange(grant.getSubjectType(), grant.getSubjectId(), before, grant, reason, version,
                grant.getTenantCode());
        invalidationService.invalidateAfterCommit();
        return grant.getId();
    }

    /**
     * 替换式保存某角色的全部授权（模板开通 / 回滚等内部入口）。
     * <p>
     * 与旧实现的差异：
     * <ul>
     *   <li><b>差量写入</b>：未变化的授权行不重复校验、不写库，保留原 id 与版本；避免历史授权
     *       超出操作人委派上限时整单 403；</li>
     *   <li><b>DENY 默认保留</b>：未出现在入参中的 DENY 行不再被删除，日常保存无法解除封禁；
     *       入参显式携带的 DENY 仍会写入（模板/回滚依赖，且受委派上限约束）；</li>
     *   <li><b>角色应用范围</b>：变更项必须落在角色可授权应用范围内，避免写入不可达授权。</li>
     * </ul>
     */
    @Transactional(rollbackFor = Exception.class)
    public void replaceRoleGrants(String roleId, List<SysGrant> grants, String reason) {
        Role role = requireRole(roleId);
        assertCanManage(role.getTenantCode());

        List<SysGrant> before = grantDao.queryByRole(roleId);
        Map<String, SysGrant> currentByKey = new LinkedHashMap<>();
        for (SysGrant row : before) {
            currentByKey.put(grantKey(row), row);
        }

        Map<String, SysGrant> desiredByKey = normalizeDesired(roleId, role, grants, true);
        List<SysGrant> after = new ArrayList<>();
        for (SysGrant desired : desiredByKey.values()) {
            SysGrant existing = currentByKey.get(grantKey(desired));
            if (existing != null && sameGrant(existing, desired)) {
                // 未变化：不校验、不写库，保留原行
                after.add(existing);
                continue;
            }
            validate(desired);
            roleAppScopeGuard.assertAllowed(role, desired.getAppCode());
            if (existing != null) {
                desired.setId(existing.getId());
                desired.setVersion(incrementVersion(existing.getVersion()));
                grantDao.updateById(desired);
            } else {
                grantDao.insertOrRevive(desired);
            }
            after.add(desired);
        }
        for (SysGrant existing : before) {
            if (desiredByKey.containsKey(grantKey(existing))) {
                continue;
            }
            if (!isAllowGrant(existing)) {
                // DENY 原样保留，不由替换式入口解除封禁
                after.add(existing);
                continue;
            }
            deleteManagedGrant(existing, role);
        }
        long version = versionService.bump();
        writeChange("ROLE", roleId, before, after, reason, version, role.getTenantCode());
        invalidationService.invalidateAfterCommit();
    }

    /**
     * 角色权限弹窗专用：差量替换角色「可管理」的 ALLOW 授权。
     * <p>
     * 安全语义：
     * <ul>
     *   <li>拒绝 DENY、通配资源、通配动作入参；</li>
     *   <li>DENY、通配授权、时间窗/非 ACTIVE、调用方不可转授的行由服务端原样保留，
     *       不参与增删改（前端不回传也不会丢）；</li>
     *   <li>未变化行跳过资源存在性/动作登记/应用范围/委派上限校验；</li>
     *   <li>并发修改通过服务端计算的 {@code revision} 检测，不一致返回 409。</li>
     * </ul>
     */
    @Transactional(rollbackFor = Exception.class)
    public RoleAllowResult replaceRoleAllowGrants(String roleId, List<SysGrant> grants,
                                                  String reason, String expectedRevision) {
        return applyRoleAllowGrants(roleId, grants, reason, expectedRevision, false);
    }

    /**
     * 与落库同源的 dry-run 预演：不写库、不递增版本、不留痕。
     */
    public RoleAllowResult previewRoleAllowGrants(String roleId, List<SysGrant> grants,
                                                  String expectedRevision) {
        return applyRoleAllowGrants(roleId, grants, null, expectedRevision, true);
    }

    private RoleAllowResult applyRoleAllowGrants(String roleId, List<SysGrant> grants, String reason,
                                                 String expectedRevision, boolean dryRun) {
        Role role = requireRole(roleId);
        assertCanManage(role.getTenantCode());

        List<SysGrant> current = grantDao.queryByRole(roleId);
        String revision = revisionOf(current);
        if (StringUtils.isNotBlank(expectedRevision) && !expectedRevision.equals(revision)) {
            throw new NwaySystemException(409, "权限已被他人修改，请刷新后重试");
        }

        Map<String, SysGrant> desiredByKey = normalizeDesired(roleId, role, grants, false);

        List<SysGrant> beforeAllow = new ArrayList<>();
        List<SysGrant> manageable = new ArrayList<>();
        List<SysGrant> preserved = new ArrayList<>();
        for (SysGrant row : current) {
            if (!isAllowGrant(row)) {
                continue;
            }
            beforeAllow.add(row);
            if (isProtected(row) || !delegationGuard.canDelegate(row)) {
                preserved.add(row);
            } else {
                manageable.add(row);
            }
        }
        Set<String> preservedKeys = preserved.stream().map(GrantCommandService::grantKey)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<String, SysGrant> manageableByKey = new LinkedHashMap<>();
        for (SysGrant row : manageable) {
            manageableByKey.put(grantKey(row), row);
        }

        List<SysGrant> inserted = new ArrayList<>();
        List<SysGrant> updated = new ArrayList<>();
        List<SysGrant> deleted = new ArrayList<>();
        Map<String, SysGrant> resultByKey = new LinkedHashMap<>();
        for (SysGrant row : preserved) {
            resultByKey.put(grantKey(row), row);
        }
        for (SysGrant want : desiredByKey.values()) {
            if (preservedKeys.contains(grantKey(want))) {
                // 受保护/不可转授的同键授权由服务端保留，忽略前端改动
                continue;
            }
            SysGrant have = manageableByKey.get(grantKey(want));
            if (have != null && sameGrant(have, want)) {
                resultByKey.put(grantKey(have), have);
                continue;
            }
            validate(want);
            roleAppScopeGuard.assertAllowed(role, want.getAppCode());
            if (have == null) {
                want.setVersion(1L);
                inserted.add(want);
                resultByKey.put(grantKey(want), want);
            } else {
                want.setId(have.getId());
                want.setVersion(incrementVersion(have.getVersion()));
                updated.add(want);
                resultByKey.put(grantKey(want), want);
            }
        }
        for (SysGrant have : manageable) {
            if (!desiredByKey.containsKey(grantKey(have))) {
                deleted.add(have);
            }
        }

        List<SysGrant> afterAllow = new ArrayList<>(resultByKey.values());
        List<String> affected = previewService.affectedUsers("ROLE", roleId);
        RoleAllowResult result = new RoleAllowResult(revision, affected.size(),
                affected.stream().limit(10).toList(), inserted.size(), updated.size(), deleted.size(),
                preserved.stream().map(GrantCommandService::resourceKey).toList(),
                diffOf(beforeAllow, afterAllow));
        if (dryRun) {
            return result;
        }

        inserted.forEach(grantDao::insertOrRevive);
        updated.forEach(grantDao::updateById);
        deleted.forEach(row -> deleteManagedGrant(row, role));
        long version = versionService.bump();
        // 快照只记录 ALLOW：本入口不触碰 DENY
        writeChange("ROLE", roleId, beforeAllow, afterAllow, reason, version, role.getTenantCode());
        invalidationService.invalidateAfterCommit();
        return result;
    }

    /**
     * 替换式保存某资源的全部授权（AI 接口权限抽屉）。
     * <p>
     * 租户私有资源只替换该租户的授权；平台/共享资源（含 {@code ai:*}）只有平台级管理员可写，
     * 且替换式删除是全局的。
     */
    @Transactional(rollbackFor = Exception.class)
    public void replaceResourceGrants(String appCode, String resourceCode,
                                      List<SysGrant> grants, String reason) {
        if (StringUtils.isBlank(appCode) || StringUtils.isBlank(resourceCode)) {
            throw new NwaySystemException("应用标识与资源标识不能为空");
        }
        String tenantFilter = assertCanManageResourceGrants(appCode, resourceCode);
        List<SysGrant> before = tenantFilter == null
                ? grantDao.queryByResource(appCode, resourceCode)
                : grantDao.queryByResourceInTenant(appCode, resourceCode, tenantFilter);
        // 先全部校验，再替换（委派上限依赖调用方当前权限，不能先删）
        List<SysGrant> after = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        if (!CollectionUtils.isEmpty(grants)) {
            for (SysGrant grant : grants) {
                grant.setId(null);
                grant.setAppCode(appCode);
                grant.setResourceCode(resourceCode);
                grant.setVersion(1L);
                grant.setIsDeleted(Boolean.FALSE);
                validate(grant);
                grant.setTenantCode(resolveSubjectTenant(grant.getSubjectType(), grant.getSubjectId()));
                if (tenantFilter != null && !tenantFilter.equals(grant.getTenantCode())) {
                    throw new NwaySystemException(403, "不能操作其他租户的授权");
                }
                assertCanManage(grant.getTenantCode());
                normalize(grant);
                if (!keys.add(grantKey(grant))) {
                    throw new NwaySystemException("存在重复授权项：" + appCode + ':' + resourceCode
                            + "(" + grant.getSubjectType() + ":" + grant.getSubjectId()
                            + "/" + grant.getEffect() + ")");
                }
                after.add(grant);
            }
        }
        if (tenantFilter == null) {
            grantDao.deleteByResource(appCode, resourceCode);
        } else {
            grantDao.deleteByResourceInTenant(appCode, resourceCode, tenantFilter);
        }
        after.forEach(grantDao::insertOrRevive);
        long version = versionService.bump();
        writeChange("RESOURCE", resourceCode, before, after, reason, version, null);
        invalidationService.invalidateAfterCommit();
    }

    /**
     * 撤销某资源的全部授权（接口删除时调用）。
     */
    @Transactional(rollbackFor = Exception.class)
    public int revokeResourceGrants(String appCode, String resourceCode, String reason) {
        if (StringUtils.isBlank(appCode) || StringUtils.isBlank(resourceCode)) {
            return 0;
        }
        String tenantFilter = assertCanManageResourceGrants(appCode, resourceCode);
        List<SysGrant> before = tenantFilter == null
                ? grantDao.queryByResource(appCode, resourceCode)
                : grantDao.queryByResourceInTenant(appCode, resourceCode, tenantFilter);
        if (before.isEmpty()) {
            return 0;
        }
        if (tenantFilter == null) {
            grantDao.deleteByResource(appCode, resourceCode);
        } else {
            grantDao.deleteByResourceInTenant(appCode, resourceCode, tenantFilter);
        }
        long version = versionService.bump();
        writeChange("RESOURCE", resourceCode, before, null, reason, version, null);
        invalidationService.invalidateAfterCommit();
        return before.size();
    }

    /**
     * 接口编码变更时迁移授权：把旧资源的授权搬到新资源。
     * <p>
     * 同一主体/效果在新资源上已存在时合并动作（并集），避免改名导致授权静默丢失。
     */
    @Transactional(rollbackFor = Exception.class)
    public void migrateResourceCode(String appCode, String oldResourceCode,
                                    String newResourceCode, String reason) {
        if (StringUtils.isBlank(oldResourceCode) || StringUtils.isBlank(newResourceCode)
                || oldResourceCode.equals(newResourceCode)) {
            return;
        }
        String tenantFilter = assertCanManageResourceGrants(appCode, oldResourceCode);
        List<SysGrant> before = tenantFilter == null
                ? grantDao.queryByResource(appCode, oldResourceCode)
                : grantDao.queryByResourceInTenant(appCode, oldResourceCode, tenantFilter);
        if (before.isEmpty()) {
            return;
        }
        List<SysGrant> after = new ArrayList<>();
        for (SysGrant old : before) {
            SysGrant target = grantDao.findByKey(old.getSubjectType(), old.getSubjectId(),
                    appCode, newResourceCode, old.getEffect());
            if (target == null) {
                old.setResourceCode(newResourceCode);
                old.setVersion((old.getVersion() == null ? 0 : old.getVersion()) + 1);
                grantDao.updateById(old);
                after.add(old);
                continue;
            }
            Set<String> actions = new LinkedHashSet<>(parseActions(target.getActions()));
            actions.addAll(parseActions(old.getActions()));
            target.setActions(JSON.toJSONString(actions));
            target.setVersion((target.getVersion() == null ? 0 : target.getVersion()) + 1);
            grantDao.updateById(target);
            grantDao.deleteById(old.getId());
            after.add(target);
        }
        long version = versionService.bump();
        writeChange("RESOURCE", oldResourceCode, before, after, reason, version, null);
        invalidationService.invalidateAfterCommit();
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(String id, String reason) {
        SysGrant before = grantDao.getById(id);
        if (before == null) {
            return;
        }
        assertCanManage(before.getTenantCode());
        if (!before.isAllow() && !TenantUtil.isSuperAdmin()) {
            throw new NwaySystemException(403, "DENY 授权仅超级管理员可操作");
        }
        grantDao.deleteById(id);
        long version = versionService.bump();
        writeChange(before.getSubjectType(), before.getSubjectId(), before, null, reason, version,
                before.getTenantCode());
        invalidationService.invalidateAfterCommit();
    }

    /**
     * 回滚某次授权变更：按 before 快照精确恢复；before 为空时只撤销本次创建的授权。
     * <p>
     * 禁止按主体无差别清空（P0-01）：空快照回滚必须基于 afterJson 中的 ID/唯一键精确删除，
     * 且严格校验目标租户归属。资源级变更不支持回滚。
     */
    @Transactional(rollbackFor = Exception.class)
    public void rollback(String changeId, String reason) {
        SysGrantChange change = grantDao.getChange(changeId);
        if (change == null) {
            throw new NwaySystemException("变更记录不存在：" + changeId);
        }
        if ("RESOURCE".equals(change.getTargetType())) {
            throw new NwaySystemException("资源级变更不支持回滚，请使用资源授权替换接口");
        }
        String targetTenant = StringUtils.defaultIfBlank(change.getTargetTenantCode(),
                targetScopeGuard.resolveSubjectTenant(change.getTargetType(), change.getTargetId()));
        if (StringUtils.isBlank(targetTenant)) {
            throw new NwaySystemException(404, "无法确定目标租户");
        }
        TenantUtil.assertAdminCanManageTenant(targetTenant);

        String before = change.getBeforeJson();
        String after = change.getAfterJson();
        String rollbackReason = "rollback:" + (reason == null ? "" : reason);
        if (StringUtils.isBlank(before) && StringUtils.isBlank(after)) {
            throw new NwaySystemException("该变更没有可回滚快照");
        }
        if (StringUtils.isBlank(before)) {
            revertCreatedGrants(change, targetTenant, rollbackReason);
            return;
        }
        if (before.trim().startsWith("[")) {
            if (!"ROLE".equals(change.getTargetType())) {
                throw new NwaySystemException("仅支持回滚角色级批量变更：" + changeId);
            }
            List<SysGrant> grants = JSON.parseArray(before, SysGrant.class);
            replaceRoleGrants(change.getTargetId(), grants, rollbackReason);
            return;
        }
        restoreSnapshot(JSON.parseObject(before, SysGrant.class), targetTenant, rollbackReason);
    }

    /**
     * 只撤销本次变更创建的授权：按快照 ID 定位，仍存在且唯一键/租户匹配才删除。
     */
    private void revertCreatedGrants(SysGrantChange change, String targetTenant, String reason) {
        List<SysGrant> created = parseSnapshot(change.getAfterJson());
        for (SysGrant snapshot : created) {
            if (StringUtils.isBlank(snapshot.getId())) {
                continue;
            }
            SysGrant current = grantDao.getById(snapshot.getId());
            if (current == null || !targetTenant.equals(current.getTenantCode())) {
                continue;
            }
            if (!sameGrantKey(current, snapshot)) {
                continue;
            }
            grantDao.deleteById(current.getId());
        }
        long version = versionService.bump();
        writeChange(change.getTargetType(), change.getTargetId(), null, null, reason, version, targetTenant);
        invalidationService.invalidateAfterCommit();
    }

    /**
     * 恢复单条快照：原 ID 行仍匹配时更新，否则清空 ID 重新创建，避免覆盖后来被复用的行。
     */
    private void restoreSnapshot(SysGrant snapshot, String targetTenant, String reason) {
        if (snapshot == null) {
            throw new NwaySystemException("变更快照格式非法");
        }
        if (StringUtils.isNotBlank(snapshot.getId())) {
            SysGrant current = grantDao.getById(snapshot.getId());
            if (current != null && targetTenant.equals(current.getTenantCode())
                    && sameGrantKey(current, snapshot)) {
                save(snapshot, reason);
                return;
            }
            snapshot.setId(null);
            snapshot.setVersion(null);
        }
        save(snapshot, reason);
    }

    /**
     * 批量授权：对多个主体应用同一资源动作/范围。
     * <p>
     * 逐条写入（每条独立留痕）；整体在同一事务内，失败全部回滚。
     */
    @Transactional(rollbackFor = Exception.class)
    public int batch(String subjectType, List<String> subjectIds, SysGrant template, String reason) {
        if (CollectionUtils.isEmpty(subjectIds)) {
            return 0;
        }
        int count = 0;
        for (String subjectId : subjectIds) {
            SysGrant grant = new SysGrant();
            grant.setSubjectType(subjectType);
            grant.setSubjectId(subjectId);
            grant.setAppCode(template.getAppCode());
            grant.setResourceCode(template.getResourceCode());
            grant.setActions(template.getActions());
            grant.setEffect(template.getEffect());
            grant.setDataScope(template.getDataScope());
            grant.setScopeDeptIds(template.getScopeDeptIds());
            grant.setEffectiveFrom(template.getEffectiveFrom());
            grant.setExpireAt(template.getExpireAt());
            grant.setStatus(template.getStatus());
            save(grant, reason);
            count++;
        }
        return count;
    }

    // ====== 替换式写入辅助 ======

    private Role requireRole(String roleId) {
        if (StringUtils.isBlank(roleId)) {
            throw new NwaySystemException("角色id不能为空");
        }
        Role role = roleDao.queryById(roleId);
        if (role == null) {
            throw new NwaySystemException("角色不存在");
        }
        return role;
    }

    /**
     * 入参归一：主体/租户由服务端强制，前端传值一律忽略。
     *
     * @param allowDeny false=弹窗入口，拒绝 DENY 与通配入参
     */
    private Map<String, SysGrant> normalizeDesired(String roleId, Role role, List<SysGrant> grants,
                                                   boolean allowDeny) {
        Map<String, SysGrant> desiredByKey = new LinkedHashMap<>();
        if (CollectionUtils.isEmpty(grants)) {
            return desiredByKey;
        }
        for (SysGrant grant : grants) {
            if (grant == null) {
                continue;
            }
            String effect = StringUtils.defaultIfBlank(grant.getEffect(), SysGrant.EFFECT_ALLOW)
                    .toUpperCase(Locale.ROOT);
            if (!SysGrant.EFFECT_ALLOW.equals(effect)) {
                if (!allowDeny) {
                    throw new NwaySystemException(403, "该入口不允许写入 DENY 授权");
                }
                if (!SysGrant.EFFECT_DENY.equals(effect)) {
                    throw new NwaySystemException("不支持的授权效果：" + effect);
                }
            }
            grant.setEffect(effect);
            grant.setId(null);
            grant.setSubjectType("ROLE");
            grant.setSubjectId(roleId);
            grant.setTenantCode(role.getTenantCode());
            grant.setVersion(1L);
            grant.setIsDeleted(Boolean.FALSE);
            normalize(grant);
            if (!allowDeny) {
                // 归一后再判定：空白动作会被 normalize 补成 ["*"]，不能漏过通配检查
                if (WILDCARD_RESOURCE.equals(grant.getResourceCode())
                        || parseActionsLenient(grant.getActions()).contains(WILDCARD_ACTION)) {
                    throw new NwaySystemException(403, "通配授权仅超级管理员可在授权工作台维护");
                }
            }
            if (desiredByKey.putIfAbsent(grantKey(grant), grant) != null) {
                throw new NwaySystemException("存在重复授权项：" + grant.getAppCode() + ':'
                        + grant.getResourceCode() + "(" + effect + ")");
            }
        }
        return desiredByKey;
    }

    /**
     * 受保护授权：DENY、通配资源/动作、时间窗、非 ACTIVE。
     * 这些行不进入弹窗编辑面板，服务端原样保留。
     */
    private boolean isProtected(SysGrant row) {
        return protectReasonOf(row) != null;
    }

    /**
     * 受保护原因：{@code DENY/WILDCARD_RESOURCE/WILDCARD_ACTION/TIME_WINDOW/INACTIVE}；
     * {@code null} 表示可进入弹窗编辑面板。
     */
    static String protectReasonOf(SysGrant row) {
        if (!isAllowGrant(row)) {
            return "DENY";
        }
        if (WILDCARD_RESOURCE.equals(row.getResourceCode())) {
            return "WILDCARD_RESOURCE";
        }
        if (parseActionsLenient(row.getActions()).contains(WILDCARD_ACTION)) {
            return "WILDCARD_ACTION";
        }
        if (row.getEffectiveFrom() != null || row.getExpireAt() != null) {
            return "TIME_WINDOW";
        }
        if (!SysGrant.STATUS_ACTIVE.equals(normalizeStatus(row.getStatus()))) {
            return "INACTIVE";
        }
        return null;
    }

    private static boolean isAllowGrant(SysGrant grant) {
        return SysGrant.EFFECT_ALLOW.equals(normalizeEffect(grant.getEffect()));
    }

    /** 是否与库中行完全一致（动作/范围/部门/时间窗/状态），一致则跳过校验与写库。 */
    private static boolean sameGrant(SysGrant current, SysGrant desired) {
        return StringUtils.equals(normalizeEffect(current.getEffect()), normalizeEffect(desired.getEffect()))
                && StringUtils.equals(normalizeStatus(current.getStatus()), normalizeStatus(desired.getStatus()))
                && StringUtils.equals(normalizeScope(current.getDataScope()), normalizeScope(desired.getDataScope()))
                && actionSet(current.getActions()).equals(actionSet(desired.getActions()))
                && actionSet(current.getScopeDeptIds()).equals(actionSet(desired.getScopeDeptIds()))
                && java.util.Objects.equals(current.getEffectiveFrom(), desired.getEffectiveFrom())
                && java.util.Objects.equals(current.getExpireAt(), desired.getExpireAt());
    }

    private void deleteManagedGrant(SysGrant expected, Role role) {
        SysGrant current = grantDao.getById(expected.getId());
        if (current == null) {
            return;
        }
        // 并发下避免删错行：唯一键、租户、效果都必须仍与预期一致
        if (!StringUtils.equals(current.getTenantCode(), role.getTenantCode())
                || !sameGrantKey(current, expected) || !isAllowGrant(current)) {
            return;
        }
        grantDao.deleteById(current.getId());
    }

    private static long incrementVersion(Long version) {
        return (version == null ? 0L : version) + 1;
    }

    private static String resourceKey(SysGrant grant) {
        return grant.getAppCode() + ":" + grant.getResourceCode();
    }

    /**
     * 角色 ALLOW 授权稳定哈希：服务端计算、服务端校验，避免前后端算法漂移。
     * <p>
     * 覆盖全部授权行（含 DENY），他人修改封禁同样触发并发冲突。
     */
    static String revisionOf(List<SysGrant> grants) {
        String payload = grants.stream()
                .map(g -> String.join("|",
                        StringUtils.defaultString(g.getId()),
                        StringUtils.defaultString(g.getAppCode()),
                        StringUtils.defaultString(g.getResourceCode()),
                        normalizeEffect(g.getEffect()),
                        String.join(",", actionSet(g.getActions())),
                        normalizeScope(g.getDataScope()),
                        String.join(",", actionSet(g.getScopeDeptIds())),
                        g.getEffectiveFrom() == null ? "" : g.getEffectiveFrom().toString(),
                        g.getExpireAt() == null ? "" : g.getExpireAt().toString(),
                        normalizeStatus(g.getStatus()),
                        g.getVersion() == null ? "" : g.getVersion().toString()))
                .sorted()
                .collect(Collectors.joining("\n"));
        return sha256(payload);
    }

    private static String sha256(String payload) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static java.util.Set<String> actionSet(String json) {
        if (StringUtils.isBlank(json)) {
            return java.util.Set.of();
        }
        try {
            List<String> list = JSON.parseArray(json, String.class);
            if (list == null) {
                return java.util.Set.of();
            }
            return list.stream().filter(StringUtils::isNotBlank)
                    .collect(Collectors.toCollection(java.util.TreeSet::new));
        } catch (RuntimeException e) {
            // 脏数据按原值参与比较，保证不因历史坏行阻断整体保存
            return java.util.Set.of(json);
        }
    }

    private static List<String> parseActionsLenient(String json) {
        if (StringUtils.isBlank(json)) {
            return List.of();
        }
        try {
            List<String> list = JSON.parseArray(json, String.class);
            return list == null ? List.of() : list;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static String normalizeEffect(String effect) {
        return StringUtils.defaultIfBlank(effect, SysGrant.EFFECT_ALLOW).toUpperCase(Locale.ROOT);
    }

    private static String normalizeStatus(String status) {
        return StringUtils.defaultIfBlank(status, SysGrant.STATUS_ACTIVE).toUpperCase(Locale.ROOT);
    }

    private static String normalizeScope(String scope) {
        return StringUtils.defaultIfBlank(scope, SysGrant.SCOPE_SELF).toUpperCase(Locale.ROOT);
    }

    private static List<RoleAllowDiff> diffOf(List<SysGrant> before, List<SysGrant> after) {
        Map<String, java.util.Set<String>> beforeActions = actionsByResource(before);
        Map<String, java.util.Set<String>> afterActions = actionsByResource(after);
        Map<String, String> beforeScopes = scopesByResource(before);
        Map<String, String> afterScopes = scopesByResource(after);
        java.util.Set<String> keys = new java.util.TreeSet<>();
        keys.addAll(beforeActions.keySet());
        keys.addAll(afterActions.keySet());
        List<RoleAllowDiff> diffs = new ArrayList<>();
        for (String key : keys) {
            java.util.Set<String> added = new java.util.TreeSet<>(afterActions.getOrDefault(key, java.util.Set.of()));
            added.removeAll(beforeActions.getOrDefault(key, java.util.Set.of()));
            java.util.Set<String> removed = new java.util.TreeSet<>(beforeActions.getOrDefault(key, java.util.Set.of()));
            removed.removeAll(afterActions.getOrDefault(key, java.util.Set.of()));
            boolean scopeChanged = !StringUtils.equals(beforeScopes.get(key), afterScopes.get(key));
            if (added.isEmpty() && removed.isEmpty() && !scopeChanged) {
                continue;
            }
            String[] parts = key.split(":", 2);
            String changeType = beforeActions.containsKey(key)
                    ? (afterActions.containsKey(key) ? "UPDATE" : "DELETE") : "INSERT";
            diffs.add(new RoleAllowDiff(parts[0], parts.length > 1 ? parts[1] : "", List.copyOf(added),
                    List.copyOf(removed), scopeChanged, changeType));
        }
        return diffs;
    }

    private static Map<String, java.util.Set<String>> actionsByResource(List<SysGrant> grants) {
        Map<String, java.util.Set<String>> result = new LinkedHashMap<>();
        for (SysGrant grant : grants) {
            result.computeIfAbsent(resourceKey(grant), k -> new java.util.TreeSet<>())
                    .addAll(actionSet(grant.getActions()));
        }
        return result;
    }

    private static Map<String, String> scopesByResource(List<SysGrant> grants) {
        Map<String, String> result = new LinkedHashMap<>();
        for (SysGrant grant : grants) {
            result.put(resourceKey(grant), normalizeScope(grant.getDataScope()));
        }
        return result;
    }

    /** 弹窗保存/预演结果。 */
    public record RoleAllowResult(String revision, int affectedUsers, List<String> sampleUsers,
                                  int inserted, int updated, int deleted,
                                  List<String> preservedResources, List<RoleAllowDiff> diffs) {
    }

    /** 单资源差异；{@code changeType=INSERT/UPDATE/DELETE}。 */
    public record RoleAllowDiff(String appCode, String resourceCode, List<String> added,
                                List<String> removed, boolean dataScopeChanged, String changeType) {
    }

    // ====== 校验与归一 ======

    private void validate(SysGrant grant) {
        if (grant == null || StringUtils.isBlank(grant.getSubjectType())) {
            throw new NwaySystemException("主体类型不能为空");
        }
        grant.setSubjectType(grant.getSubjectType().toUpperCase(Locale.ROOT));
        if (!SUBJECT_TYPES.contains(grant.getSubjectType())) {
            throw new NwaySystemException("不支持的主体类型：" + grant.getSubjectType());
        }
        if (StringUtils.isBlank(grant.getSubjectId())) {
            throw new NwaySystemException("主体id不能为空");
        }
        if (StringUtils.isBlank(grant.getAppCode())) {
            throw new NwaySystemException("应用标识不能为空");
        }
        if (StringUtils.isBlank(grant.getResourceCode())) {
            throw new NwaySystemException("资源标识不能为空");
        }
        String effect = StringUtils.defaultIfBlank(grant.getEffect(), SysGrant.EFFECT_ALLOW)
                .toUpperCase(Locale.ROOT);
        if (!EFFECTS.contains(effect)) {
            throw new NwaySystemException("不支持的授权效果：" + effect);
        }
        grant.setEffect(effect);
        String scope = StringUtils.defaultIfBlank(grant.getDataScope(), SysGrant.SCOPE_SELF)
                .toUpperCase(Locale.ROOT);
        if (!SCOPES.contains(scope)) {
            throw new NwaySystemException("不支持的数据范围：" + scope);
        }
        grant.setDataScope(scope);
        List<String> actions = parseActions(grant.getActions());
        if (actions.isEmpty()) {
            throw new NwaySystemException("动作不能为空（全部动作请显式写 [\"*\"]）");
        }
        if (!WILDCARD_RESOURCE.equals(grant.getResourceCode())) {
            SysResource resource = resourceDao.getByAppAndCode(grant.getAppCode(), grant.getResourceCode());
            if (resource == null) {
                // 与 PolicyService 对齐：菜单 PAGE 也是合法资源登记方式（子应用自注册菜单可能尚未登记资源目录）
                boolean menuRegistered = TenantUtil.callAsSystem(
                        () -> menuDao.existsPageResource(grant.getAppCode(), grant.getResourceCode()));
                if (!menuRegistered) {
                    throw new NwaySystemException("资源不存在：" + grant.getAppCode() + ":"
                            + grant.getResourceCode() + "，请先在菜单管理或资源登记台登记");
                }
                // 菜单资源没有动作目录，无法校验动作登记，保持与旧策略入口一致的兼容行为
            } else {
                assertActionsRegistered(resource, actions);
            }
        }
        // 授权上限：非超管只能转授自己拥有的动作与数据范围，不能写 * 资源/动作/DENY
        delegationGuard.assertCanDelegate(grant);
        // 只告警不阻断：写类动作缺少 read 时提醒（避免“能改不能看”的误配）
        actionAdvisor.warnIfWriteWithoutRead(grant.getAppCode(), grant.getResourceCode(), grant.getActions());
    }

    /**
     * 动作必须已在资源动作目录登记（资源尚未登记任何动作时放行，兼容历史菜单资源）。
     */
    private void assertActionsRegistered(SysResource resource, List<String> actions) {
        List<SysResourceAction> registered = resourceDao.listActions(resource.getId());
        if (CollectionUtils.isEmpty(registered)) {
            return;
        }
        Set<String> allowed = new LinkedHashSet<>();
        for (SysResourceAction action : registered) {
            allowed.add(action.getAction());
        }
        for (String action : actions) {
            if (!WILDCARD_ACTION.equals(action) && !allowed.contains(action)) {
                throw new NwaySystemException("动作未登记：" + resource.getAppCode() + ":"
                        + resource.getResourceCode() + ":" + action);
            }
        }
    }

    private void normalize(SysGrant grant) {
        String actions = grant.getActions();
        if (StringUtils.isBlank(actions)) {
            actions = "[\"*\"]";
        }
        grant.setActions(actions);
        grant.setStatus(StringUtils.defaultIfBlank(grant.getStatus(), SysGrant.STATUS_ACTIVE)
                .toUpperCase(Locale.ROOT));
        if (SysGrant.SCOPE_DEPT_LIST.equals(grant.getDataScope())) {
            if (parseActions(grant.getScopeDeptIds()).isEmpty()) {
                throw new NwaySystemException("DEPT_LIST 范围必须提供部门编码列表");
            }
        } else {
            grant.setScopeDeptIds(null);
        }
        if (grant.getEffectiveFrom() != null && grant.getExpireAt() != null
                && !grant.getEffectiveFrom().isBefore(grant.getExpireAt())) {
            throw new NwaySystemException("生效时间必须早于失效时间");
        }
    }

    /** 唯一键（与 uidx_grant_subject_resource 对齐），用于去重与墓碑行定位。 */
    private static String grantKey(SysGrant grant) {
        return grant.getSubjectType() + '\u0000' + grant.getSubjectId() + '\u0000'
                + grant.getAppCode() + '\u0000' + grant.getResourceCode() + '\u0000' + grant.getEffect();
    }

    /** 快照与当前行是否为同一授权（唯一键一致）。 */
    private static boolean sameGrantKey(SysGrant current, SysGrant snapshot) {
        return current != null && snapshot != null
                && StringUtils.equals(current.getSubjectType(), snapshot.getSubjectType())
                && StringUtils.equals(current.getSubjectId(), snapshot.getSubjectId())
                && StringUtils.equals(current.getAppCode(), snapshot.getAppCode())
                && StringUtils.equals(current.getResourceCode(), snapshot.getResourceCode())
                && StringUtils.equals(current.getEffect(), snapshot.getEffect());
    }

    private List<String> parseActions(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> list = JSON.parseArray(json, String.class);
            return list == null ? List.of() : list;
        } catch (RuntimeException e) {
            throw new NwaySystemException("动作必须是 JSON 字符串数组：" + json);
        }
    }

    private List<SysGrant> parseSnapshot(String json) {
        if (StringUtils.isBlank(json)) {
            return List.of();
        }
        try {
            if (json.trim().startsWith("[")) {
                List<SysGrant> list = JSON.parseArray(json, SysGrant.class);
                return list == null ? List.of() : list;
            }
            SysGrant single = JSON.parseObject(json, SysGrant.class);
            return single == null ? List.of() : List.of(single);
        } catch (RuntimeException e) {
            throw new NwaySystemException("变更快照格式非法：" + e.getMessage());
        }
    }

    private String resolveSubjectTenant(String subjectType, String subjectId) {
        String tenant = switch (subjectType) {
            case "ROLE" -> {
                Role role = roleDao.queryById(subjectId);
                if (role == null) {
                    throw new NwaySystemException("角色不存在：" + subjectId);
                }
                yield role.getTenantCode();
            }
            case "USER" -> {
                User user = userDao.getByEmployeeId(subjectId);
                if (user == null) {
                    throw new NwaySystemException("用户不存在：" + subjectId);
                }
                yield user.getTenantCode();
            }
            case "POSITION" -> {
                SysPosition position = positionDao.queryById(subjectId);
                if (position == null) {
                    throw new NwaySystemException("岗位不存在：" + subjectId);
                }
                yield position.getTenantCode();
            }
            case "APP" -> TenantUtil.PUBLIC_TENANT_CODE;
            default -> throw new NwaySystemException("不支持的主体类型：" + subjectType);
        };
        if (StringUtils.isBlank(tenant)) {
            throw new NwaySystemException("主体缺少租户归属：" + subjectType + ":" + subjectId);
        }
        return tenant;
    }

    private void assertCanManage(String tenantCode) {
        if (tenantCode == null) {
            throw new NwaySystemException("无法确定授权租户");
        }
        TenantUtil.assertAdminCanManageTenant(tenantCode);
    }

    /**
     * 资源归属守卫：租户私有资源只允许归属租户管理员写（并按租户删除）；
     * 平台/共享资源（含 {@code ai:*}）只有平台级管理员可写。
     *
     * @return 需要收敛的授权租户；null 表示全局（平台/共享资源）
     */
    private String assertCanManageResourceGrants(String appCode, String resourceCode) {
        if (TenantUtil.isSuperAdmin()) {
            return null;
        }
        SysResource resource = resourceDao.getByAppAndCode(appCode, resourceCode);
        if (resource == null) {
            throw new NwaySystemException("资源不存在：" + appCode + ":" + resourceCode);
        }
        if (SysResource.SCOPE_TENANT.equals(resource.getTenantScope())) {
            TenantUtil.assertAdminCanManageTenant(resource.getOwnerTenantCode());
            return resource.getOwnerTenantCode();
        }
        // PLATFORM / SHARED（含 ai:*）只有平台级管理员可写
        if (!TenantUtil.isAdmin()
                || !TenantUtil.currentAdminTenantCodes().contains(TenantUtil.PUBLIC_TENANT_CODE)) {
            throw new NwaySystemException(403, "全局资源授权仅平台管理员可操作");
        }
        return null;
    }

    private void writeChange(String targetType, String targetId, Object before, Object after,
                             String reason, long version, String targetTenantCode) {
        SysGrantChange change = new SysGrantChange();
        change.setActorId(LoginUserContext.current() != null
                ? LoginUserContext.current().getEmployeeId() : TenantUtil.SYSTEM_EMPLOYEE_ID);
        change.setActorTenant(TenantUtil.currentTenantCode());
        change.setReason(reason);
        change.setTargetType(targetType);
        change.setTargetId(targetId);
        change.setTargetTenantCode(targetTenantCode);
        change.setBeforeJson(before == null ? null : JSON.toJSONString(before));
        change.setAfterJson(after == null ? null : JSON.toJSONString(after));
        change.setAuthzVersion(version);
        change.setRequestId(org.slf4j.MDC.get("traceId"));
        change.setCreateTime(LocalDateTime.now());
        grantDao.insertChange(change);
    }
}
