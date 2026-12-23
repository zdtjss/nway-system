package com.nway.system.message.domain;

/**
 * 消息发送主体类型（message_info.sender_type）。
 */
public enum SenderType {

    USER("user"),
    OPEN("open"),
    INTERNAL("internal");

    private final String code;

    SenderType(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }
}
