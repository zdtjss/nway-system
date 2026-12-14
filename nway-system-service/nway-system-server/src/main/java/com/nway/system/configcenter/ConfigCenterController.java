package com.nway.system.configcenter;

import com.nway.system.authorization.annotation.RequiresPermission;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.common.web.Result;
import com.nway.system.configcenter.web.model.ConfigImportRequest;
import com.nway.system.configcenter.web.model.ConfigImportResult;
import com.nway.system.configcenter.web.model.ConfigItemVo;
import com.nway.system.configcenter.web.model.ConfigResetRequest;
import com.nway.system.configcenter.web.model.ConfigSaveRequest;
import com.nway.system.configcenter.web.model.ConfigSourceSwitchRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 配置中心管理端接口。
 *
 * @author nway
 */
@RequiresPermission(resource = "config_center")
@RestController
@RequestMapping("configCenter")
public class ConfigCenterController {

    private final ConfigCenterService configCenterService;

    public ConfigCenterController(ConfigCenterService configCenterService) {
        this.configCenterService = configCenterService;
    }

    /**
     * 配置列表；传 group 时只返回该分组的配置项，供管理端按页签懒加载。
     */
    @RequiresPermission(action = "view")
    @GetMapping("list")
    public Result<List<ConfigItemVo>> list(@RequestParam(required = false) String group) {
        return Result.ok(configCenterService.list(group));
    }

    @RequiresPermission(action = {"create", "edit"})
    @PostMapping("save")
    public Result<Boolean> save(@RequestBody ConfigSaveRequest request) {
        assertSuperAdmin();
        return Result.ok(configCenterService.save(request));
    }

    @RequiresPermission(action = "edit")
    @PostMapping("reset")
    public Result<Void> reset(@RequestBody ConfigResetRequest request) {
        assertSuperAdmin();
        configCenterService.reset(request == null ? null : request.configKey());
        return Result.ok();
    }

    @RequiresPermission(action = {"create", "edit"})
    @PostMapping("importEnv")
    public Result<ConfigImportResult> importEnv(@RequestBody(required = false) ConfigImportRequest request) {
        assertSuperAdmin();
        return Result.ok(configCenterService.importEnv(request != null && request.force()));
    }

    @RequiresPermission(action = "edit")
    @PostMapping("reload")
    public Result<ConfigSourceStatus> reload() {
        assertSuperAdmin();
        return Result.ok(configCenterService.reload());
    }

    @RequiresPermission(action = "view")
    @GetMapping("source/status")
    public Result<ConfigSourceStatus> status() {
        return Result.ok(configCenterService.status());
    }

    @RequiresPermission(action = "edit")
    @PostMapping("source/switch")
    public Result<ConfigSourceStatus> switchSource(@RequestBody ConfigSourceSwitchRequest request) {
        assertSuperAdmin();
        return Result.ok(configCenterService.switchSource(request == null ? null : request.source()));
    }

    /**
     * 平台全局配置仅超级管理员可写；资源授权用于读权限与授权可见性。
     */
    private static void assertSuperAdmin() {
        if (!TenantUtil.isSuperAdmin()) {
            throw new NwaySystemException(403, "仅超级管理员可操作配置中心");
        }
    }
}
