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

    @GetMapping("list")
    public Result<List<ConfigItemVo>> list() {
        return Result.ok(configCenterService.list());
    }

    @PostMapping("save")
    public Result<Boolean> save(@RequestBody ConfigSaveRequest request) {
        assertSuperAdmin();
        return Result.ok(configCenterService.save(request));
    }

    @PostMapping("reset")
    public Result<Void> reset(@RequestBody ConfigResetRequest request) {
        assertSuperAdmin();
        configCenterService.reset(request == null ? null : request.configKey());
        return Result.ok();
    }

    @PostMapping("importEnv")
    public Result<ConfigImportResult> importEnv(@RequestBody(required = false) ConfigImportRequest request) {
        assertSuperAdmin();
        return Result.ok(configCenterService.importEnv(request != null && request.force()));
    }

    @PostMapping("reload")
    public Result<ConfigSourceStatus> reload() {
        assertSuperAdmin();
        return Result.ok(configCenterService.reload());
    }

    @GetMapping("source/status")
    public Result<ConfigSourceStatus> status() {
        return Result.ok(configCenterService.status());
    }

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
