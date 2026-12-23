package com.nway.system.message.web.model;

import lombok.Data;

/**
 * 管理端渠道目录项：渠道能力与当前启用状态，供发送页动态渲染渠道选项。
 */
@Data
public class MessageChannelVO {
    private String channel;
    private String name;
    private boolean enabled;
    private String disabledReason;
    private boolean templateRequired;
    private boolean supportsTitle;
    private boolean supportsHtml;
    private boolean supportsBatch;
    private boolean supportsReceipt;
    private int maxContentLength;
}
