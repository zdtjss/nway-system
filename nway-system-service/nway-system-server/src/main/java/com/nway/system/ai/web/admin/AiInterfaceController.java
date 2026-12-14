package com.nway.system.ai.web.admin;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.nway.system.tenant.service.TenantNameResolver;
import com.nway.system.tenant.service.TenantService;
import com.nway.system.ai.service.AiInterfacePermissionService;
import com.nway.system.ai.service.AiInterfaceGroupService;
import com.nway.system.ai.service.AiInterfaceService;
import com.nway.system.ai.domain.AiInterfaceConfig;
import com.nway.system.ai.web.model.AiInterfaceVo;
import com.nway.system.ai.domain.AiInvokeResult;
import com.nway.system.authorization.annotation.RequiresPermission;
import com.nway.system.authorization.service.grant.AuthorizationGuard;
import com.nway.system.tenant.web.model.TenantDto;
import com.nway.system.common.web.Result;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.util.ConverterUtil;
import com.nway.system.portal.dao.AppDao;
import com.nway.system.portal.web.model.AppVo;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 接口元数据管理：CRUD、发布/下线、批量导入导出。
 *
 * @author nway
 */
@RequiresPermission(resource = "ai_interface")
@RestController
@RequestMapping("ai/interfaces")
public class AiInterfaceController {

    private final AiInterfaceService interfaceService;

    private final AiInterfaceGroupService groupService;

    private final AiInterfacePermissionService permissionService;

    private final AppDao appDao;

    private final TenantService tenantService;

    private final TenantNameResolver tenantNameResolver;

    private final AuthorizationGuard authorizationGuard;

    public AiInterfaceController(AiInterfaceService interfaceService,
                                 AiInterfaceGroupService groupService,
                                 AiInterfacePermissionService permissionService,
                                 AppDao appDao,
                                 TenantService tenantService,
                                 TenantNameResolver tenantNameResolver,
                                 AuthorizationGuard authorizationGuard) {
        this.interfaceService = interfaceService;
        this.groupService = groupService;
        this.permissionService = permissionService;
        this.appDao = appDao;
        this.tenantService = tenantService;
        this.tenantNameResolver = tenantNameResolver;
        this.authorizationGuard = authorizationGuard;
    }

    /**
     * 应用下拉选项：复用系统「应用」登记表（sys_app）。
     * <p>
     * 这里只读取应用的后端地址用于接口调用，不要求该应用配置菜单。
     * 数据层已按当前用户可读租户过滤，公共租户（public）下的应用即「公共应用」。
     */
    @RequiresPermission(action = "view")
    @GetMapping("apps")
    public Result<List<AppVo>> listApps() {
        List<AppVo> apps = ConverterUtil.convert(appDao.queryByStatus("using"), AppVo.class);
        Map<String, String> tenantNames = tenantNameResolver.resolveNames(apps.stream().map(AppVo::getTenantCode).toList());
        apps.forEach(app -> app.setTenantName(tenantNames.getOrDefault(app.getTenantCode(), "")));
        return Result.ok(apps);
    }

    /**
     * 归属租户下拉：仅返回当前用户可管理的租户。
     * <p>
     * 超管为全部启用租户；管理员为授权租户；普通用户为本租户。
     * 公共租户 public 仅在其被显式授权（或超管）时出现，与保存时的写守卫一致。
     */
    @RequiresPermission(action = "view")
    @GetMapping("tenants")
    public Result<List<TenantDto>> listTenants() {
        return Result.ok(tenantService.queryManageable());
    }

    @RequiresPermission(action = "view")
    @GetMapping
    public Result<List<AiInterfaceVo>> list(@RequestParam(required = false) String status,
                                            @RequestParam(required = false) String keyword,
                                            @RequestParam(required = false) String appCode,
                                            @RequestParam(required = false) String tenantCode) {
        return Result.ok(interfaceService.list(status, keyword, appCode, tenantCode));
    }

    @RequiresPermission(action = "view")
    @GetMapping("{id}")
    public Result<AiInterfaceVo> get(@PathVariable String id) {
        return Result.ok(interfaceService.getById(id));
    }

    /**
     * 建组适配性：返回主目标接口「完全由用户填写」的必填字段数与提示阈值。
     * <p>
     * 超过阈值时仅作提示，不阻断建组/发布；由模型在对话中引导用户到业务页面办理。
     */
    @RequiresPermission(action = "view")
    @GetMapping("{id}/group-eligibility")
    public Result<Map<String, Object>> groupEligibility(@PathVariable String id) {
        return Result.ok(groupService.eligibility(id));
    }

    @RequiresPermission(action = {"create", "edit"})
    @PostMapping
    public Result<AiInterfaceVo> save(@RequestBody AiInterfaceConfig config) {
        return Result.ok(interfaceService.save(config));
    }

    @RequiresPermission(resource = "ai_interface", action = "publish")
    @PostMapping("{id}/publish")
    public Result<Void> publish(@PathVariable String id) {
        interfaceService.publish(id);
        return Result.ok();
    }

    @RequiresPermission(resource = "ai_interface", action = "offline")
    @PostMapping("{id}/offline")
    public Result<Void> offline(@PathVariable String id) {
        interfaceService.offline(id);
        return Result.ok();
    }

    /**
     * 接口权限详情：访问模式、资源码与已授权主体（含 ai:* 分组授权）。
     */
    @RequiresPermission(action = "view")
    @GetMapping("{id}/permissions")
    public Result<AiInterfacePermissionService.PermissionDetail> permissions(@PathVariable String id) {
        return Result.ok(permissionService.detail(id));
    }

