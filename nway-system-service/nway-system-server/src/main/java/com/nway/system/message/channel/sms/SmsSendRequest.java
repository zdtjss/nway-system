package com.nway.system.message.channel.sms;

import java.util.Map;

/**
 * 短信供应商发送请求。
 *
 * @param phone      手机号（不落日志）
 * @param signName   短信签名
 * @param templateId 供应商模板 ID
 * @param variables  模板变量（不落日志）
 */
public record SmsSendRequest(String phone, String signName, String templateId, Map<String, String> variables) {
}
