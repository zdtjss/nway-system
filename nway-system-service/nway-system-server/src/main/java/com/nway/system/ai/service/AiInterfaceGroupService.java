package com.nway.system.ai.service;

import com.alibaba.fastjson2.JSON;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.nway.system.ai.dao.AiInterfaceDao;
import com.nway.system.ai.dao.AiInterfaceGroupDao;
import com.nway.system.ai.domain.AiFieldDef;
import com.nway.system.ai.domain.AiGroupStep;
import com.nway.system.ai.domain.AiInterfaceConfig;
import com.nway.system.ai.domain.AiInterfaceGroupConfig;
import com.nway.system.ai.domain.AiUserContext;
import com.nway.system.ai.entity.AiInterface;
import com.nway.system.ai.entity.AiInterfaceGroup;
import com.nway.system.ai.web.model.AiInterfaceGroupStepVo;
import com.nway.system.ai.web.model.AiInterfaceGroupVo;
import com.nway.system.authorization.dao.GrantDao;
import com.nway.system.authorization.entity.SysGrant;
import com.nway.system.authorization.service.grant.AuthorizationGuard;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.configcenter.NwayConfigService;
import com.nway.system.identity.dao.RoleDao;
import com.nway.system.identity.entity.Role;
import com.nway.system.tenant.domain.TenantCodePolicy;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 接口组服务：CRUD、结构校验、发布检查与已发布组缓存。
 * <p>
 * 接口组是「面向模型的业务说明书」：1 个主目标接口 + N 个只读支撑步骤；
 * 组内最多一个写接口，且必须是主目标。组不改变接口自身的地址、鉴权与调用方式。
 *
 * @author nway
 */
@Slf4j
@Service
public class AiInterfaceGroupService {

    private static final Pattern CODE_PATTERN = Pattern.compile("^[a-z0-9_]{2,64}$");
    private static final Pattern APP_CODE_PATTERN = Pattern.compile("^[a-z0-9_-]{2,50}$");

    private static final Set<String> STATUSES = Set.of("DRAFT", "PUBLISHED", "OFFLINE");
    private static final Set<String> ROLES = Set.of("TARGET", "SUPPORT");

    public static final String ROLE_TARGET = "TARGET";
    public static final String ROLE_SUPPORT = "SUPPORT";

    /** 步骤硬上限：避免模型上下文与轮次膨胀 */
    public static final int MAX_STEPS = 8;

    /** 用户表达示例上限 */
    public static final int MAX_EXAMPLES = 20;

    /**
     * 目标接口「完全由用户填写」必填字段提示阈值，可由 nway.ai.group.max-user-fields 覆盖。
     * <p>仅用于提示管理员与模型：超过阈值仍允许建组/发布，由模型在对话中引导用户到业务页面办理。
     */
    public static final String MAX_USER_FIELDS_KEY = "nway.ai.group.max-user-fields";
    public static final int DEFAULT_MAX_USER_FIELDS = 10;

    /** 权限覆盖诊断最多展示的角色数，避免矩阵过大 */
    public static final int MAX_COVERAGE_ROLES = 30;

    private final AiInterfaceGroupDao groupDao;
    private final AiInterfaceDao interfaceDao;
    private final AiInterfaceService interfaceService;
    private final AiPermissionService permissionService;
    private final NwayConfigService configService;
    private final AuthorizationGuard authorizationGuard;
    private final GrantDao grantDao;
    private final RoleDao roleDao;

    /** 已发布组缓存：key=租户编码，写操作整体失效（组数量有限，TTL 兜底） */
    private final com.github.benmanes.caffeine.cache.Cache<String, List<AiInterfaceGroupConfig>> publishedCache =
            Caffeine.newBuilder()
                    .maximumSize(200)
                    .expireAfterWrite(Duration.ofMinutes(1))
                    .build();

    public AiInterfaceGroupService(AiInterfaceGroupDao groupDao,
                                   AiInterfaceDao interfaceDao,
                                   AiInterfaceService interfaceService,
                                   AiPermissionService permissionService,
                                   NwayConfigService configService,
                                   AuthorizationGuard authorizationGuard,
                                   GrantDao grantDao,
                                   RoleDao roleDao) {
        this.groupDao = groupDao;
        this.interfaceDao = interfaceDao;
        this.interfaceService = interfaceService;
        this.permissionService = permissionService;
        this.configService = configService;
        this.authorizationGuard = authorizationGuard;
        this.grantDao = grantDao;
        this.roleDao = roleDao;
    }

    // ==================== 管理端 ====================

