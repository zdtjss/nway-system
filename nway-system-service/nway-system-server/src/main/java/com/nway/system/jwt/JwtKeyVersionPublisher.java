package com.nway.system.jwt;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

/**
 * JWT 密钥版本广播：消息体只含 {@code scope|version}，不含任何密钥内容。
 * <p>
 * 同时维护 Redis 版本键 {@code nway:jwt:key_version:<scope>}，
 * 供签发前比对，缩短多实例应急轮换时的旧密钥签发窗口。
 *
 * @author nway
 */
@Slf4j
@Component
public class JwtKeyVersionPublisher {

    public static final String CHANNEL = "nway:jwt_key_version_changed";

    public static final String VERSION_KEY_PREFIX = "nway:jwt:key_version:";

    private final RedisTemplate<String, Object> redisTemplate;

    public JwtKeyVersionPublisher(RedisTemplate<String, Object> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public void publish(JwtKeyScope scope, long version) {
        try {
            redisTemplate.opsForValue().set(versionKey(scope), String.valueOf(version));
        } catch (Exception e) {
            // 版本键写入失败不阻断广播，签发前比对会退化为本地快照
            log.warn("JWT 密钥版本键写入失败 scope={} version={}：{}", scope, version, e.getMessage());
        }
        try {
            redisTemplate.convertAndSend(CHANNEL, scope.name() + "|" + version);
        } catch (Exception e) {
            // 广播失败由 60 秒轮询兜底，不影响主流程
            log.warn("JWT 密钥版本广播失败 scope={} version={}，其它实例将在轮询后生效",
                    scope, version, e);
        }
    }

    /**
     * 读取 Redis 中的当前密钥集版本；Redis 不可用返回 null。
     */
    public Long currentVersion(JwtKeyScope scope) {
        try {
            Object value = redisTemplate.opsForValue().get(versionKey(scope));
            if (value == null) {
                return null;
            }
            return Long.parseLong(value.toString());
        } catch (Exception e) {
            log.debug("读取 JWT 密钥版本键失败 scope={}：{}", scope, e.getMessage());
            return null;
        }
    }

    private static String versionKey(JwtKeyScope scope) {
        return VERSION_KEY_PREFIX + scope.name();
    }
}
