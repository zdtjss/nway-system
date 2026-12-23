package com.nway.system.message.web.model;

import lombok.Data;

/**
 * 消息目标快照 VO。
 */
@Data
public class MessageTargetVO {
    private Integer targetType;
    private String typeName;
    private String targetId;
    private String targetName;
}
