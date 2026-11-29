package com.nway.system.authorization.service.policy;

import com.alibaba.fastjson2.JSON;
import com.nway.system.authorization.service.grant.AuthzVersionService;
import com.nway.system.authorization.service.grant.GrantActionAdvisor;
import com.nway.system.authorization.service.grant.GrantCacheService;
import com.nway.system.authorization.domain.MergedPolicy;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.portal.dao.AppDao;
import com.nway.system.portal.entity.App;
import com.nway.system.portal.dao.MenuDao;
import com.nway.system.authorization.dao.PermissionPolicyDao;
import com.nway.system.authorization.dao.ResourceDao;
import com.nway.system.authorization.entity.PermissionPolicy;
import com.nway.system.identity.dao.SysUserPositionDao;
import com.nway.system.identity.entity.SysUserPosition;
import com.nway.system.identity.dao.RoleDao;
import com.nway.system.identity.dao.UserRoleDao;
import com.nway.system.identity.entity.Role;
import com.nway.system.identity.entity.UserRole;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 统一权限策略服务。
 * <p>
 * 负责策略的加载与合并，以及授权写入后的一致性失效。
 * 策略缓存已收敛为唯一的 {@link GrantCacheService}，本服务不再持有任何二级缓存。
 */
@Slf4j
@Service
public class PolicyService {

    /**
     * 开放平台应用主体的资源归属：平台内置应用。
     * <p>
     * 开放接口（{@code /open/**}）的资源都属于平台自身模块，故 APP 策略行的 {@code app_code}
     * 固定为平台内置应用；{@code subject_id} 才是被授权的开放平台应用编码。
     * <p>
     * 取值必须与 {@code ApiResourceRegistry.PLATFORM_APP_CODE} 一致；此处独立声明是为了
     * 保持 biz 层不依赖 web 层（分层约定 biz → dal → web）。
     */
    public static final String PLATFORM_APP_CODE = "nway-system";

    /** 平台级跨应用角色标识：持有该 app_code 的角色不受"策略应用范围"约束 */
    private static final String WILDCARD_APP_CODE = "*";

    /** 资源通配符：表示该应用全部资源（不参与资源存在性校验） */
    private static final String WILDCARD_RESOURCE_CODE = "*";

    @Autowired
    private PermissionPolicyDao policyDao;
    @Autowired
    private AppDao appDao;
    @Autowired
    private MenuDao menuDao;
    @Autowired
    private ResourceDao resourceDao;
    @Autowired
    private UserRoleDao userRoleDao;
    @Autowired
    private RoleDao roleDao;
    @Autowired
    private SysUserPositionDao userPositionDao;
    @Autowired
    private PolicyMerger policyMerger;

    @Autowired
    private AuthzVersionService authzVersionService;

    @Autowired
    private GrantCacheService grantCacheService;

    @Autowired
    private GrantActionAdvisor grantActionAdvisor;

    @Autowired
    private com.nway.system.authorization.service.grant.GrantDelegationGuard grantDelegationGuard;

    // ====== 策略加载 ======

    /**
     * 从数据库加载并合并用户的全部权限策略（无缓存，调用方按需加系统上下文）。
     */
    public Map<String, MergedPolicy> loadFromDb(String employeeId) {
        if (StringUtils.isBlank(employeeId)) {
            return Collections.emptyMap();
        }

        // 1. USER 级策略
        List<PermissionPolicy> userPolicies = policyDao.queryByUser(employeeId);

        // 2. ROLE 级策略
        List<UserRole> userRoles = userRoleDao.queryByUser(List.of(employeeId));
        List<PermissionPolicy> rolePolicies = Collections.emptyList();
        if (!CollectionUtils.isEmpty(userRoles)) {
            List<String> roleIds = userRoles.stream()
                    .map(UserRole::getRoleId).distinct().collect(Collectors.toList());
            rolePolicies = policyDao.queryByRoles(roleIds);
        }

        // 3. POSITION 级策略
        List<SysUserPosition> userPositions = userPositionDao.queryByEmployee(employeeId);
        List<PermissionPolicy> positionPolicies = Collections.emptyList();
        if (!CollectionUtils.isEmpty(userPositions)) {
            List<String> positionIds = userPositions.stream()
                    .map(SysUserPosition::getPositionId).distinct().collect(Collectors.toList());
            positionPolicies = policyDao.queryByPositions(positionIds);
        }

        // 4. 合并
        Map<String, MergedPolicy> merged = policyMerger.merge(userPolicies, rolePolicies, positionPolicies);

        // 5. DENY 扣除（旧读接口/开放策略曾完全忽略 DENY，导致封禁不生效）
        List<PermissionPolicy> denies = new ArrayList<>();
        denies.addAll(policyDao.queryDenyBySubject("USER", employeeId));
        if (!CollectionUtils.isEmpty(userRoles)) {
            List<String> roleIds = userRoles.stream()
                    .map(UserRole::getRoleId).distinct().collect(Collectors.toList());
            denies.addAll(policyDao.queryDenyBySubjects("ROLE", roleIds));
        }
        if (!CollectionUtils.isEmpty(userPositions)) {
            List<String> positionIds = userPositions.stream()
                    .map(SysUserPosition::getPositionId).distinct().collect(Collectors.toList());
            denies.addAll(policyDao.queryDenyBySubjects("POSITION", positionIds));
        }
        applyDenies(merged, denies);
        return merged;
    }