    public List<AiInterfaceGroupVo> list(String status, String keyword, String appCode, String tenantCode) {
        List<AiInterfaceGroup> entities = StringUtils.isBlank(status)
                ? groupDao.queryAll() : groupDao.queryByStatus(status);
        String kw = StringUtils.trimToEmpty(keyword).toLowerCase(Locale.ROOT);
        String app = StringUtils.trimToEmpty(appCode);
        String tenant = StringUtils.trimToEmpty(tenantCode);
        List<AiInterfaceGroupVo> result = new ArrayList<>();
        for (AiInterfaceGroup entity : entities) {
            if (!app.isEmpty() && !app.equalsIgnoreCase(StringUtils.trimToEmpty(entity.getAppCode()))) {
                continue;
            }
            if (!tenant.isEmpty() && !tenant.equals(StringUtils.trimToEmpty(entity.getTenantCode()))) {
                continue;
            }
            AiInterfaceGroupConfig config = toConfig(entity);
            if (!kw.isEmpty() && !matchesKeyword(config, kw)) {
                continue;
            }
            result.add(toVo(entity, config));
        }
        return result;
    }

    public AiInterfaceGroupVo getById(String id) {
        AiInterfaceGroup entity = groupDao.queryById(id);
        if (entity == null) {
            throw new NwaySystemException("接口组不存在");
        }
        return toVo(entity, toConfig(entity));
    }

    @Transactional(rollbackFor = Exception.class)
    public AiInterfaceGroupVo save(AiInterfaceGroupConfig config) {
        if (config == null) {
            throw schemaError("配置不能为空");
        }
        boolean create = StringUtils.isBlank(config.getId());
        authorizationGuard.assertAllowed("nway-system", "ai_interface", create ? "create" : "edit");

        AiInterfaceGroup existing = create ? null : groupDao.queryById(config.getId());
        if (!create && existing == null) {
            throw new NwaySystemException("接口组不存在：" + config.getId());
        }
        if (existing != null) {
            TenantUtil.assertAdminCanManageTenant(existing.getTenantCode());
        }

        normalize(config);
        String tenantCode = StringUtils.isNotBlank(config.getTenantCode())
                ? config.getTenantCode()
                : existing != null ? existing.getTenantCode() : TenantUtil.currentTenantCode();
        if (StringUtils.isNotBlank(config.getTenantCode())) {
            String validated = TenantCodePolicy.requireValid(config.getTenantCode().trim());
            TenantUtil.assertAdminCanManageTenant(validated);
            tenantCode = validated;
        }
        normalize(config, tenantCode);
        List<String> errors = structureErrors(config, tenantCode);
        if (!errors.isEmpty()) {
            throw schemaError(String.join("；", errors));
        }

        // 组编码全局唯一（含跨租户）
        AiInterfaceGroup sameCode = TenantUtil.callAsSystem(() -> groupDao.queryByCode(config.getGroupCode()));
        if (sameCode != null && (existing == null || !sameCode.getId().equals(existing.getId()))) {
            throw schemaError("groupCode 已被其它接口组占用：" + config.getGroupCode());
        }

        AiInterfaceGroup entity = existing != null ? existing : new AiInterfaceGroup();
        apply(entity, config);
        if (existing == null) {
            entity.setStatus("DRAFT");
            entity.setVersion(1);
            groupDao.insert(entity);
        } else {
            // 保存草稿不改变发布状态；发布/下线走独立接口，避免编辑顺带发布
            entity.setStatus(existing.getStatus());
            entity.setVersion(existing.getVersion() == null ? 1 : existing.getVersion() + 1);
            groupDao.updateById(entity);
        }
        invalidateCache();
        log.info("接口组已保存 groupCode={} status={} steps={}",
                entity.getGroupCode(), entity.getStatus(), config.getSteps() == null ? 0 : config.getSteps().size());
        return toVo(entity, toConfig(entity));
    }

    @Transactional(rollbackFor = Exception.class)
    public void publish(String id) {
        AiInterfaceGroup entity = groupDao.queryById(id);
        if (entity == null) {
            throw new NwaySystemException("接口组不存在");
        }
        TenantUtil.assertAdminCanManageTenant(entity.getTenantCode());
        AiInterfaceGroupConfig config = toConfig(entity);
        List<String> errors = new ArrayList<>(structureErrors(config, entity.getTenantCode()));
        errors.addAll(publishErrors(config, entity.getTenantCode()));
        if (!errors.isEmpty()) {
            throw schemaError(String.join("；", errors));
        }
        entity.setStatus("PUBLISHED");
        entity.setVersion(entity.getVersion() == null ? 1 : entity.getVersion() + 1);
        groupDao.updateById(entity);
        invalidateCache();
        log.info("接口组已发布 groupCode={}", entity.getGroupCode());
    }

