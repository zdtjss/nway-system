package com.nway.system.message.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * 消息中心基础设施：统一注入 Clock，便于时间相关逻辑（过期、退避、租约）测试。
 */
@Configuration
public class MessageConfig {

    @Bean("messageClock")
    public Clock messageClock() {
        return Clock.systemDefaultZone();
    }
}