    /**
     * 从合并结果中扣除 DENY：动作通配直接移除资源；否则仅移除对应动作。
     * 资源通配 {@code *} 表示该应用全部资源被拒绝。
     */
    private void applyDenies(Map<String, MergedPolicy> merged, List<PermissionPolicy> denies) {
        if (CollectionUtils.isEmpty(denies) || merged.isEmpty()) {
            return;
        }
        for (PermissionPolicy deny : denies) {
            String appCode = deny.getAppCode();
            String resourceCode = deny.getResourceCode();
            if (StringUtils.isBlank(appCode) || StringUtils.isBlank(resourceCode)) {
                continue;
            }
            List<String> deniedActions = StringUtils.isBlank(deny.getActions())
                    ? List.of("*") : JSON.parseArray(deny.getActions(), String.class);
            if (deniedActions == null) {
                deniedActions = List.of();
            }
            if ("*".equals(resourceCode)) {
                merged.entrySet().removeIf(e -> e.getKey().startsWith(appCode + ":"));
                continue;
            }
            String key = appCode + ":" + resourceCode;
            MergedPolicy policy = merged.get(key);
            if (policy == null) {
                continue;
            }
            if (deniedActions.contains("*")) {
                merged.remove(key);
                continue;
            }
            Set<String> actions = policy.getActions();
            if (actions == null) {
                // null 表示全部动作；无动作清单时无法精确扣除，按拒绝整个资源处理（fail-closed）
                merged.remove(key);
                continue;
            }
            Set<String> remaining = new LinkedHashSet<>(actions);
            remaining.removeAll(deniedActions);
            if (remaining.isEmpty()) {
                merged.remove(key);
            } else {
                policy.setActions(remaining);
            }
        }
    }

    // ====== 策略写入（内部链路：角色复制、低代码菜单授权） ======

    /**
     * 主体作用域：租户 + （仅 ROLE 主体）角色所属应用。
     *
     * @param tenantCode  主体所属租户
     * @param roleAppCode 角色所属应用；非 ROLE 主体或平台级角色为 null（不受应用限制）
     */
    private record SubjectScope(String tenantCode, String roleAppCode) {
    }

    /**
     * 角色策略的应用范围：非平台级角色只能持有「角色所属租户可见」的应用资源策略。
     * <p>
     * 判定以<b>租户</b>为边界，而不是要求角色 app_code 与策略 app_code 完全相同：
     * <ul>
     *   <li>角色常按共享应用（如 wform）建立，而页面菜单发布在租户自己的低代码应用下；
     *       强制同应用会让「新表单上线后无法授权」，只能绕过界面直接调授权接口（C8）；</li>
     *   <li>平台内置应用（default）与共享应用（public）的资源对所有租户可授权，也须放行；</li>
     *   <li>授权运营台的 grants 写入口本就不限制角色 app_code，两处规则需保持一致。</li>
     * </ul>
     * 仍拒绝其他租户的私有应用：这类策略对本租户用户永远不可达，属误配而非跨应用授权。
     * 需要跨全部应用授权时仍可使用平台级角色（{@code app_code='*'}）。
     */
    private void assertRoleAppScope(SubjectScope scope, String appCode) {
        String roleAppCode = scope.roleAppCode();
        if (roleAppCode == null || roleAppCode.equals(appCode)) {
            return;
        }
        // 跨租户查询：应用本体可能记在 default（平台）或 public（共享），不能受调用方租户过滤影响
        App app = TenantUtil.callAsSystem(() -> appDao.getByCode(appCode));
        if (app == null) {
            throw new NwaySystemException("应用不存在：" + appCode);
        }
        boolean visibleToRoleTenant = scope.tenantCode().equals(app.getTenantCode())
                || TenantUtil.PUBLIC_TENANT_CODE.equals(app.getTenantCode())
                || TenantUtil.DEFAULT_TENANT_CODE.equals(app.getTenantCode());
        if (!visibleToRoleTenant) {
            throw new NwaySystemException("应用 " + appCode + " 归属租户 " + app.getTenantCode()
                    + "，不在角色租户 " + scope.tenantCode() + " 的可授权范围内（本租户 / default / public）");
        }
    }

