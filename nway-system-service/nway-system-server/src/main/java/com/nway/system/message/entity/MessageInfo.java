package com.nway.system.message.entity;

import com.nway.spring.jdbc.annotation.Table;
import com.nway.system.common.persistence.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * 消息主体（message_info）。
 * <p>
 * 一消息一租户：tenant_code 为消息归属租户，接收人、投递任务均与其一致。
 */
@Data
@Table("message_info")
@Accessors(chain = true)
@NoArgsConstructor
@EqualsAndHashCode(callSuper = false)
public class MessageInfo extends BaseEntity {

    private String title;
    private String content;
    /** 正文格式：TEXT / HTML */
    private String contentType;
    private String senderId;
    private String senderName;
    /** 发送主体类型：user / open / internal */
    private String senderType;
    /** 消息状态：DRAFT/QUEUED/SENT/PARTIAL_FAILED/FAILED/REVOKED */
    private String status;
    /** 规范渠道列表 JSON 数组，如 ["inbox","sms"] */
    private String channels;
    /** 站内消息是否弹窗提醒 */
    private Boolean popup;
    /** 使用模板时的模板编码快照 */
    private String templateCode;
    /** 模板变量 JSON（仅模板发送且含短信等需供应商模板的渠道时落库，用于可靠重试；不写日志/审计） */
    private String templateParams;
    /** 幂等键，与 tenant_code 组合唯一 */
    private String clientRequestId;
    private LocalDateTime sendTime;
    private LocalDateTime expireTime;
}