    @Transactional(rollbackFor = Exception.class)
    public void offline(String id) {
        AiInterfaceGroup entity = groupDao.queryById(id);
        if (entity == null) {
            throw new NwaySystemException("接口组不存在");
        }
        TenantUtil.assertAdminCanManageTenant(entity.getTenantCode());
        entity.setStatus("OFFLINE");
        entity.setVersion(entity.getVersion() == null ? 1 : entity.getVersion() + 1);
        groupDao.updateById(entity);
        invalidateCache();
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(String id) {
        AiInterfaceGroup entity = groupDao.queryById(id);
        if (entity == null) {
            throw new NwaySystemException("接口组不存在");
        }
        TenantUtil.assertAdminCanManageTenant(entity.getTenantCode());
        // 删除组不删除接口
        groupDao.deleteById(id);
        invalidateCache();
    }

    /**
     * 发布检查清单：结构错误 + 发布态/租户校验，并给出字段阈值与当前用户权限覆盖提示。
     */
    public Map<String, Object> publishCheck(String id) {
        AiInterfaceGroup entity = groupDao.queryById(id);
        if (entity == null) {
            throw new NwaySystemException("接口组不存在");
        }
        AiInterfaceGroupConfig config = toConfig(entity);
        String tenantCode = entity.getTenantCode();
        List<String> errors = new ArrayList<>(structureErrors(config, tenantCode));
        errors.addAll(publishErrors(config, tenantCode));

        List<String> warnings = new ArrayList<>();
        int fieldCount = userFilledFieldCount(resolveInterface(tenantCode, config.getTargetInterfaceCode(), false));
        if (fieldCount > maxUserFields()) {
            warnings.add("主目标接口需要用户填写 " + fieldCount + " 个必填字段，超过提示阈值 "
                    + maxUserFields() + "，建议在对话中引导用户到业务页面办理（不阻断发布）");
        }
        AiUserContext user = AiUserContexts.current();
        List<String> missingPermissions = new ArrayList<>();
        for (AiGroupStep step : config.getSteps() == null ? List.<AiGroupStep>of() : config.getSteps()) {
            AiInterfaceConfig member = resolveInterface(tenantCode, step.getInterfaceCode(), true);
            if (member != null && !permissionService.isInterfaceAllowed(user, member)) {
                missingPermissions.add(step.getInterfaceCode());
            }
        }
        if (!missingPermissions.isEmpty()) {
            warnings.add("当前用户对 " + missingPermissions.size() + " 个成员接口无权限（仅冒烟提示，运行时会失败）");
        }
        int writeCount = writeCount(config.getSteps(), tenantCode);
        if (writeCount > 0) {
            warnings.add("组内包含 1 个写操作，提交时会单独确认");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("passed", errors.isEmpty());
        result.put("errors", errors);
        result.put("warnings", warnings);
        result.put("targetPublished", targetPublished(config, tenantCode));
        result.put("membersPublished", membersPublished(config, tenantCode));
        result.put("writeRuleValid", writeRuleValid(config.getSteps(), tenantCode));
        result.put("tenantValid", errors.stream().noneMatch(e -> e.contains("不可见")));
        result.put("userFilledFieldCount", fieldCount);
        result.put("maxUserFields", maxUserFields());
        result.put("fieldThresholdValid", fieldCount <= maxUserFields());
        result.put("missingPermissions", missingPermissions);
        result.put("readOnly", writeCount == 0);
        result.put("writeCount", writeCount);
        return result;
    }

    /**
     * 目标接口是否适合建组：返回用户填写字段数与阈值。
     */
    public Map<String, Object> eligibility(String interfaceId) {
        AiInterface entity = interfaceDao.queryById(interfaceId);
        if (entity == null) {
            throw new NwaySystemException("接口配置不存在");
        }
        AiInterfaceConfig config = interfaceService.toConfig(entity);
        int fieldCount = userFilledFieldCount(config);
        int threshold = maxUserFields();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("interfaceCode", config.getInterfaceCode());
        result.put("userFilledFieldCount", fieldCount);
        result.put("maxUserFields", threshold);
        result.put("eligible", fieldCount <= threshold);
        if (fieldCount > threshold) {
            result.put("message", "该接口需要用户填写 " + fieldCount + " 个必填字段，超过提示阈值 "
                    + threshold + "，建议在对话中引导用户到业务页面办理（仍可建组/发布）");
        }
        return result;
    }

    /**
     * 权限覆盖诊断：按「角色 × 成员接口」输出当前授权矩阵。
     * <p>
     * 仅统计角色级 sys_grant（含 ai:* 分组授权），DENY 优先于 ALLOW；
     * 公开模式接口对所有角色可用。仅作管理端诊断，运行期仍逐接口校验。
     */
    public Map<String, Object> permissionCoverage(String id) {
        AiInterfaceGroup entity = groupDao.queryById(id);
        if (entity == null) {
            throw new NwaySystemException("接口组不存在");
        }
        AiInterfaceGroupConfig config = toConfig(entity);
        String tenantCode = StringUtils.defaultIfBlank(entity.getTenantCode(), TenantUtil.DEFAULT_TENANT_CODE);
        List<AiGroupStep> steps = config.getSteps() == null ? List.of() : config.getSteps();

        List<Map<String, Object>> members = new ArrayList<>();
        LinkedHashSet<String> resourceCodes = new LinkedHashSet<>();
        for (AiGroupStep step : steps) {
            AiInterfaceConfig member = resolveInterface(tenantCode, step.getInterfaceCode(), false);
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("stepNo", step.getStepNo());
            node.put("stepKey", step.getStepKey());
            node.put("role", step.getRole());
            node.put("interfaceCode", step.getInterfaceCode());
            node.put("name", member == null ? null : member.getName());
            node.put("write", member != null && member.isWrite());
            node.put("accessMode", member == null ? null
                    : StringUtils.defaultIfBlank(member.getAccessMode(), AiPermissionService.MODE_RESTRICTED)
                    .toUpperCase(Locale.ROOT));
            node.put("available", member != null);
            node.put("permissions", new LinkedHashMap<String, String>());
            members.add(node);
            if (member != null) {
                resourceCodes.add(AiResourceCodes.of(step.getInterfaceCode()));
            }
        }
        resourceCodes.add(AiInterfacePermissionRegistrar.GROUP_RESOURCE_CODE);

        List<Role> allRoles = TenantUtil.callAsSystem(() -> roleDao.queryByTenantCodes(
                        new LinkedHashSet<>(List.of(tenantCode,
                                TenantUtil.PUBLIC_TENANT_CODE, TenantUtil.DEFAULT_TENANT_CODE))))
                .stream()
                .filter(this::isCoverageRole)
                .sorted(Comparator.comparing((Role role) -> StringUtils.defaultString(role.getRoleName()))
                        .thenComparing(role -> StringUtils.defaultString(role.getRoleCode())))
                .toList();
        List<Role> roles = allRoles.size() > MAX_COVERAGE_ROLES
                ? allRoles.subList(0, MAX_COVERAGE_ROLES) : allRoles;

        // 角色 → 资源码 → 效果；DENY 与 ALLOW 都保留，最终判定时 DENY 优先
        Map<String, Map<String, Set<String>>> roleEffects = new HashMap<>();
        for (SysGrant grant : grantDao.queryByResources(AiPermissionService.APP_CODE, resourceCodes)) {
            if (grant == null || !"ROLE".equalsIgnoreCase(grant.getSubjectType())
                    || !grant.isEffectiveAt(LocalDateTime.now()) || !allowsExecute(grant)) {
                continue;
            }
            roleEffects.computeIfAbsent(StringUtils.trimToEmpty(grant.getSubjectId()), key -> new HashMap<>())
                    .computeIfAbsent(StringUtils.trimToEmpty(grant.getResourceCode()),
                            key -> new LinkedHashSet<>())
                    .add(StringUtils.upperCase(StringUtils.defaultIfBlank(
                            grant.getEffect(), SysGrant.EFFECT_ALLOW)));
        }

        int coveredRoleCount = 0;
        for (Role role : roles) {
            boolean covered = !members.isEmpty();
            for (Map<String, Object> member : members) {
                String status = coverageStatus(role.getId(), String.valueOf(member.get("interfaceCode")),
                        (String) member.get("accessMode"), Boolean.TRUE.equals(member.get("available")),
                        roleEffects);
                @SuppressWarnings("unchecked")
                Map<String, String> permissions = (Map<String, String>) member.get("permissions");
                permissions.put(role.getId(), status);
                if (!"ALLOW".equals(status) && !"PUBLIC".equals(status)) {
                    covered = false;
                }
            }
            if (covered) {
                coveredRoleCount++;
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", entity.getId());
        result.put("groupCode", config.getGroupCode());
        result.put("name", config.getName());
        result.put("tenantCode", entity.getTenantCode());
        result.put("roles", roles.stream().map(this::coverageRoleNode).toList());
        result.put("members", members);
        result.put("roleCount", allRoles.size());
        result.put("coveredRoleCount", coveredRoleCount);
        result.put("roleTruncated", allRoles.size() > roles.size());
        result.put("maxRoles", MAX_COVERAGE_ROLES);
        return result;
    }

    /**
     * 接口被哪些接口组引用：按 interfaceCode 反查组与引用位置。
     */
    public List<Map<String, Object>> referencingGroups(String interfaceCode) {
        String code = StringUtils.trimToEmpty(interfaceCode);
        if (code.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (AiInterfaceGroup entity : groupDao.queryAll()) {
            AiInterfaceGroupConfig config = toConfig(entity);
            List<Map<String, Object>> references = new ArrayList<>();
            for (AiGroupStep step : config.getSteps() == null ? List.<AiGroupStep>of() : config.getSteps()) {
                if (step == null || !code.equals(StringUtils.trimToEmpty(step.getInterfaceCode()))) {
                    continue;
                }
                Map<String, Object> reference = new LinkedHashMap<>();
                reference.put("stepNo", step.getStepNo());
                reference.put("stepKey", step.getStepKey());
                reference.put("role", step.getRole());
                references.add(reference);
            }
            if (references.isEmpty()) {
                continue;
            }
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("id", entity.getId());
            node.put("groupCode", config.getGroupCode());
            node.put("name", config.getName());
            node.put("status", config.getStatus());
            node.put("appCode", config.getAppCode());
            node.put("tenantCode", config.getTenantCode());
            node.put("target", references.stream().anyMatch(reference ->
                    ROLE_TARGET.equalsIgnoreCase(StringUtils.defaultString((String) reference.get("role")))));
            node.put("references", references);
            result.add(node);
        }
        return result;
    }

    private boolean isCoverageRole(Role role) {
        if (role == null) {
            return false;
        }
        String appCode = StringUtils.trimToEmpty(role.getAppCode());
        return appCode.isEmpty() || "*".equals(appCode)
                || AiPermissionService.APP_CODE.equalsIgnoreCase(appCode);
    }

    private Map<String, Object> coverageRoleNode(Role role) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("roleId", role.getId());
        node.put("roleCode", role.getRoleCode());
        node.put("roleName", role.getRoleName());
        node.put("tenantCode", role.getTenantCode());
        return node;
    }

    private boolean allowsExecute(SysGrant grant) {
        String actions = StringUtils.trimToEmpty(grant.getActions());
        if (actions.isEmpty()) {
            return false;
        }
        try {
            List<String> list = JSON.parseArray(actions, String.class);
            return list != null && list.stream().anyMatch(action -> "*".equals(action)
                    || AiPermissionService.ACTION.equalsIgnoreCase(StringUtils.trimToEmpty(action)));
        } catch (Exception e) {
            return false;
        }
    }

    private String coverageStatus(String roleId, String interfaceCode, String accessMode, boolean available,
                                  Map<String, Map<String, Set<String>>> roleEffects) {
        if (!available) {
            return "UNAVAILABLE";
        }
        if (AiPermissionService.MODE_PUBLIC.equalsIgnoreCase(StringUtils.defaultString(accessMode))) {
            return "PUBLIC";
        }
        Map<String, Set<String>> effects = roleEffects.get(roleId);
        if (effects == null) {
            return "NONE";
        }
        Set<String> perInterface = effects.getOrDefault(AiResourceCodes.of(interfaceCode), Set.of());
        Set<String> group = effects.getOrDefault(
                AiInterfacePermissionRegistrar.GROUP_RESOURCE_CODE, Set.of());
        if (perInterface.contains(SysGrant.EFFECT_DENY) || group.contains(SysGrant.EFFECT_DENY)) {
            return "DENY";
        }
        if (perInterface.contains(SysGrant.EFFECT_ALLOW) || group.contains(SysGrant.EFFECT_ALLOW)) {
            return "ALLOW";
        }
        return "NONE";
    }

    // ==================== 运行时 ====================

    /**
     * 当前租户可见的已发布组：本租户 + public 共享 + default 平台级。
     */
    public List<AiInterfaceGroupConfig> getPublishedConfigs(String tenantCode) {
        String key = StringUtils.defaultIfBlank(tenantCode, TenantUtil.DEFAULT_TENANT_CODE);
        return publishedCache.get(key, this::loadPublished);
    }

    public AiInterfaceGroupConfig getPublishedByCode(String tenantCode, String groupCode) {
        if (StringUtils.isBlank(groupCode)) {
            return null;
        }
        return getPublishedConfigs(tenantCode).stream()
                .filter(group -> groupCode.equals(group.getGroupCode()))
                .findFirst()
                .orElse(null);
    }

    public void invalidateCache() {
        publishedCache.invalidateAll();
    }

    private List<AiInterfaceGroupConfig> loadPublished(String tenantCode) {
        LinkedHashSet<String> tenants = new LinkedHashSet<>();
        tenants.add(tenantCode);
        tenants.add(TenantUtil.PUBLIC_TENANT_CODE);
        tenants.add(TenantUtil.DEFAULT_TENANT_CODE);
        List<AiInterfaceGroup> entities = TenantUtil.callAsSystem(
                () -> groupDao.queryPublishedInTenants(tenants));
        return entities.stream().map(this::toConfig).toList();
    }

    // ==================== 校验 ====================

    /**
     * 结构校验：返回全部错误，供保存/发布与发布检查复用。
     */
    public List<String> structureErrors(AiInterfaceGroupConfig config, String tenantCode) {
        List<String> errors = new ArrayList<>();
        if (config == null) {
            errors.add("配置不能为空");
            return errors;
        }
        String code = StringUtils.trimToEmpty(config.getGroupCode());
        if (!CODE_PATTERN.matcher(code).matches()) {
            errors.add("groupCode 必须为 2~64 位小写字母/数字/下划线");
        }
        if (StringUtils.isBlank(config.getName())) {
            errors.add("name 不能为空");
        } else if (config.getName().length() > 100) {
            errors.add("name 长度不能超过 100");
        }
        if (StringUtils.isBlank(config.getDescription())) {
            errors.add("description 不能为空");
        } else if (config.getDescription().length() > 1000) {
            errors.add("description 长度不能超过 1000");
        }
        if (StringUtils.isNotBlank(config.getAppCode())
                && !APP_CODE_PATTERN.matcher(config.getAppCode().trim()).matches()) {
            errors.add("appCode 必须为 2~50 位小写字母/数字/中划线/下划线");
        }
        if (StringUtils.isNotBlank(config.getStatus())
                && !STATUSES.contains(config.getStatus().toUpperCase(Locale.ROOT))) {
            errors.add("status 仅支持 DRAFT/PUBLISHED/OFFLINE");
        }
        if (config.getExamples() != null && config.getExamples().size() > MAX_EXAMPLES) {
            errors.add("用户表达示例不能超过 " + MAX_EXAMPLES + " 条");
        }
        List<AiGroupStep> steps = config.getSteps();
        if (steps == null || steps.isEmpty()) {
            errors.add("steps 不能为空，必须包含一个 TARGET 主目标步骤");
            return errors;
        }
        if (steps.size() > MAX_STEPS) {
            errors.add("步骤数量不能超过 " + MAX_STEPS);
        }
        Set<String> stepKeys = new LinkedHashSet<>();
        int targetCount = 0;
        int writeCount = 0;
        for (int i = 0; i < steps.size(); i++) {
            AiGroupStep step = steps.get(i);
            if (step == null) {
                errors.add("步骤存在空项");
                continue;
            }
            if (step.getStepNo() == null || step.getStepNo() != i + 1) {
                errors.add("步骤 stepNo 必须从 1 开始连续");
            }
            String stepKey = StringUtils.trimToEmpty(step.getStepKey());
            if (stepKey.isEmpty()) {
                errors.add("步骤 stepKey 不能为空");
            } else if (!stepKeys.add(stepKey)) {
                errors.add("步骤 stepKey 重复：" + stepKey);
            }
            String role = StringUtils.upperCase(StringUtils.defaultString(step.getRole()));
            if (!ROLES.contains(role)) {
                errors.add("步骤 role 仅支持 TARGET/SUPPORT：" + step.getInterfaceCode());
            }
            if (ROLE_TARGET.equals(role)) {
                targetCount++;
            }
            String interfaceCode = StringUtils.trimToEmpty(step.getInterfaceCode());
            if (interfaceCode.isEmpty()) {
                errors.add("步骤 interfaceCode 不能为空");
                continue;
            }
            AiInterfaceConfig member = resolveInterface(tenantCode, interfaceCode, false);
            if (member == null) {
                errors.add("成员接口不存在或当前租户不可见：" + interfaceCode);
                continue;
            }
            if (member.isWrite()) {
                writeCount++;
                if (!ROLE_TARGET.equals(role)) {
                    errors.add("GROUP_WRITE_STEP_NOT_TARGET：写接口只能作为唯一主目标，不能配置为支撑步骤："
                            + interfaceCode);
                }
            }
        }
        if (targetCount != 1) {
            errors.add("必须且只能有一个 TARGET 主目标步骤");
        }
        if (StringUtils.isBlank(config.getTargetInterfaceCode())) {
            errors.add("targetInterfaceCode 不能为空");
        } else {
            AiGroupStep target = steps.stream()
                    .filter(step -> step != null && ROLE_TARGET.equalsIgnoreCase(
                            StringUtils.defaultString(step.getRole())))
                    .findFirst().orElse(null);
            if (target != null && !config.getTargetInterfaceCode().equals(target.getInterfaceCode())) {
                errors.add("targetInterfaceCode 必须等于 TARGET 步骤的 interfaceCode");
            }
            if (resolveInterface(tenantCode, config.getTargetInterfaceCode(), false) == null) {
                errors.add("主目标接口不存在或当前租户不可见：" + config.getTargetInterfaceCode());
            }
        }
        if (writeCount > 1) {
            errors.add("GROUP_MULTIPLE_WRITES_NOT_SUPPORTED：组内最多一个写接口；多写需求由模型逐个调用现有写接口完成");
        }
        return errors;
    }

    private List<String> publishErrors(AiInterfaceGroupConfig config, String tenantCode) {
        List<String> errors = new ArrayList<>();
        if (!targetPublished(config, tenantCode)) {
            errors.add("主目标接口未发布或当前租户不可见：" + config.getTargetInterfaceCode());
        }
        if (!membersPublished(config, tenantCode)) {
            errors.add("存在未发布或当前租户不可见的成员接口");
        }
        return errors;
    }

    private boolean targetPublished(AiInterfaceGroupConfig config, String tenantCode) {
        AiInterfaceConfig target = resolveInterface(tenantCode, config.getTargetInterfaceCode(), true);
        return target != null;
    }

    private boolean membersPublished(AiInterfaceGroupConfig config, String tenantCode) {
        for (AiGroupStep step : config.getSteps() == null ? List.<AiGroupStep>of() : config.getSteps()) {
            if (resolveInterface(tenantCode, step.getInterfaceCode(), true) == null) {
                return false;
            }
        }
        return true;
    }

    private boolean writeRuleValid(List<AiGroupStep> steps, String tenantCode) {
        if (steps == null) {
            return true;
        }
        int writeCount = writeCount(steps, tenantCode);
        if (writeCount > 1) {
            return false;
        }
        for (AiGroupStep step : steps) {
            if (ROLE_TARGET.equalsIgnoreCase(StringUtils.defaultString(step.getRole()))) {
                continue;
            }
            AiInterfaceConfig member = resolveInterface(tenantCode, step.getInterfaceCode(), false);
            if (member != null && member.isWrite()) {
                return false;
            }
        }
        return true;
    }

    private int writeCount(List<AiGroupStep> steps, String tenantCode) {
        if (steps == null) {
            return 0;
        }
        int count = 0;
        for (AiGroupStep step : steps) {
            AiInterfaceConfig member = resolveInterface(tenantCode, step.getInterfaceCode(), false);
            if (member != null && member.isWrite()) {
                count++;
            }
        }
        return count;
    }

    /**
     * 完全由用户填写的必填字段数：只统计模型可见（valueSource=LLM）的必填叶子字段。
     */
    public int userFilledFieldCount(AiInterfaceConfig config) {
        if (config == null || config.getInputSchema() == null) {
            return 0;
        }
        return countRequired(config.getInputSchema());
    }

    private int countRequired(List<AiFieldDef> fields) {
        int count = 0;
        for (AiFieldDef field : fields) {
            if (field == null || !field.isLlmVisible()) {
                continue;
            }
            boolean nested = false;
            if (field.getProperties() != null && !field.getProperties().isEmpty()) {
                nested = true;
                count += countRequired(field.getProperties());
            }
            if (field.getItems() != null && field.getItems().getProperties() != null
                    && !field.getItems().getProperties().isEmpty()) {
                nested = true;
                count += countRequired(field.getItems().getProperties());
            }
            if (!nested && Boolean.TRUE.equals(field.getRequired())) {
                count++;
            }
        }
        return count;
    }

    public int maxUserFields() {
        return configService.getInt(MAX_USER_FIELDS_KEY, DEFAULT_MAX_USER_FIELDS);
    }

    // ==================== 转换 ====================

    public AiInterfaceGroupConfig toConfig(AiInterfaceGroup entity) {
        AiInterfaceGroupConfig config = new AiInterfaceGroupConfig();
        config.setId(entity.getId());
        config.setGroupCode(entity.getGroupCode());
        config.setName(entity.getName());
        config.setDescription(entity.getDescription());
        config.setAppCode(entity.getAppCode());
        config.setTargetInterfaceCode(entity.getTargetInterfaceCode());
        config.setSteps(parseSteps(entity.getStepsJson()));
        config.setSearchKeywords(entity.getSearchKeywords());
        config.setExamples(parseExamples(entity.getExamples()));
        config.setStatus(entity.getStatus());
        config.setVersion(entity.getVersion());
        config.setTenantCode(entity.getTenantCode());
        return config;
    }

    private AiInterfaceGroupVo toVo(AiInterfaceGroup entity, AiInterfaceGroupConfig config) {
        AiInterfaceGroupVo vo = new AiInterfaceGroupVo();
        vo.setId(config.getId());
        vo.setGroupCode(config.getGroupCode());
        vo.setName(config.getName());
        vo.setDescription(config.getDescription());
        vo.setAppCode(config.getAppCode());
        vo.setTargetInterfaceCode(config.getTargetInterfaceCode());
        vo.setSteps(config.getSteps());
        vo.setSearchKeywords(config.getSearchKeywords());
        vo.setExamples(config.getExamples());
        vo.setStatus(config.getStatus());
        vo.setVersion(config.getVersion());
        vo.setTenantCode(config.getTenantCode());
        vo.setCreateTime(entity.getCreateTime());
        vo.setModifiedTime(entity.getModifiedTime());

        List<AiInterfaceGroupStepVo> members = new ArrayList<>();
        int writeCount = 0;
        for (AiGroupStep step : config.getSteps()) {
            AiInterfaceGroupStepVo member = new AiInterfaceGroupStepVo();
            member.setStepNo(step.getStepNo());
            member.setStepKey(step.getStepKey());
            member.setRole(step.getRole());
            member.setInterfaceCode(step.getInterfaceCode());
            member.setNote(step.getNote());
            member.setParamHints(step.getParamHints());
            AiInterfaceConfig resolved = resolveInterface(config.getTenantCode(), step.getInterfaceCode(), false);
            if (resolved != null) {
                member.setName(resolved.getName());
                member.setAppCode(resolved.getAppCode());
                member.setHttpMethod(resolved.getHttpMethod());
                member.setRiskLevel(resolved.getRiskLevel());
                member.setStatus(resolved.getStatus());
                member.setWrite(resolved.isWrite());
                if (resolved.isWrite()) {
                    writeCount++;
                }
            } else {
                member.setWrite(false);
            }
            members.add(member);
            if (ROLE_TARGET.equalsIgnoreCase(StringUtils.defaultString(step.getRole()))) {
                AiInterfaceGroupVo.Target target = new AiInterfaceGroupVo.Target();
                target.setInterfaceCode(step.getInterfaceCode());
                if (resolved != null) {
                    target.setName(resolved.getName());
                    target.setAppCode(resolved.getAppCode());
                    target.setHttpMethod(resolved.getHttpMethod());
                    target.setRiskLevel(resolved.getRiskLevel());
                    target.setStatus(resolved.getStatus());
                }
                vo.setPrimaryTarget(target);
            }
        }
        vo.setMembers(members);
        vo.setWriteCount(writeCount);
        vo.setReadOnly(writeCount == 0);
        return vo;
    }

    private void apply(AiInterfaceGroup entity, AiInterfaceGroupConfig config) {
        entity.setGroupCode(config.getGroupCode().trim());
        entity.setName(config.getName().trim());
        entity.setDescription(config.getDescription().trim());
        entity.setAppCode(config.getAppCode().trim());
        entity.setTargetInterfaceCode(config.getTargetInterfaceCode().trim());
        entity.setStepsJson(JSON.toJSONString(config.getSteps()));
        entity.setSearchKeywords(StringUtils.trimToNull(config.getSearchKeywords()));
        entity.setExamples(config.getExamples() == null ? null : JSON.toJSONString(config.getExamples()));
        entity.setSearchText(buildSearchText(config));
        if (StringUtils.isNotBlank(config.getTenantCode())) {
            entity.setTenantCode(config.getTenantCode().trim());
        }
    }

    private void normalize(AiInterfaceGroupConfig config) {
        config.setGroupCode(StringUtils.trimToEmpty(config.getGroupCode()));
        config.setName(StringUtils.trimToEmpty(config.getName()));
        config.setDescription(StringUtils.trimToEmpty(config.getDescription()));
        config.setTargetInterfaceCode(StringUtils.trimToEmpty(config.getTargetInterfaceCode()));
        List<AiGroupStep> steps = config.getSteps() == null ? new ArrayList<>() : new ArrayList<>(config.getSteps());
        steps.sort(Comparator.comparing(step -> step == null || step.getStepNo() == null
                ? Integer.MAX_VALUE : step.getStepNo()));
        config.setSteps(steps);
    }

    /**
     * 归属应用默认取主目标接口 appCode；显式配置时保留并做格式校验。
     */
    private void normalize(AiInterfaceGroupConfig config, String tenantCode) {
        if (StringUtils.isBlank(config.getAppCode())) {
            AiInterfaceConfig target = resolveInterface(tenantCode, config.getTargetInterfaceCode(), false);
            if (target != null) {
                config.setAppCode(target.getAppCode());
            }
        }
        config.setAppCode(StringUtils.trimToEmpty(config.getAppCode()));
    }

    private String buildSearchText(AiInterfaceGroupConfig config) {
        StringBuilder sb = new StringBuilder();
        sb.append(StringUtils.defaultString(config.getName())).append(' ')
                .append(StringUtils.defaultString(config.getDescription())).append(' ')
                .append(StringUtils.defaultString(config.getSearchKeywords())).append(' ');
        if (config.getExamples() != null) {
            config.getExamples().forEach(example -> sb.append(example).append(' '));
        }
        return sb.toString().trim();
    }

    private boolean matchesKeyword(AiInterfaceGroupConfig config, String keyword) {
        if (StringUtils.containsIgnoreCase(config.getGroupCode(), keyword)
                || StringUtils.containsIgnoreCase(config.getName(), keyword)
                || StringUtils.containsIgnoreCase(config.getDescription(), keyword)) {
            return true;
        }
        List<AiGroupStep> steps = config.getSteps() == null ? List.of() : config.getSteps();
        for (AiGroupStep step : steps) {
            AiInterfaceConfig member = resolveInterface(config.getTenantCode(), step.getInterfaceCode(), false);
            if (member != null && StringUtils.containsIgnoreCase(member.getName(), keyword)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 解析接口配置：跨租户读取，再校验在目标租户可见范围内（本租户 + public + default）。
     */
    public AiInterfaceConfig resolveInterface(String tenantCode, String interfaceCode, boolean publishedOnly) {
        String code = StringUtils.trimToEmpty(interfaceCode);
        if (code.isEmpty()) {
            return null;
        }
        AiInterface entity = TenantUtil.callAsSystem(() -> interfaceDao.queryByCode(code));
        if (entity == null) {
            return null;
        }
        String tenant = StringUtils.defaultIfBlank(tenantCode, TenantUtil.DEFAULT_TENANT_CODE);
        String resourceTenant = StringUtils.defaultIfBlank(entity.getTenantCode(), TenantUtil.DEFAULT_TENANT_CODE);
        boolean visible = tenant.equals(resourceTenant)
                || TenantUtil.PUBLIC_TENANT_CODE.equals(resourceTenant)
                || TenantUtil.DEFAULT_TENANT_CODE.equals(resourceTenant);
        if (!visible) {
            return null;
        }
        if (publishedOnly && !"PUBLISHED".equalsIgnoreCase(entity.getStatus())) {
            return null;
        }
        return interfaceService.toConfig(entity);
    }

    private List<AiGroupStep> parseSteps(String json) {
        if (StringUtils.isBlank(json)) {
            return new ArrayList<>();
        }
        try {
            List<AiGroupStep> steps = JSON.parseArray(json, AiGroupStep.class);
            return steps == null ? new ArrayList<>() : steps;
        } catch (Exception e) {
            throw schemaError("steps_json 解析失败：" + e.getMessage());
        }
    }

    private List<String> parseExamples(String json) {
        if (StringUtils.isBlank(json)) {
            return new ArrayList<>();
        }
        try {
            List<String> examples = JSON.parseArray(json, String.class);
            return examples == null ? new ArrayList<>() : examples;
        } catch (Exception e) {
            throw schemaError("examples 解析失败：" + e.getMessage());
        }
    }

    private NwaySystemException schemaError(String message) {
        return new NwaySystemException(AiErrors.SCHEMA_ERROR + "：" + message);
    }
}
