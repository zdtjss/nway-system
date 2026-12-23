package com.nway.system.message.entity;

import com.nway.spring.jdbc.annotation.Table;
import com.nway.system.common.persistence.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * 投递任务 / 发送日志（message_send_log，兼作 Outbox）。
 * <p>
 * 每个「接收人 × 渠道」一条记录，是渠道投递状态的唯一事实源。
 */
@Data
@Table("message_send_log")
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = false)
public class MessageSendLog extends BaseEntity {

    private String messageId;
    private String receiverId;
    private String userId;
    /** 规范渠道：inbox / sms / email / wxwork */
    private String channel;
    /** 投递状态：pending / sending / success / failed */
    private String status;
    /** 实际供应商/实现标识（inbox / smtp / generic-http / wxwork 等） */
    private String provider;
    /** 供应商返回的消息 ID */
    private String providerMessageId;
    /** 回执状态（预留）：unknown / delivered / failed */
    private String receiptStatus;
    private LocalDateTime receiptTime;
    private String errorMsg;
    private Integer retryCount;
    private Integer maxRetry;
    private LocalDateTime sendTime;
    private LocalDateTime lastAttemptTime;
    private LocalDateTime nextRetryTime;
    /** 抢占租约持有者（实例/线程标识） */
    private String lockOwner;
    /** 租约到期时间，过期后可被其他实例回收 */
    private LocalDateTime lockedUntil;
}
