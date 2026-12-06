package com.nway.system.authorization.service.grant;

import com.nway.system.authorization.dao.GrantDao;
import com.nway.system.authorization.entity.SysGrant;
import com.nway.system.authorization.entity.SysResource;
import com.nway.system.authorization.service.resource.ResourceService;
import com.nway.system.authorization.web.model.ResourceVo;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.identity.dao.RoleDao;
import com.nway.system.identity.entity.Role;
import com.nway.system.portal.dao.AppDao;
import com.nway.system.portal.entity.App;
import com.nway.system.portal.entity.Menu;
import com.nway.system.portal.service.MenuService;
import com.nway.system.tenant.dao.TenantDao;
import com.nway.system.tenant.entity.Tenant;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 角色权限弹窗聚合读取。
 * <p>
 * 一次返回角色信息、已有授权（含是否可编辑）、菜单树、资源动作目录、可选应用与并发 revision，
 * 让前端无需自行推断"能否转授 / 是否受保护"，也避免 4 个接口拼装后的口径漂移。
 * <p>
 * 读取侧仍受 {@code role} 权限与租户可管理范围约束；写能力由 {@code role:grant} 单独判定。
 */
@Service
public class RoleGrantViewService {

    private static final String WILDCARD_APP_CODE = "*";
    private static final String PLATFORM_APP_CODE = "nway-system";
    private static final String ROLE_RESOURCE = "role";
    private static final String GRANT_ACTION = "grant";
    private static final String APP_STATUS_USING = "using";

    private final RoleDao roleDao;
    private final TenantDao tenantDao;
    private final AppDao appDao;
    private final GrantDao grantDao;
    private final MenuService menuService;
    private final ResourceService resourceService;
    private final GrantDelegationGuard delegationGuard;
    private final AuthorizationGuard authorizationGuard;
    private final TargetScopeGuard targetScopeGuard;

    public RoleGrantViewService(RoleDao roleDao, TenantDao tenantDao, AppDao appDao, GrantDao grantDao,
                                MenuService menuService, ResourceService resourceService,
                                GrantDelegationGuard delegationGuard, AuthorizationGuard authorizationGuard,
                                TargetScopeGuard targetScopeGuard) {
        this.roleDao = roleDao;
        this.tenantDao = tenantDao;
        this.appDao = appDao;
        this.grantDao = grantDao;
        this.menuService = menuService;
        this.resourceService = resourceService;
        this.delegationGuard = delegationGuard;
        this.authorizationGuard = authorizationGuard;
        this.targetScopeGuard = targetScopeGuard;
    }

    /**
     * 角色权限聚合视图。
     *
     * @throws NwaySystemException 角色不存在或不可管理（统一 404/403，不泄露存在性）
     */
    public RoleGrantView queryView(String roleId) {
        Role role = roleDao.queryById(roleId);
        if (role == null || StringUtils.isBlank(role.getTenantCode())) {
            throw new NwaySystemException(404, "角色不存在");
        }
        // 读：public 角色对所有租户只读可见；其他角色按租户可读范围收敛
        targetScopeGuard.assertCanReadSubject("ROLE", roleId);

        List<SysGrant> grants = grantDao.queryByRole(roleId);
        // 写：role:grant + 目标租户可管理（public 角色仅超管/平台管理员）
        boolean canGrant = authorizationGuard.allows(PLATFORM_APP_CODE, ROLE_RESOURCE, GRANT_ACTION)
                && canManageRole(role.getTenantCode());

        List<App> apps = loadVisibleApps(role);
        List<AppOption> appOptions = new ArrayList<>();
        List<MenuView> menuViews = new ArrayList<>();
        List<ResourceVo> resourceViews = new ArrayList<>();
        Map<String, ResourceVo> resourceMap = new LinkedHashMap<>();
        for (App app : apps) {
            appOptions.add(new AppOption(app.getAppCode(), app.getAppName(), app.getTenantCode()));
            List<ResourceVo> appResources = resourceService.listForRoleTenant(app.getAppCode(), role.getTenantCode());
            for (ResourceVo resource : appResources) {
                if (resourceMap.putIfAbsent(resourceKey(resource.appCode(), resource.resourceCode()), resource) == null) {
                    resourceViews.add(resource);
                }
            }
            menuViews.addAll(buildMenuViews(app.getAppCode(), role.getTenantCode(), resourceMap.keySet()));
        }

        List<GrantItem> grantItems = grants.stream()
                .map(grant -> toGrantItem(grant, canGrant, resourceMap))
                .toList();

        return new RoleGrantView(
                new RoleInfo(role.getId(), role.getRoleCode(), role.getRoleName(), role.getAppCode(),
                        appName(apps, role.getAppCode()), role.getTenantCode(), tenantName(role.getTenantCode())),
                GrantCommandService.revisionOf(grants), canGrant, grantItems, menuViews, resourceViews, appOptions);
    }

    private List<App> loadVisibleApps(Role role) {
        Set<String> tenants = new LinkedHashSet<>();
        if (StringUtils.isNotBlank(role.getTenantCode())) {
            tenants.add(role.getTenantCode());
        }
        tenants.add(TenantUtil.DEFAULT_TENANT_CODE);
        tenants.add(TenantUtil.PUBLIC_TENANT_CODE);
        List<App> apps = new ArrayList<>(TenantUtil.callAsSystem(
                () -> appDao.queryByStatusInTenants(APP_STATUS_USING, tenants)));
        String roleAppCode = role.getAppCode();
        if (StringUtils.isNotBlank(roleAppCode) && !WILDCARD_APP_CODE.equals(roleAppCode)
                && apps.stream().noneMatch(app -> roleAppCode.equals(app.getAppCode()))) {
            // 角色所属应用已停用/不在可见列表时仍返回，保证存量授权可展示、可保留
            App roleApp = TenantUtil.callAsSystem(() -> appDao.getByCode(roleAppCode));
            if (roleApp != null) {
                apps.add(roleApp);
            }
        }
        return apps;
    }