    /**
     * 资源存在性校验：策略的 {@code (app_code, resource_code)} 必须对应一个已登记的资源。
     * <p>
     * 资源有两种合法登记方式，满足其一即可：
     * <ul>
     *   <li>{@code sys_menu} 中的 PAGE 菜单（导航页面权限）；</li>
     *   <li>{@code sys_resource} 资源目录（API / CAPABILITY 等非菜单资源，如 AI 接口
     *       {@code ai:{interfaceCode}}、{@code kql:workItemList}）——这类策略直接参与
     *       决策判定，同样不能是孤儿。</li>
     * </ul>
     * 否则写入的策略永不生效（孤儿策略），表现为"配置成功但无权限"，极难排查；且资源码改名后
     * 存量策略会静默失效，此校验把这类误配挡在写入时。通配符 {@code '*'} 表示该应用全部资源，
     * 不参与校验。
     * <p>
     * 跨租户查询（{@link TenantUtil#callAsSystem}）：资源本体记在 default（平台应用）或
     * public（共享应用），而策略主体在业务租户，不能在调用方租户上下文下判定。
     */
    private void assertResourceExists(String appCode, String resourceCode) {
        if (WILDCARD_RESOURCE_CODE.equals(resourceCode)) {
            return;
        }
        boolean exists = TenantUtil.callAsSystem(() -> menuDao.existsPageResource(appCode, resourceCode)
                || resourceDao.exists(appCode, resourceCode));
        if (!exists) {
            throw new NwaySystemException("资源不存在：" + appCode + ":" + resourceCode
                    + "，请先在菜单管理或资源登记台登记（或使用通配符 '*'）");
        }
    }

    /**
     * 批量保存角色的策略（替换式：清空该角色旧策略后写入新策略）
     */
    @Transactional(rollbackFor = Exception.class)
    public void saveRolePolicies(String roleId, List<PermissionPolicy> policies) {
        Role role = roleDao.queryById(roleId);
        if (role == null) {
            throw new NwaySystemException("角色不存在");
        }
        TenantUtil.assertAdminCanManageTenant(role.getTenantCode());

        // 只清空该角色旧 ALLOW 策略，保留 DENY（旧入口不得绕过封禁）
        policyDao.deleteAllowByRole(roleId);

        // 写入新策略
        if (!CollectionUtils.isEmpty(policies)) {
            SubjectScope scope = new SubjectScope(role.getTenantCode(),
                    WILDCARD_APP_CODE.equals(role.getAppCode()) ? null : role.getAppCode());
            for (PermissionPolicy p : policies) {
                assertRoleAppScope(scope, p.getAppCode());
                assertResourceExists(p.getAppCode(), p.getResourceCode());
                assertDelegable(p);
                grantActionAdvisor.warnIfWriteWithoutRead(p.getAppCode(), p.getResourceCode(), p.getActions());
                p.setSubjectType("ROLE");
                p.setSubjectId(roleId);
                p.setTenantCode(role.getTenantCode());
            }
            policyDao.batchInsert(policies);
        }

        // 授权变更：全局版本递增 + 唯一授权缓存失效
        publishChange();
    }

