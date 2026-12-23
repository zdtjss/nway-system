package com.nway.system.message.web.internal;

import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.common.web.Result;
import com.nway.system.message.api.SendMessageDto;
import com.nway.system.message.api.SendMessageResult;
import com.nway.system.message.application.send.MessageSendService;
import com.nway.system.message.application.send.SenderContext;
import com.nway.system.message.config.MessageConfigService;
import com.nway.system.message.domain.MessageChannel;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * 平台内部服务接口：消息发送。
 * <p>
 * 仅供 workflow-engine 等平台内服务通过内部服务令牌调用，不对外暴露、不走开放平台。
 * 发送者取令牌主体（sub/name），租户取令牌租户；渠道按 {@code nway.internal.service.allowed-channels} 放开。
 */
@RestController
@RequestMapping("/internal/msg")
@RequiredArgsConstructor
public class InternalMsgController {

    private final MessageSendService sendService;
    private final MessageConfigService configService;

    /**
     * 发送消息，返回消息 ID。
     */
    @PostMapping("send")
    public Result<String> send(@RequestBody SendMessageDto request) {
        LoginUser user = LoginUserContext.current();
        Set<MessageChannel> allowed = resolveAllowedChannels();
        SenderContext sender = SenderContext.internal(user, allowed);
        SendMessageResult result = sendService.send(sender, request);
        return Result.ok(result.getMessageId());
    }

    private Set<MessageChannel> resolveAllowedChannels() {
        List<String> configured = configService.internalAllowedChannels();
        if (configured.contains("*")) {
            return EnumSet.allOf(MessageChannel.class);
        }
        Set<MessageChannel> allowed = EnumSet.noneOf(MessageChannel.class);
        for (String item : configured) {
            MessageChannel channel = MessageChannel.ofNullable(item);
            if (channel != null) {
                allowed.add(channel);
            }
        }
        return allowed;
    }
}
