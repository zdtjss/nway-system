package com.nway.system.authorization.service.grant;

import com.alibaba.fastjson2.JSON;
import com.nway.system.audit.dao.AuditLogDao;
import com.nway.system.audit.entity.AuditLog;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.authorization.dao.GrantTemplateDao;
import com.nway.system.authorization.entity.SysGrant;
import com.nway.system.authorization.entity.SysGrantTemplate;
import com.nway.system.identity.dao.RoleDao;
import com.nway.system.identity.entity.Role;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * 授权模板（租户开通套餐）。
 * <p>
 * 模板 = 若干角色 + 每个角色的授权清单；应用到目标租户时：
 * 角色不存在则创建，存在则**替换**其授权（幂等）。
 * <p>
 * 模板分两类：
 * <ul>
 *   <li>{@code PLATFORM}：平台级模板，归属 {@code public}，只有平台管理员可维护，对所有租户可见；</li>
 *   <li>{@code TENANT}：租户模板，归属租户，只有归属租户管理员可维护，仅归属租户可见。</li>
 * </ul>
 */
@Service
public class GrantTemplateService {

    public static final String SCOPE_PLATFORM = "PLATFORM";
    public static final String SCOPE_TENANT = "TENANT";

    private final GrantTemplateDao templateDao;
    private final RoleDao roleDao;
    private final GrantCommandService commandService;
    private final AuditLogDao auditLogDao;

    public GrantTemplateService(GrantTemplateDao templateDao, RoleDao roleDao,
                                GrantCommandService commandService, AuditLogDao auditLogDao) {
        this.templateDao = templateDao;
        this.roleDao = roleDao;
        this.commandService = commandService;
        this.auditLogDao = auditLogDao;
    }

    public List<SysGrantTemplate> list() {
        // 平台模板（owner=public）对所有登录管理员可见；租户模板由 ORM 租户策略自动过滤
        return templateDao.list();
    }

