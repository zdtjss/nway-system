package com.nway.system.message.domain;

/**
 * 消息状态（message_info.status）。
 */
public enum MessageStatus {

    DRAFT("DRAFT"),
    QUEUED("QUEUED"),
    SENT("SENT"),
    PARTIAL_FAILED("PARTIAL_FAILED"),
    FAILED("FAILED"),
    REVOKED("REVOKED");

    private final String code;

    MessageStatus(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    public static MessageStatus of(String code) {
        for (MessageStatus status : values()) {
            if (status.code.equalsIgnoreCase(code)) {
                return status;
            }
        }
        return null;
    }
}
