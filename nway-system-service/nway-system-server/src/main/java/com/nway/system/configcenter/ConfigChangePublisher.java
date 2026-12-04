package com.nway.system.configcenter;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 配置变更广播：DB 保存事务提交后向其它实例发布 hash。
 * <p>
 * 消息体只含 {@code source|hash}，不传配置内容，避免敏感值经过广播通道。
 *
 * @author nway
 */
@Slf4j
@Component
public class ConfigChangePublisher {

    public static final String CHANNEL = "nway:config_changed";

    private final RedisTemplate<String, Object> redisTemplate;

    public ConfigChangePublisher(RedisTemplate<String, Object> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public void publish(String source, String hash) {
        try {
            redisTemplate.convertAndSend(CHANNEL, source + "|" + hash);
        } catch (Exception e) {
            // 广播失败由 60 秒轮询兜底，不影响主流程
            log.warn("配置变更广播失败 source={} hash={}，其它实例将在轮询后生效", source, hash, e);
        }
    }
}