    /**
     * 删除角色的全部策略（角色删除时联动调用）
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteByRole(String roleId) {
        Role role = roleDao.queryById(roleId);
        if (role == null) {
            return;
        }
        policyDao.deleteByRole(roleId, role.getTenantCode());
        publishChange();
    }

    /**
     * 幂等授予角色在某应用资源上的查看策略（低代码菜单发布后自动授权用）。
     * <p>
     * 该角色已存在同 appCode + resourceCode 的策略时跳过，保证重复发布不重复授权。
     * 数据范围取最保守的 SELF，仅用于满足菜单可见性推导（用户在资源上有任意 action 即可见），
     * 页面内数据权限应由管理员按需调整。
     *
     * @param role         目标角色（须已校验租户与应用归属）
     * @param appCode      资源所属应用
     * @param resourceCode 资源标识
     * @return true=本次实际写入策略
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean ensureRoleResourcePolicy(Role role, String appCode, String resourceCode) {
        assertRoleAppScope(new SubjectScope(role.getTenantCode(),
                WILDCARD_APP_CODE.equals(role.getAppCode()) ? null : role.getAppCode()), appCode);
        boolean exists = policyDao.queryByRole(role.getId()).stream()
                .anyMatch(p -> appCode.equals(p.getAppCode()) && resourceCode.equals(p.getResourceCode()));
        if (exists) {
            return false;
        }
        PermissionPolicy policy = new PermissionPolicy();
        policy.setSubjectType("ROLE");
        policy.setSubjectId(role.getId());
        policy.setAppCode(appCode);
        policy.setResourceCode(resourceCode);
        policy.setActions(JSON.toJSONString(List.of("view")));
        policy.setDataScope("SELF");
        policy.setTenantCode(role.getTenantCode());
        policyDao.insert(policy);
        publishChange();
        return true;
    }

    // ====== 查询 ======

    /**
     * 查询角色的全部策略（管理后台展示用）
     */
    public List<PermissionPolicy> queryByRole(String roleId) {
        return policyDao.queryByRole(roleId);
    }

    /**
     * 查询开放平台应用主体（APP）的策略。
     * <p>
     * APP 主体<b>不参与</b> {@link PolicyMerger} 的人维度合并（角色 / 岗位 / 用户）——
     * 开放平台的应用授权是独立令牌链路，直接展开即为该应用的全部策略
     * （见 权限模型重构技术方案 §4.1.3）。
     *
     * @param appCode 开放平台应用编码（subject_id）
     */
    public List<PermissionPolicy> queryByAppSubject(String appCode) {
        return policyDao.queryByAppSubject(appCode);
    }

    /**
     * 获取用户合并后的策略（直接回源，无二级缓存）。
     * <p>
     * 授权读取的唯一缓存路径是 {@link GrantCacheService}；本方法只服务旧模型内部链路
     * （开放数据范围推导），调用点显式声明系统上下文以避免租户过滤。
     */
    public Map<String, MergedPolicy> getMergedPolicies(String employeeId) {
        Map<String, MergedPolicy> result = TenantUtil.callAsSystem(() -> loadFromDb(employeeId));
        return result != null ? result : Collections.emptyMap();
    }

    /**
     * 获取用户在指定应用下的合并策略
     */
    public List<MergedPolicy> getMergedPoliciesByApp(String employeeId, String appCode) {
        Map<String, MergedPolicy> all = getMergedPolicies(employeeId);
        return all.values().stream()
                .filter(p -> appCode.equals(p.getAppCode()) || "*".equals(p.getAppCode()))
                .collect(Collectors.toList());
    }

    // ====== 缓存失效 ======

    /**
     * 授权变更后：递增全局版本（版本化缓存 key 立即换新）并清空决策缓存。
     */
    private void publishChange() {
        authzVersionService.bump();
        grantCacheService.invalidateAll();
    }

    /**
     * 间接影响权限解释的变更（如角色所属应用变化）后，事务提交时失效授权缓存。
     */
    public void invalidateAfterCommit() {
        authzVersionService.bump();
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            grantCacheService.invalidateAll();
                        }
                    });
        } else {
            grantCacheService.invalidateAll();
        }
    }

    // ====== 校验 ======

    /**
     * 旧策略写入口同样受授权上限约束：不能转授自己不具备的动作/数据范围。
     */
    private void assertDelegable(PermissionPolicy policy) {
        com.nway.system.authorization.entity.SysGrant grant =
                new com.nway.system.authorization.entity.SysGrant();
        grant.setSubjectType(policy.getSubjectType());
        grant.setSubjectId(policy.getSubjectId());
        grant.setAppCode(policy.getAppCode());
        grant.setResourceCode(policy.getResourceCode());
        grant.setActions(StringUtils.isBlank(policy.getActions()) ? "[\"*\"]" : policy.getActions());
        grant.setEffect(com.nway.system.authorization.entity.SysGrant.EFFECT_ALLOW);
        grant.setDataScope(com.nway.system.authorization.dao.PermissionPolicyDao.toGrantScope(
                policy.getDataScope()));
        grant.setScopeDeptIds(policy.getScopeDeptIds());
        grantDelegationGuard.assertCanDelegate(grant);
    }
}
