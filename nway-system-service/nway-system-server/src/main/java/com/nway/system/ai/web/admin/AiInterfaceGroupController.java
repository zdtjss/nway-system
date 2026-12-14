package com.nway.system.ai.web.admin;

import com.nway.system.ai.domain.AiInterfaceGroupConfig;
import com.nway.system.ai.service.AiInterfaceGroupService;
import com.nway.system.ai.web.model.AiInterfaceGroupVo;
import com.nway.system.authorization.annotation.RequiresPermission;
import com.nway.system.common.web.Result;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * AI 业务能力组管理：CRUD、发布/下线、发布检查。
 * <p>
 * 权限复用 {@code ai_interface} 资源，不新增组级授权体系。
 *
 * @author nway
 */
@RequiresPermission(resource = "ai_interface")
@RestController
@RequestMapping("ai/interface-groups")
public class AiInterfaceGroupController {

    private final AiInterfaceGroupService groupService;

    public AiInterfaceGroupController(AiInterfaceGroupService groupService) {
        this.groupService = groupService;
    }

    @RequiresPermission(action = "view")
    @GetMapping
    public Result<List<AiInterfaceGroupVo>> list(@RequestParam(required = false) String status,
                                                 @RequestParam(required = false) String keyword,
                                                 @RequestParam(required = false) String appCode,
                                                 @RequestParam(required = false) String tenantCode) {
        return Result.ok(groupService.list(status, keyword, appCode, tenantCode));
    }

    @RequiresPermission(action = "view")
    @GetMapping("{id}")
    public Result<AiInterfaceGroupVo> get(@PathVariable String id) {
        return Result.ok(groupService.getById(id));
    }

    @RequiresPermission(action = {"create", "edit"})
    @PostMapping
    public Result<AiInterfaceGroupVo> save(@RequestBody AiInterfaceGroupConfig config) {
        return Result.ok(groupService.save(config));
    }

    @RequiresPermission(resource = "ai_interface", action = "publish")
    @PostMapping("{id}/publish")
    public Result<Void> publish(@PathVariable String id) {
        groupService.publish(id);
        return Result.ok();
    }

    @RequiresPermission(resource = "ai_interface", action = "offline")
    @PostMapping("{id}/offline")
    public Result<Void> offline(@PathVariable String id) {
        groupService.offline(id);
        return Result.ok();
    }

    @RequiresPermission(resource = "ai_interface", action = "delete")
    @DeleteMapping("{id}")
    public Result<Void> delete(@PathVariable String id) {
        groupService.delete(id);
        return Result.ok();
    }

    /**
     * 发布检查清单：结构错误、成员发布态、写接口约束、字段阈值与权限覆盖提示。
     */
    @RequiresPermission(action = "view")
    @GetMapping("{id}/publish-check")
    public Result<Map<String, Object>> publishCheck(@PathVariable String id) {
        return Result.ok(groupService.publishCheck(id));
    }

    /**
     * 权限覆盖诊断：按「角色 × 成员接口」展示组内接口的角色授权矩阵。
     */
    @RequiresPermission(action = "view")
    @GetMapping("{id}/permission-coverage")
    public Result<Map<String, Object>> permissionCoverage(@PathVariable String id) {
        return Result.ok(groupService.permissionCoverage(id));
    }

    /**
     * 反查：哪些接口组引用了该接口（主目标或支撑步骤）。
     */
    @RequiresPermission(action = "view")
    @GetMapping("by-interface")
    public Result<List<Map<String, Object>>> referencingGroups(@RequestParam String interfaceCode) {
        return Result.ok(groupService.referencingGroups(interfaceCode));
    }
}
