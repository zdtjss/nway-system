package com.nway.system.message.web.model;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.nway.system.message.domain.TemplateVariable;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 消息模板 VO。
 */
@Data
public class MessageTemplateVO {
    private String id;
    private String code;
    private String channel;
    private String channelName;
    private String name;
    private String titleTemplate;
    private String contentTemplate;
    private String contentType;
    private String providerTemplateId;
    private String signName;
    private List<TemplateVariable> variables;
    private String status;
    private String tenantCode;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime createTime;
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime modifiedTime;
}