    private List<MenuView> buildMenuViews(String appCode, String roleTenantCode,
                                          Set<String> registeredResourceKeys) {
        List<Menu> menus = menuService.queryByApp(appCode, roleTenantCode);
        Map<String, Integer> pageCountByResource = new LinkedHashMap<>();
        for (Menu menu : menus) {
            if ("PAGE".equals(menu.getType()) && StringUtils.isNotBlank(menu.getResourceCode())) {
                pageCountByResource.merge(menu.getResourceCode(), 1, Integer::sum);
            }
        }
        List<MenuView> result = new ArrayList<>();
        for (Menu menu : menus) {
            if ("BTN".equals(menu.getType())) {
                continue;
            }
            String resourceCode = menu.getResourceCode();
            boolean registered = "DIR".equals(menu.getType())
                    || StringUtils.isNotBlank(menu.getResourceId())
                    || (StringUtils.isNotBlank(resourceCode)
                    && registeredResourceKeys.contains(resourceKey(menu.getAppCode(), resourceCode)));
            int sharedCount = "PAGE".equals(menu.getType()) && StringUtils.isNotBlank(resourceCode)
                    ? pageCountByResource.getOrDefault(resourceCode, 1) : 1;
            result.add(new MenuView(menu.getId(), menu.getParentId(), menu.getName(), menu.getType(),
                    !Boolean.FALSE.equals(menu.getVisible()), menu.getAppCode(), resourceCode,
                    registered, sharedCount > 1, sharedCount, menu.getTenantCode(), menu.getSequence()));
        }
        return result;
    }

    private boolean canManageRole(String tenantCode) {
        try {
            TenantUtil.assertAdminCanManageTenant(tenantCode);
            return true;
        } catch (NwaySystemException e) {
            return false;
        }
    }

    private GrantItem toGrantItem(SysGrant grant, boolean canGrant, Map<String, ResourceVo> resourceMap) {
        String protectReason = GrantCommandService.protectReasonOf(grant);
        if (protectReason == null) {
            ResourceVo resource = resourceMap.get(resourceKey(grant.getAppCode(), grant.getResourceCode()));
            if (resource != null && SysResource.STATUS_DEPRECATED.equals(resource.status())) {
                protectReason = "DEPRECATED";
            }
        }
        if (protectReason == null && (!canGrant || !delegationGuard.canDelegate(grant))) {
            protectReason = "NOT_DELEGABLE";
        }
        return new GrantItem(grant.getId(), grant.getAppCode(), grant.getResourceCode(),
                StringUtils.defaultIfBlank(grant.getEffect(), SysGrant.EFFECT_ALLOW),
                parseActions(grant.getActions()), StringUtils.defaultIfBlank(grant.getDataScope(),
                SysGrant.SCOPE_SELF), parseActions(grant.getScopeDeptIds()),
                grant.getEffectiveFrom(), grant.getExpireAt(),
                StringUtils.defaultIfBlank(grant.getStatus(), SysGrant.STATUS_ACTIVE),
                grant.getVersion(), protectReason == null, protectReason);
    }

    private static List<String> parseActions(String json) {
        if (StringUtils.isBlank(json)) {
            return List.of();
        }
        try {
            List<String> list = com.alibaba.fastjson2.JSON.parseArray(json, String.class);
            return list == null ? List.of() : list;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static String resourceKey(String appCode, String resourceCode) {
        return appCode + '\u0000' + resourceCode;
    }

    private String appName(List<App> apps, String appCode) {
        if (StringUtils.isBlank(appCode) || WILDCARD_APP_CODE.equals(appCode)) {
            return "全部应用";
        }
        return apps.stream().filter(app -> appCode.equals(app.getAppCode()))
                .map(App::getAppName).findFirst().orElse(appCode);
    }

    private String tenantName(String tenantCode) {
        if (StringUtils.isBlank(tenantCode)) {
            return "";
        }
        List<Tenant> tenants = TenantUtil.callAsSystem(
                () -> tenantDao.queryByTenantCode(List.of(tenantCode)));
        return tenants.stream().filter(t -> tenantCode.equals(t.getTenantCode()))
                .map(Tenant::getTenantName).findFirst().orElse(tenantCode);
    }

    /** 角色信息。 */
    public record RoleInfo(String id, String roleCode, String roleName, String appCode, String appName,
                           String tenantCode, String tenantName) {
    }

    /** 已有授权（含受保护原因）。 */
    public record GrantItem(String id, String appCode, String resourceCode, String effect,
                            List<String> actions, String dataScope, List<String> scopeDeptIds,
                            LocalDateTime effectiveFrom, LocalDateTime expireAt, String status,
                            Long version, boolean editable, String protectReason) {
    }

    /** 左侧菜单节点（BTN 已过滤）。 */
    public record MenuView(String id, String parentId, String name, String type, boolean visible,
                           String appCode, String resourceCode, boolean registered,
                           boolean sharedResource, int sharedResourceCount, String tenantCode,
                           Integer sequence) {
    }

    /** 应用选项。 */
    public record AppOption(String appCode, String appName, String tenantCode) {
    }

    /** 聚合视图。 */
    public record RoleGrantView(RoleInfo role, String revision, boolean canGrant, List<GrantItem> grants,
                                List<MenuView> menus, List<ResourceVo> resources, List<AppOption> apps) {
    }
}
