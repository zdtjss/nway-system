package com.nway.system.message.web.admin;

import com.nway.system.authorization.annotation.RequiresPermission;
import com.nway.system.common.web.PageVo;
import com.nway.system.common.web.Result;
import com.nway.system.message.application.template.MessageTemplateService;
import com.nway.system.message.web.model.MessageTemplateQuery;
import com.nway.system.message.web.model.MessageTemplateSaveRequest;
import com.nway.system.message.web.model.MessageTemplateVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 消息模板管理：复用 message 资源动作（view/create/edit/delete）。
 */
@RequiresPermission(resource = "message")
@RestController
@RequestMapping("message/template")
@RequiredArgsConstructor
public class MessageTemplateController {

    private final MessageTemplateService templateService;

    @RequiresPermission(action = "view")
    @GetMapping("/list")
    public Result<PageVo<MessageTemplateVO>> list(MessageTemplateQuery query) {
        return Result.ok(templateService.queryPage(query));
    }

    @RequiresPermission(action = "view")
    @GetMapping("/detail")
    public Result<MessageTemplateVO> detail(@RequestParam String id) {
        return Result.ok(templateService.detail(id));
    }

    @RequiresPermission(action = "create")
    @PostMapping("/create")
    public Result<String> create(@RequestBody MessageTemplateSaveRequest request) {
        return Result.ok(templateService.create(request));
    }

    @RequiresPermission(action = "edit")
    @PostMapping("/update")
    public Result<Void> update(@RequestBody MessageTemplateSaveRequest request) {
        templateService.update(request);
        return Result.ok();
    }

    @RequiresPermission(action = "edit")
    @PostMapping("/toggle")
    public Result<Void> toggle(@RequestParam String id, @RequestParam String status) {
        templateService.toggle(id, status);
        return Result.ok();
    }

    @RequiresPermission(action = "delete")
    @PostMapping("/delete")
    public Result<Void> delete(@RequestParam String id) {
        templateService.delete(id);
        return Result.ok();
    }
}
