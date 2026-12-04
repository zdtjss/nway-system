package com.nway.system.jwt;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;

/**
 * JWT 密钥版本广播订阅：收到其它实例的版本变更后重载本地快照。
 *
 * @author nway
 */
@Slf4j
@Component
public class JwtKeyVersionSubscriber implements MessageListener {

    private final RedisMessageListenerContainer listenerContainer;
    private final JwtKeyProvider keyProvider;

    public JwtKeyVersionSubscriber(RedisMessageListenerContainer listenerContainer,
                                   JwtKeyProvider keyProvider) {
        this.listenerContainer = listenerContainer;
        this.keyProvider = keyProvider;
    }

    @PostConstruct
    public void subscribe() {
        listenerContainer.addMessageListener(this, new ChannelTopic(JwtKeyVersionPublisher.CHANNEL));
        log.info("已订阅 JWT 密钥版本通道: {}", JwtKeyVersionPublisher.CHANNEL);
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            String body = new String(message.getBody()).replace("\"", "").trim();
            if (body.isEmpty()) {
                return;
            }
            keyProvider.reload();
            log.debug("收到 JWT 密钥版本广播 {}，本地快照已重载", body);
        } catch (Exception e) {
            log.warn("处理 JWT 密钥版本广播失败：{}", e.getMessage());
        }
    }
}
