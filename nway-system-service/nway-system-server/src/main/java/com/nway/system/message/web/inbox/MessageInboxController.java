package com.nway.system.message.web.inbox;

import com.nway.system.common.security.PublicApi;
import com.nway.system.common.web.PageVo;
import com.nway.system.common.web.Result;
import com.nway.system.message.application.inbox.MessageInboxService;
import com.nway.system.message.web.model.MessagePollingResultVO;
import com.nway.system.message.web.model.MessageQuery;
import com.nway.system.message.web.model.MessageVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 个人消息接口：登录用户仅能操作本人数据（userId 只从登录上下文获取）。
 */
@PublicApi(reason = "个人消息接口，登录用户仅可操作本人数据")
@RestController
@RequestMapping("message")
@RequiredArgsConstructor
public class MessageInboxController {

    private final MessageInboxService inboxService;

    @GetMapping("/list")
    public Result<PageVo<MessageVO>> getPersonalMessages(MessageQuery query) {
        return Result.ok(inboxService.getPersonalMessages(query));
    }

    /**
     * 待弹窗提醒 + 未读数（只读，不消费 is_new）。
     */
    @GetMapping("/polling")
    public Result<MessagePollingResultVO> polling() {
        return Result.ok(inboxService.getPolling());
    }

    /**
     * 弹窗展示确认：清除待弹窗标记。
     */
    @PostMapping("/polling/ack")
    public Result<Integer> ack(@RequestParam(required = false) String receiverId,
                               @RequestParam(required = false) List<String> receiverIds) {
        return Result.ok(inboxService.ack(receiverId, receiverIds));
    }

    @PostMapping("/read")
    public Result<Void> markAsRead(@RequestParam String receiveId) {
        inboxService.markAsRead(receiveId);
        return Result.ok();
    }

    @PostMapping("/readAll")
    public Result<Integer> markAllRead() {
        return Result.ok(inboxService.markAllRead());
    }

    @PostMapping("/resend")
    public Result<Void> resend(@RequestParam String messageId,
                               @RequestParam String receiverId,
                               @RequestParam String channel) {
        inboxService.resend(messageId, receiverId, channel);
        return Result.ok();
    }
}
