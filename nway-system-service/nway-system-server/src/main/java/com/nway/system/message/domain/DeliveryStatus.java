package com.nway.system.message.domain;

/**
 * 投递任务状态（message_send_log.status，即 Outbox 任务状态）。
 */
public enum DeliveryStatus {

    PENDING("pending"),
    SENDING("sending"),
    SUCCESS("success"),
    FAILED("failed");

    private final String code;

    DeliveryStatus(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static DeliveryStatus of(String code) {
        for (DeliveryStatus status : values()) {
            if (status.code.equalsIgnoreCase(code)) {
                return status;
            }
        }
        return null;
    }
}
