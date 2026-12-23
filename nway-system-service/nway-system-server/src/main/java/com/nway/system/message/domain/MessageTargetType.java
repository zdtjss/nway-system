package com.nway.system.message.domain;

import com.nway.system.common.exception.NwaySystemException;

import java.util.Locale;

/**
 * 消息目标类型，对齐 message_target.target_type。
 */
public enum MessageTargetType {

    USER(1, "USER", "用户"),
    DEPT(2, "DEPT", "部门"),
    ROLE(3, "ROLE", "角色");

    private final int code;
    private final String name;
    private final String desc;

    MessageTargetType(int code, String name, String desc) {
        this.code = code;
        this.name = name;
        this.desc = desc;
    }

    public int getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public String getDesc() {
        return desc;
    }

    /**
     * 解析目标类型：支持名称（USER/DEPT/ROLE）、数字编码（1/2/3）以及对应的数字字符串。
     */
    public static MessageTargetType parse(Integer code, String nameOrCode) {
        if (nameOrCode != null && !nameOrCode.isBlank()) {
            String value = nameOrCode.trim();
            for (MessageTargetType type : values()) {
                if (type.name.equalsIgnoreCase(value) || String.valueOf(type.code).equals(value)) {
                    return type;
                }
            }
            throw new NwaySystemException("目标类型不支持: " + nameOrCode);
        }
        if (code != null) {
            for (MessageTargetType type : values()) {
                if (type.code == code) {
                    return type;
                }
            }
            throw new NwaySystemException("目标类型不支持: " + code);
        }
        throw new NwaySystemException("目标类型不能为空");
    }

    public static MessageTargetType ofNullable(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        for (MessageTargetType type : values()) {
            if (type.name.equals(normalized)) {
                return type;
            }
        }
        return null;
    }
}
