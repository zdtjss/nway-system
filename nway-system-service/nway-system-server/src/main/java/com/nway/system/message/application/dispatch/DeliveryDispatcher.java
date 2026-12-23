package com.nway.system.message.application.dispatch;

import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.message.dao.DeliveryClaimRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 投递派发器：事务提交后派发（afterCommit），并负责调度补偿时的批量派发。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeliveryDispatcher {

    private static final int SCHEDULER_BATCH_LIMIT = 500;

    private final DeliveryClaimRepository claimRepository;
    private final DeliveryWorker deliveryWorker;
    private final Clock messageClock;

    /**
     * 事务提交后派发（无活动事务时立即派发）。
     */
    public void dispatchAfterCommit(String messageId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatchAsync(messageId);
                }
            });
        } else {
            dispatchAsync(messageId);
        }
    }

    /**
     * 派发某消息的待发送任务（pending）。
     */
    public void dispatchAsync(String messageId) {
        try {
            List<String> deliveryIds = TenantUtil.callAsSystem(
                    () -> claimRepository.queryPendingDeliveryIds(messageId));
            submit(deliveryIds);
        } catch (Exception e) {
            // 派发失败不丢任务：pending 记录由调度器补偿
            log.warn("消息派发异常（将由调度器补偿）messageId={} reason={}", messageId, e.getMessage());
        }
    }

    /**
     * 调度补偿：扫描 pending、到期 failed、租约过期 sending，提交到执行器。
     */
    public void dispatchDue() {
        LocalDateTime now = LocalDateTime.now(messageClock);
        List<String> deliveryIds = TenantUtil.callAsSystem(
                () -> claimRepository.queryDueDeliveryIds(now, SCHEDULER_BATCH_LIMIT));
        if (deliveryIds.isEmpty()) {
            return;
        }
        log.info("投递调度扫描到 {} 条待处理任务", deliveryIds.size());
        submit(deliveryIds);
    }

    private void submit(List<String> deliveryIds) {
        for (String deliveryId : deliveryIds) {
            try {
                deliveryWorker.processAsync(deliveryId);
            } catch (RuntimeException e) {
                // 异步执行器背压拒绝等异常：不丢任务，剩余任务留待调度器补偿
                log.warn("消息投递任务提交失败，剩余任务留待调度器补偿: {}", e.getMessage());
                break;
            }
        }
    }
}
