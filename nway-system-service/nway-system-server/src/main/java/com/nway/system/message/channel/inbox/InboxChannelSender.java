package com.nway.system.message.channel.inbox;

import com.nway.system.message.channel.MessageChannelSender;
import com.nway.system.message.domain.DeliveryRequest;
import com.nway.system.message.domain.DeliveryResult;
import com.nway.system.message.domain.MessageChannel;
import org.springframework.stereotype.Component;

/**
 * 站内信渠道：消息与接收人已在事务内落库，无外部 IO。
 */
@Component
public class InboxChannelSender implements MessageChannelSender {

    @Override
    public MessageChannel channel() {
        return MessageChannel.INBOX;
    }

    @Override
    public void validateRecipient(DeliveryRequest request) {
        // 接收人已在解析阶段校验存在且有效
    }

    @Override
    public DeliveryResult send(DeliveryRequest request) {
        return DeliveryResult.success(provider(), null);
    }
}
