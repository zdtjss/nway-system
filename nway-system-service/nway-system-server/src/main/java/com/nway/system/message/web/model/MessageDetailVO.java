package com.nway.system.message.web.model;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 管理端消息详情 VO：正文、目标名称、接收统计、按渠道成功/失败数。
 */
@Data
public class MessageDetailVO {
    private String messageId;
    private String title;
    private String content;
    private String contentType;
    private String senderId;
    private String senderName;
    private String senderType;
    private String status;
    private List<String> channels;
    private Boolean popup;
    private String templateCode;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime sendTime;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime expireTime;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;
    private String tenantCode;
    private String tenantName;
    private List<MessageTargetVO> targets;
    private Integer receiverCount;
    private Integer readCount;
    private List<ChannelStatVO> channelStats;
}
