package com.nway.system.configcenter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 配置广播订阅：解析 source|hash 并驱动同源重载。
 */
class ConfigChangeSubscriberTest {

    @Test
    @DisplayName("广播消息解析 source 与 hash")
    void parsesSourceAndHash() {
        RedisMessageListenerContainer container = mock(RedisMessageListenerContainer.class);
        ConfigSourceManager manager = mock(ConfigSourceManager.class);
        ConfigChangeSubscriber subscriber = new ConfigChangeSubscriber(container, manager);
        Message message = mock(Message.class);
        when(message.getBody()).thenReturn("env|abc123".getBytes(StandardCharsets.UTF_8));

        subscriber.onMessage(message, null);

        verify(manager).onBroadcast("env", "abc123");
    }

    @Test
    @DisplayName("兼容无 source 的旧消息")
    void parsesLegacyMessage() {
        RedisMessageListenerContainer container = mock(RedisMessageListenerContainer.class);
        ConfigSourceManager manager = mock(ConfigSourceManager.class);
        ConfigChangeSubscriber subscriber = new ConfigChangeSubscriber(container, manager);
        Message message = mock(Message.class);
        when(message.getBody()).thenReturn("\"hash-only\"".getBytes(StandardCharsets.UTF_8));

        subscriber.onMessage(message, null);

        verify(manager).onBroadcast(null, "hash-only");
    }
}
