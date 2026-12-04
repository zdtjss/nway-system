package com.nway.system.configcenter;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;

/**
 * 配置变更广播订阅：收到其它实例的 hash 后按需重载本地快照。
 *
 * @author nway
 */
@Slf4j
@Component
public class ConfigChangeSubscriber implements MessageListener {

    private final RedisMessageListenerContainer listenerContainer;
    private final ConfigSourceManager configSourceManager;

    public ConfigChangeSubscriber(RedisMessageListenerContainer listenerContainer,
                                  ConfigSourceManager configSourceManager) {
        this.listenerContainer = listenerContainer;
        this.configSourceManager = configSourceManager;
    }

    @PostConstruct
    public void subscribe() {
        listenerContainer.addMessageListener(this, new ChannelTopic(ConfigChangePublisher.CHANNEL));
        log.info("已订阅配置变更通道: {}", ConfigChangePublisher.CHANNEL);
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            String body = new String(message.getBody()).replace("\"", "").trim();
            if (body.isEmpty()) {
                return;
            }
            int separator = body.indexOf('|');
            String source = separator >= 0 ? body.substring(0, separator) : null;
            String hash = separator >= 0 ? body.substring(separator + 1) : body;
            configSourceManager.onBroadcast(source, hash);
            log.debug("收到配置变更广播 source={} hash={}，本地快照已校验", source, hash);
        } catch (Exception e) {
            log.warn("处理配置变更广播失败：{}", e.getMessage());
        }
    }
}
