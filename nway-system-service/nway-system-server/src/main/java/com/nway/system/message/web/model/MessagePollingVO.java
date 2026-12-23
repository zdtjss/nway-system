package com.nway.system.message.web.model;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

@Data
public class MessagePollingVO {
    /** 接收记录 ID（兼容旧前端 id 字段） */
    private String id;
    /** 接收记录 ID（明确字段，供 ack 使用） */
    private String receiverId;
    private String messageId;
    private String title;
    private String sender;
    private String content;
    private Boolean isNew;
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8")
    private LocalDateTime receiveTime;
}