    @Transactional(rollbackFor = Exception.class)
    public String save(SysGrantTemplate template) {
        if (template == null || StringUtils.isBlank(template.getTemplateCode())) {
            throw new NwaySystemException("模板编码不能为空");
        }
        if (StringUtils.isBlank(template.getName())) {
            throw new NwaySystemException("模板名称不能为空");
        }
        if (StringUtils.isBlank(template.getItemsJson())) {
            throw new NwaySystemException("模板至少需要一个角色项");
        }
        // 结构校验：能解析且每个角色项有 roleCode
        List<TemplateItem> items = parseItems(template.getItemsJson());
        if (items.isEmpty()) {
            throw new NwaySystemException("模板至少需要一个角色项");
        }
        TemplateScope scope = resolveScope(template);

        SysGrantTemplate existing;
        if (StringUtils.isNotBlank(template.getId())) {
            existing = templateDao.getById(template.getId());
            if (existing == null) {
                throw new NwaySystemException(404, "模板不存在或无权操作");
            }
            // 归属与范围不可变更：防止把租户模板"提权"为平台模板或反向搬运
            if (!Objects.equals(existing.getOwnerTenantCode(), scope.owner())
                    || !Objects.equals(existing.getTenantScope(), scope.scope())) {
                throw new NwaySystemException(409, "模板归属范围不可变更");
            }
        } else {
            existing = templateDao.getByCode(template.getTemplateCode());
            // 跨租户/跨范围编码冲突：按编码查询受租户过滤，需显式跨租户检查
            SysGrantTemplate any = TenantUtil.callAsSystem(
                    () -> templateDao.getByCode(template.getTemplateCode()));
            if (any != null) {
                boolean sameScope = Objects.equals(any.getOwnerTenantCode(), scope.owner())
                        && Objects.equals(any.getTenantScope(), scope.scope());
                if (existing == null || !sameScope) {
                    throw new NwaySystemException(409, "模板编码已被其他范围占用："
                            + template.getTemplateCode());
                }
                existing = any;
            }
        }
        assertCanManage(existing == null ? scope : templateScopeOf(existing));
        template.setOwnerTenantCode(scope.owner());
        template.setTenantScope(scope.scope());
        if (existing != null) {
            template.setId(existing.getId());
            template.setStatus(StringUtils.defaultIfBlank(template.getStatus(), existing.getStatus()));
            templateDao.updateById(template);
            // ORM 租户策略会在 WHERE 追加归属条件：更新 0 行时必须按失败处理，不能静默成功
            if (templateDao.getById(template.getId()) == null) {
                throw new NwaySystemException("模板保存失败（权限范围不匹配）");
            }
        } else {
            template.setStatus(StringUtils.defaultIfBlank(template.getStatus(), "ACTIVE"));
            templateDao.insert(template);
        }
        audit("GRANT_TEMPLATE_SAVE", template, null, "模板保存：" + template.getTemplateCode());
        return template.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(String id) {
        SysGrantTemplate template = templateDao.getById(id);
        if (template == null) {
            throw new NwaySystemException(404, "模板不存在或无权操作");
        }
        assertCanManage(templateScopeOf(template));
        templateDao.deleteById(id);
        if (templateDao.getById(id) != null) {
            throw new NwaySystemException("模板删除失败（权限范围不匹配）");
        }
        audit("GRANT_TEMPLATE_DELETE", template, null, "模板删除：" + template.getTemplateCode());
    }

    /**
     * 应用模板到租户：按角色创建/更新，并替换角色授权。
     */
    @Transactional(rollbackFor = Exception.class)
    public ApplyResult apply(String templateId, String tenantCode, String reason) {
        SysGrantTemplate template = templateDao.getById(templateId);
        if (template == null) {
            throw new NwaySystemException(404, "模板不存在或无权操作");
        }
        // 平台模板可应用到调用方可管理的任意租户；租户模板只能应用到自身租户
        TenantUtil.assertAdminCanManageTenant(tenantCode);
        if (SCOPE_TENANT.equals(template.getTenantScope())
                && !Objects.equals(template.getOwnerTenantCode(), tenantCode)) {
            throw new NwaySystemException(403, "租户模板只能应用到归属租户");
        }
        List<TemplateItem> items = parseItems(template.getItemsJson());
        List<Role> existing = roleDao.queryByTenantCodes(List.of(tenantCode));
        int createdRoles = 0;
        int grantCount = 0;
        for (TemplateItem item : items) {
            if (item == null || StringUtils.isBlank(item.roleCode())) {
                throw new NwaySystemException("模板角色项缺少 roleCode");
            }
            String appCode = StringUtils.defaultIfBlank(item.appCode(), template.getAppCode());
            Role role = existing.stream()
                    .filter(r -> item.roleCode().equals(r.getRoleCode())
                            && Objects.equals(appCode, r.getAppCode()))
                    .findFirst()
                    .orElse(null);
            if (role == null) {
                role = new Role();
                role.setRoleCode(item.roleCode());
                role.setRoleName(StringUtils.defaultIfBlank(item.roleName(), item.roleCode()));
                role.setAppCode(appCode);
                role.setTenantCode(tenantCode);
                role.setIsDeleted(Boolean.FALSE);
                roleDao.insert(role);
                createdRoles++;
            }
            List<SysGrant> grants = toGrants(appCode, item.grants());
            commandService.replaceRoleGrants(role.getId(), grants, reason);
            grantCount += grants.size();
        }
        audit("GRANT_TEMPLATE_APPLY", template, tenantCode,
                "模板应用：" + template.getTemplateCode() + " → " + tenantCode);
        return new ApplyResult(items.size(), createdRoles, grantCount);
    }

    /**
     * 解析模板归属：PLATFORM 固定 public；TENANT 取显式归属或当前租户。
     */
    private TemplateScope resolveScope(SysGrantTemplate template) {
        String scope = StringUtils.upperCase(
                StringUtils.defaultIfBlank(template.getTenantScope(), SCOPE_PLATFORM), Locale.ROOT);
        if (SCOPE_PLATFORM.equals(scope)) {
            TenantUtil.assertPlatformAdmin();
            return new TemplateScope(TenantUtil.PUBLIC_TENANT_CODE, SCOPE_PLATFORM);
        }
        if (!SCOPE_TENANT.equals(scope)) {
            throw new NwaySystemException("不支持模板范围：" + scope);
        }
        String owner = StringUtils.defaultIfBlank(template.getOwnerTenantCode(),
                TenantUtil.currentTenantCode());
        if (StringUtils.isBlank(owner)) {
            throw new NwaySystemException("租户模板必须指定归属租户");
        }
        TenantUtil.assertAdminCanManageTenant(owner);
        return new TemplateScope(owner, SCOPE_TENANT);
    }

    private static TemplateScope templateScopeOf(SysGrantTemplate template) {
        return new TemplateScope(template.getOwnerTenantCode(),
                StringUtils.defaultIfBlank(template.getTenantScope(), SCOPE_PLATFORM));
    }

    /**
     * 写守卫：平台模板要求平台管理员；租户模板要求归属租户管理权。
     */
    private void assertCanManage(TemplateScope scope) {
        if (SCOPE_PLATFORM.equals(scope.scope())) {
            TenantUtil.assertPlatformAdmin();
            return;
        }
        TenantUtil.assertAdminCanManageTenant(scope.owner());
    }

    private void audit(String operation, SysGrantTemplate template, String targetTenant, String summary) {
        try {
            AuditLog entity = new AuditLog();
            entity.setOperationType(operation);
            entity.setApiPath("grant_template:" + template.getId());
            entity.setHttpMethod("POST");
            LoginUser current = LoginUserContext.current();
            if (current != null) {
                entity.setOperatorId(current.getEmployeeId());
                entity.setOperatorName(current.getRealName());
                entity.setTenantCode(current.getTenantCode());
            }
            entity.setRequestParams(summary + "；模板归属=" + template.getOwnerTenantCode()
                    + "；范围=" + template.getTenantScope()
                    + (targetTenant == null ? "" : "；目标租户=" + targetTenant));
            entity.setResponseStatus(200);
            auditLogDao.insert(entity);
        } catch (Exception e) {
            // 审计失败不影响主流程
        }
    }

    private List<TemplateItem> parseItems(String json) {
        try {
            List<TemplateItem> items = JSON.parseArray(json, TemplateItem.class);
            return items == null ? List.of() : items;
        } catch (RuntimeException e) {
            throw new NwaySystemException("模板 itemsJson 解析失败：" + e.getMessage());
        }
    }

    private List<SysGrant> toGrants(String defaultApp, List<GrantItem> items) {
        if (CollectionUtils.isEmpty(items)) {
            return List.of();
        }
        List<SysGrant> grants = new ArrayList<>();
        for (GrantItem item : items) {
            SysGrant grant = new SysGrant();
            grant.setAppCode(StringUtils.defaultIfBlank(item.appCode(), defaultApp));
            grant.setResourceCode(item.resourceCode());
            grant.setActions(JSON.toJSONString(item.actions() == null ? List.of() : item.actions()));
            grant.setEffect(StringUtils.defaultIfBlank(item.effect(), SysGrant.EFFECT_ALLOW));
            grant.setDataScope(StringUtils.defaultIfBlank(item.dataScope(), SysGrant.SCOPE_SELF));
            grant.setScopeDeptIds(item.scopeDeptIds() == null
                    ? null : JSON.toJSONString(item.scopeDeptIds()));
            grants.add(grant);
        }
        return grants;
    }

    private record TemplateScope(String owner, String scope) {
    }

    public record TemplateItem(String roleCode, String roleName, String appCode, List<GrantItem> grants) {
    }

    public record GrantItem(String appCode, String resourceCode, List<String> actions,
                            String dataScope, String effect, List<String> scopeDeptIds) {
    }

    public record ApplyResult(int roleCount, int createdRoles, int grantCount) {
    }
}
