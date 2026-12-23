package com.nway.system.message.web.model;

import com.nway.system.message.domain.TemplateVariable;
import lombok.Data;

import java.util.List;

/**
 * 消息模板创建/更新请求。
 */
@Data
public class MessageTemplateSaveRequest {
    /** 更新时必填 */
    private String id;
    private String code;
    private String channel;
    private String name;
    private String titleTemplate;
    private String contentTemplate;
    /** 仅 email 支持 TEXT/HTML */
    private String contentType;
    /** 仅 sms：供应商模板 ID */
    private String providerTemplateId;
    /** 仅 sms：签名（缺省取渠道配置） */
    private String signName;
    private List<TemplateVariable> variables;
    private String status;
}
