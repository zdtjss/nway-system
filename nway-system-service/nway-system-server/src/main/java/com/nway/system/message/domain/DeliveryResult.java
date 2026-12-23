package com.nway.system.message.domain;

/**
 * 单次渠道投递结果。
 *
 * @param success           是否成功
 * @param provider          实际供应商/实现标识（smtp / aliyun-sms / generic-http / wxwork / inbox）
 * @param providerMessageId 供应商返回的消息 ID
 * @param errorCode         归一化错误码
 * @param errorMessage      可读错误信息（已截断，不含凭据与完整收件信息）
 * @param retryable         是否可重试
 */
public record DeliveryResult(
        boolean success,
        String provider,
        String providerMessageId,
        String errorCode,
        String errorMessage,
        boolean retryable) {

    public static DeliveryResult success(String provider, String providerMessageId) {
        return new DeliveryResult(true, provider, providerMessageId, null, null, false);
    }

    public static DeliveryResult retryableFailure(String provider, String errorCode, String errorMessage) {
        return new DeliveryResult(false, provider, null, errorCode, errorMessage, true);
    }

    public static DeliveryResult permanentFailure(String provider, String errorCode, String errorMessage) {
        return new DeliveryResult(false, provider, null, errorCode, errorMessage, false);
    }
}
