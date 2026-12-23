package com.nway.system.message.web.model;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 个人收件箱消息 VO。
 */
@Data
public class MessageVO {
    private String id;
    private String receiverId;
    private String title;
    private String senderId;
    private String senderName;
    private String content;
    private String contentType;
    private Boolean popup;
    private String templateCode;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime receiveTime;
    private Boolean isRead;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime readTime;
    /** 消息渠道（规范编码） */
    private List<String> channels;
    /** 按渠道聚合的投递状态：success/failed/pending/sending/unknown */
    private Map<String, String> channelStatus;
}
