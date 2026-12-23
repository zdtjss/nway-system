package com.nway.system.message.entity;

import com.nway.spring.jdbc.annotation.Table;
import com.nway.system.common.persistence.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.Accessors;

/**
 * 消息模板（message_template）。
 * <p>
 * 租户内唯一键：(tenant_code, code, channel)。
 */
@Data
@Table("message_template")
@Accessors(chain = true)
@EqualsAndHashCode(callSuper = false)
public class MessageTemplate extends BaseEntity {

    private String code;
    /** 模板所属渠道（规范编码） */
    private String channel;
    private String name;
    /** 标题模板，支持 {{var}} 简单占位符 */
    private String titleTemplate;
    /** 正文模板，支持 {{var}} 简单占位符 */
    private String contentTemplate;
    /** 正文格式：仅 email 支持 TEXT / HTML */
    private String contentType;
    /** 供应商模板 ID（仅 sms） */
    private String providerTemplateId;
    /** 短信签名（仅 sms，缺省取渠道配置） */
    private String signName;
    /** 变量约束 JSON：[{"name":"applicant","required":true,"maxLength":50}] */
    private String variableSchema;
    /** 状态：enabled / disabled */
    private String status;
}
