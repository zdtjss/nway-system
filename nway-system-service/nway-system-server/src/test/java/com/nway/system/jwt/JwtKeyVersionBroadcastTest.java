package com.nway.system.jwt;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * JWT 密钥版本广播：消息格式、版本键与订阅后重载。
 */
class JwtKeyVersionBroadcastTest {

    @Test
    @DisplayName("发布版本键与 scope|version 消息")
    void publishesVersionKeyAndMessage() {
        @SuppressWarnings("unchecked")
        RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, Object> valueOperations = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        JwtKeyVersionPublisher publisher = new JwtKeyVersionPublisher(redisTemplate);

        publisher.publish(JwtKeyScope.USER, 5L);

        verify(valueOperations).set("nway:jwt:key_version:USER", "5");
        verify(redisTemplate).convertAndSend(JwtKeyVersionPublisher.CHANNEL, "USER|5");
    }

    @Test
    @DisplayName("读取版本键失败返回 null 而不抛出")
    void currentVersionReturnsNullOnRedisFailure() {
        @SuppressWarnings("unchecked")
        RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
        when(redisTemplate.opsForValue()).thenThrow(new IllegalStateException("redis down"));
        JwtKeyVersionPublisher publisher = new JwtKeyVersionPublisher(redisTemplate);

        assertThat(publisher.currentVersion(JwtKeyScope.USER)).isNull();
    }

    @Test
    @DisplayName("订阅到广播后触发本地重载")
    void subscriberReloadsProvider() {
        RedisMessageListenerContainer container = mock(RedisMessageListenerContainer.class);
        JwtKeyProvider provider = mock(JwtKeyProvider.class);
        JwtKeyVersionSubscriber subscriber = new JwtKeyVersionSubscriber(container, provider);
        Message message = mock(Message.class);
        when(message.getBody()).thenReturn("USER|9".getBytes(StandardCharsets.UTF_8));

        subscriber.onMessage(message, null);

        verify(provider).reload();
    }
}