    /**
     * 保存接口权限：{@code grants} 仅作用于当前接口；{@code allGrants} 必须使用平台级接口。
     */
    @RequiresPermission(action = "grant")
    @PutMapping("{id}/permissions")
    public Result<AiInterfacePermissionService.PermissionDetail> savePermissions(
            @PathVariable String id, @RequestBody(required = false) PermissionsRequest request) {
        if (request != null && request.allGrants() != null) {
            throw new NwaySystemException(400, "全部 AI 接口授权请使用平台级接口 PUT /ai/interfaces/permissions/all");
        }
        permissionService.save(id,
                request == null ? null : request.accessMode(),
                request == null ? null : request.grants());
        interfaceService.invalidateCache();
        return Result.ok(permissionService.detail(id));
    }

    /**
     * 保存"全部 AI 接口"分组授权（平台级，仅平台管理员可用）。
     */
    @RequiresPermission(resource = "ai_interface", action = "grant_global")
    @PutMapping("permissions/all")
    public Result<Void> saveGlobalPermissions(@RequestBody(required = false) List<AiInterfacePermissionService.GrantPayload> allGrants) {
        permissionService.saveGlobalGrants(allGrants);
        interfaceService.invalidateCache();
        return Result.ok();
    }

    /**
     * 权限诊断：某工号为什么能/不能调用该接口。
     */
    @RequiresPermission(action = "view")
    @GetMapping("{id}/permissions/check")
    public Result<AiInterfacePermissionService.PermissionCheck> checkPermission(@PathVariable String id, @RequestParam String employeeId) {
        return Result.ok(permissionService.check(employeeId, id));
    }

    /**
     * 保存前影响面预览：授权主体覆盖的去重工号数。
     */
    @RequiresPermission(action = "grant")
    @PostMapping("{id}/permissions/preview")
    public Result<AiInterfacePermissionService.PermissionPreview> previewPermissions(
            @PathVariable String id, @RequestBody(required = false) PermissionsRequest request) {

        return Result.ok(permissionService.preview(
                request == null ? null : request.grants(),
                request == null ? null : request.allGrants()));
    }

    /**
     * 调用测试：body 形如 {@code {"args": {...}}}，参数按 inputSchema 校验后发往目标应用。
     */
    @RequiresPermission(resource = "ai_interface", action = "execute")
    @SuppressWarnings("unchecked")
    @PostMapping("{id}/test")
    public Result<AiInvokeResult> test(@PathVariable String id, @RequestBody(required = false) Map<String, Object> body) {
        Object args = body == null ? null : body.get("args");
        Map<String, Object> values = args instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
        boolean confirm = body != null && Boolean.TRUE.equals(body.get("confirm"));
        return Result.ok(interfaceService.testInvoke(id, values, confirm));
    }

    @RequiresPermission(action = "delete")
    @DeleteMapping("{id}")
    public Result<Void> delete(@PathVariable String id) {
        interfaceService.delete(id);
        return Result.ok();
    }

    /**
     * 导入：支持单个对象、数组，或 {@code {"version":"2.0","interfaces":[...]}}。
     * <p>
     * 导入是独立高危动作，不能由 create/edit 顺带放行。
     */
    @RequiresPermission(resource = "ai_interface", action = "import")
    @PostMapping(value = "import", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Result<Map<String, Object>> importConfigs(@RequestBody String body) {
        List<AiInterfaceConfig> configs;
        try {
            String trimmed = body == null ? "" : body.trim();
            if (trimmed.startsWith("[")) {
                configs = JSON.parseArray(trimmed, AiInterfaceConfig.class);
            } else {
                JSONObject root = JSON.parseObject(trimmed);
                JSONArray array = root.getJSONArray("interfaces");
                configs = array == null ? List.of() : array.toJavaList(AiInterfaceConfig.class);
            }
        } catch (Exception e) {
            throw new NwaySystemException("导入 JSON 解析失败：" + e.getMessage());
        }
        if (configs.isEmpty()) {
            throw new NwaySystemException("导入内容为空");
        }
        List<String> errors = new ArrayList<>();
        int saved = 0;
        for (AiInterfaceConfig config : configs) {
            try {
                // 导入只生成草稿，发布必须由人工审核后单独操作
                config.setStatus("DRAFT");
                interfaceService.save(config);
                saved++;
            } catch (Exception e) {
                errors.add(config.getInterfaceCode() + "：" + e.getMessage());
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", configs.size());
        result.put("saved", saved);
        result.put("errors", errors);
        return Result.ok(result);
    }

    /**
     * 导出全部接口配置。
     * <p>
     * 导出是独立高危动作（{@code export}），不再由 {@code view} 顺带放行；
     * 请求头凭据明文仅在显式持有 {@code export_secret}（默认仅超管）时下发，否则打码。
     */
    @RequiresPermission(resource = "ai_interface", action = "export")
    @GetMapping("export")
    public Result<Map<String, Object>> exportConfigs() {
        boolean includeSecrets = authorizationGuard.allows("nway-system", "ai_interface", "export_secret");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("version", "2.0");
        result.put("interfaces", interfaceService.exportAll(includeSecrets));
        return Result.ok(result);
    }

    /** 权限保存请求体。 */
    public record PermissionsRequest(String accessMode,
                                     List<AiInterfacePermissionService.GrantPayload> grants,
                                     List<AiInterfacePermissionService.GrantPayload> allGrants) {
    }
}
