package com.nway.system.message.dao;

import com.nway.spring.jdbc.annotation.Column;
import com.nway.spring.jdbc.annotation.enums.ColumnType;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 个人收件箱联表查询投影（message_receiver JOIN message_info）。
 */
@Data
public class InboxMessageRow {
    @Column(type = ColumnType.ID)
    private String receiverId;
    private String messageId;
    private Boolean isRead;
    private LocalDateTime readTime;
    private LocalDateTime receiveTime;
    private String title;
    private String content;
    private String senderId;
    private String senderName;
    private String contentType;
    private String channels;
    private Boolean popup;
    private String templateCode;
    private LocalDateTime messageCreateTime;
    private LocalDateTime sendTime;
    private String status;
}
