package com.nway.system.message.channel;

import com.nway.system.message.domain.MessageChannel;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 渠道发送器注册表：按 {@link MessageChannel} 索引，调度器与业务层不出现渠道 if/else。
 * <p>
 * 启动时校验每个渠道枚举都有且仅有一个实现（fail-fast）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChannelSenderRegistry {

    private final List<MessageChannelSender> senders;

    private Map<MessageChannel, MessageChannelSender> senderMap = Collections.emptyMap();

    @PostConstruct
    public void init() {
        Map<MessageChannel, MessageChannelSender> map = new EnumMap<>(MessageChannel.class);
        for (MessageChannelSender sender : senders) {
            MessageChannel channel = sender.channel();
            MessageChannelSender previous = map.put(channel, sender);
            if (previous != null) {
                throw new IllegalStateException("渠道发送器重复注册: " + channel.getCode());
            }
        }
        for (MessageChannel channel : MessageChannel.values()) {
            if (!map.containsKey(channel)) {
                throw new IllegalStateException("缺少渠道发送器: " + channel.getCode());
            }
        }
        this.senderMap = Collections.unmodifiableMap(map);
        log.info("消息渠道发送器注册完成: {}", map.keySet());
    }

    public MessageChannelSender require(MessageChannel channel) {
        MessageChannelSender sender = senderMap.get(channel);
        if (sender == null) {
            throw new IllegalStateException("未注册渠道发送器: " + channel.getCode());
        }
        return sender;
    }

    public Collection<MessageChannelSender> all() {
        return senderMap.values();
    }
}
