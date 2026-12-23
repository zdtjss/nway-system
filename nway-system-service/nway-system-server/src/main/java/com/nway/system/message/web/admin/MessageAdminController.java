package com.nway.system.message.web.admin;

import com.nway.system.authorization.annotation.RequiresPermission;
import com.nway.system.common.web.PageVo;
import com.nway.system.common.web.Result;
import com.nway.system.message.api.SendMessageDto;
import com.nway.system.message.api.SendMessageResult;
import com.nway.system.message.application.admin.MessageAdminService;
import com.nway.system.message.web.model.MessageChannelVO;
import com.nway.system.message.web.model.MessageDetailVO;
import com.nway.system.message.web.model.MessageManageVO;
import com.nway.system.message.web.model.MessageQuery;
import com.nway.system.message.web.model.MessageSendLogVO;
import com.nway.system.message.web.model.TargetDeptVO;
import com.nway.system.message.web.model.TargetPreviewRequest;
import com.nway.system.message.web.model.TargetPreviewVO;
import com.nway.system.message.web.model.TargetRoleVO;
import com.nway.system.message.web.model.TargetUserVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理端消息中心：受众预览、草稿、提交发送、检索、详情、日志、重发、撤回、删除草稿。
 */
@RequiresPermission(resource = "message")
@RestController
@RequestMapping("message/manage")
@RequiredArgsConstructor
public class MessageAdminController {

    private final MessageAdminService adminService;

    @RequiresPermission(action = {"view", "create", "edit"})
    @GetMapping("/channels")
    public Result<List<MessageChannelVO>> channels() {
        return Result.ok(adminService.getChannelCatalog());
    }

    @RequiresPermission(action = {"view", "create", "edit"})
    @GetMapping("/target/depts")
    public Result<List<TargetDeptVO>> targetDepts() {
        return Result.ok(adminService.getTargetDeptTree());
    }

    @RequiresPermission(action = {"view", "create", "edit"})
    @GetMapping("/target/users")
    public Result<List<TargetUserVO>> targetUsers(@RequestParam(required = false) String keyword,
                                                  @RequestParam(required = false) String deptId) {
        return Result.ok(adminService.searchTargetUsers(keyword, deptId));
    }

    @RequiresPermission(action = {"view", "create", "edit"})
    @GetMapping("/target/roles")
    public Result<List<TargetRoleVO>> targetRoles(@RequestParam(required = false) String keyword) {
        return Result.ok(adminService.searchTargetRoles(keyword));
    }

    @RequiresPermission(action = {"view", "create", "edit"})
    @PostMapping("/preview")
    public Result<TargetPreviewVO> preview(@RequestBody TargetPreviewRequest request) {
        return Result.ok(adminService.preview(request));
    }

    @RequiresPermission(action = "create")
    @PostMapping("/save")
    public Result<String> saveDraft(@RequestBody SendMessageDto request) {
        return Result.ok(adminService.createDraft(request));
    }

    @RequiresPermission(action = "edit")
    @PostMapping("/draft/update")
    public Result<Void> updateDraft(@RequestParam String messageId, @RequestBody SendMessageDto request) {
        adminService.updateDraft(messageId, request);
        return Result.ok();
    }

    @RequiresPermission(action = "create")
    @PostMapping("/send")
    public Result<SendMessageResult> send(@RequestParam(required = false) String messageId,
                                          @RequestBody(required = false) SendMessageDto request) {
        return Result.ok(adminService.submitSend(messageId, request));
    }

    @RequiresPermission(action = "view")
    @GetMapping("/list")
    public Result<PageVo<MessageManageVO>> list(MessageQuery query) {
        return Result.ok(adminService.getManageList(query));
    }

    @RequiresPermission(action = "view")
    @GetMapping("/detail")
    public Result<MessageDetailVO> detail(@RequestParam String messageId) {
        return Result.ok(adminService.getDetail(messageId));
    }

    @RequiresPermission(action = "view")
    @GetMapping("/sendLog")
    public Result<List<MessageSendLogVO>> sendLog(@RequestParam String messageId) {
        return Result.ok(adminService.getSendLogs(messageId));
    }

    @RequiresPermission(action = "edit")
    @PostMapping("/resend")
    public Result<Integer> resend(@RequestParam String messageId,
                                  @RequestParam(required = false) String receiverId,
                                  @RequestParam(required = false) String channel) {
        return Result.ok(adminService.resendFailed(messageId, receiverId, channel));
    }

    @RequiresPermission(action = "delete")
    @PostMapping("/revoke")
    public Result<Void> revoke(@RequestParam String messageId) {
        adminService.revoke(messageId);
        return Result.ok();
    }

    @RequiresPermission(action = "delete")
    @PostMapping("/delete")
    public Result<Void> deleteDraft(@RequestParam String messageId) {
        adminService.deleteDraft(messageId);
        return Result.ok();
    }
}
