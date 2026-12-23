package com.nway.system.message.web.model;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 投递日志 VO。
 */
@Data
public class MessageSendLogVO {
    private String id;
    private String messageId;
    private String receiverId;
    private String userId;
    private String userName;
    private String channel;
    private String status;
    private String provider;
    private String providerMessageId;
    private String errorMsg;
    private Integer retryCount;
    private Integer maxRetry;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime sendTime;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime lastAttemptTime;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime nextRetryTime;
    private String receiptStatus;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime receiptTime;
}
