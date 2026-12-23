package com.nway.system.message.channel.sms;

/**
 * 短信供应商发送结果。
 */
public record SmsSendResult(boolean success, String providerMessageId, String errorCode,
                            String errorMessage, boolean retryable) {

    public static SmsSendResult success(String providerMessageId) {
        return new SmsSendResult(true, providerMessageId, null, null, false);
    }

    public static SmsSendResult failure(String errorCode, String errorMessage, boolean retryable) {
        return new SmsSendResult(false, null, errorCode, errorMessage, retryable);
    }
}
