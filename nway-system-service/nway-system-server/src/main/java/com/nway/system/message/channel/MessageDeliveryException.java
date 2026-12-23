package com.nway.system.message.channel;

import com.nway.system.message.domain.DeliveryResult;

/**
 * 渠道投递阶段的可预期失败（带错误码与是否可重试）。
 */
public class MessageDeliveryException extends RuntimeException {

    private final String errorCode;
    private final boolean retryable;

    public MessageDeliveryException(String errorCode, String message, boolean retryable) {
        super(message);
        this.errorCode = errorCode;
        this.retryable = retryable;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public boolean isRetryable() {
        return retryable;
    }

    public DeliveryResult toResult(String provider) {
        return new DeliveryResult(false, provider, null, errorCode, getMessage(), retryable);
    }
}
