package com.nway.system.message.application.dispatch;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 投递调度器（替代原 MessageRetryScheduler）：
 * 定时补偿超时未派发的 pending、到期 failed、租约过期的 sending。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeliveryScheduler {

    private final DeliveryDispatcher deliveryDispatcher;

    @Scheduled(fixedDelay = 60_000L)
    public void dispatchDue() {
        try {
            deliveryDispatcher.dispatchDue();
        } catch (Exception e) {
            log.error("消息投递调度执行异常", e);
        }
    }
}
