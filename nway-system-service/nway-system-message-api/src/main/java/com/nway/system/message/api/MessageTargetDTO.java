package com.nway.system.message.api;

import lombok.Data;

/**
 * 消息目标。
 * <p>
 * 推荐使用 {@code type}（{@code USER}/{@code DEPT}/{@code ROLE}）+ {@code id}；
 * 旧字段 {@code targetType}（1/2/3）+ {@code targetId} 继续兼容，二者同时存在时以新字段为准。
 */
@Data
public class MessageTargetDTO {

    /**
     * 目标类型名称：USER / DEPT / ROLE（推荐用法）。
     */
    private String type;

    /**
     * 目标标识：用户工号 / 部门 ID / 角色 ID（推荐用法）。
     */
    private String id;

    /**
     * 旧版目标类型：1=用户，2=部门，3=角色（兼容字段）。
     *
     * @deprecated 使用 {@link #type}
     */
    @Deprecated
    private Integer targetType;

    /**
     * 旧版目标标识（兼容字段）。
     *
     * @deprecated 使用 {@link #id}
     */
    @Deprecated
    private String targetId;

    public MessageTargetDTO() {
    }

    public MessageTargetDTO(String type, String id) {
        this.type = type;
        this.id = id;
    }

    /**
     * 解析后的目标类型名称，兼容旧字段。
     */
    public String resolveTypeName() {
        if (type != null && !type.isBlank()) {
            return type.trim().toUpperCase();
        }
        if (targetType == null) {
            return null;
        }
        return switch (targetType) {
            case 1 -> "USER";
            case 2 -> "DEPT";
            case 3 -> "ROLE";
            default -> String.valueOf(targetType);
        };
    }

    /**
     * 解析后的目标标识，兼容旧字段。
     */
    public String resolveId() {
        if (id != null && !id.isBlank()) {
            return id.trim();
        }
        return targetId == null ? null : targetId.trim();
    }
}
