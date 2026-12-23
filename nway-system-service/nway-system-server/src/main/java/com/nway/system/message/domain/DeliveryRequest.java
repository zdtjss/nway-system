package com.nway.system.message.domain;

import com.nway.system.identity.entity.User;
import com.nway.system.message.entity.MessageTemplate;

import java.util.Map;

/**
 * 单接收人、单渠道的投递请求。
 *
 * @param messageId          消息 ID
 * @param receiverId         接收人记录 ID
 * @param userId             接收人工号
 * @param channel            渠道
 * @param title              渲染后的标题
 * @param content            渲染后的正文
 * @param contentType        TEXT / HTML
 * @param templateCode       模板编码（未使用模板时为 null）
 * @param providerTemplateId 供应商模板 ID（短信必须）
 * @param signName           短信签名（缺省取渠道配置）
 * @param variables          模板变量（仅短信供应商投递使用）
 * @param recipient          接收人用户信息
 * @param template           模板快照（未使用模板时为 null）
 */
public record DeliveryRequest(
        String messageId,
        String receiverId,
        String userId,
        MessageChannel channel,
        String title,
        String content,
        String contentType,
        String templateCode,
        String providerTemplateId,
        String signName,
        Map<String, String> variables,
        User recipient,
        MessageTemplate template) {
}
