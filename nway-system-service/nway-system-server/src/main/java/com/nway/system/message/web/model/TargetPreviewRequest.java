package com.nway.system.message.web.model;

import com.nway.system.message.api.SendMessageDto;
import lombok.Data;

import java.util.List;

/**
 * 受众预览请求。
 */
@Data
public class TargetPreviewRequest {
    private List<SendMessageDto.MessageTargetDTO> targets;
    /** 计划发送渠道（可选）：用于按渠道统计可送达人数与缺失项 */
    private List<String> channels;
    /** 超级管理员可显式指定目标租户 */
    private String targetTenantCode;
}
