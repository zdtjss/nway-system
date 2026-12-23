package com.nway.system.message.web.model;

import lombok.Data;

/**
 * 开放接口渠道目录项。
 */
@Data
public class OpenChannelVO {
    private String channel;
    private String name;
    /** 租户渠道开关是否启用 */
    private boolean enabled;
    /** 当前应用是否可用（已授予对应 scope 且渠道启用） */
    private boolean available;
    private String requiredScope;
    private boolean templateRequired;
    private boolean supportsTitle;
    private boolean supportsHtml;
    private boolean supportsBatch;
    private boolean supportsReceipt;
    private int maxContentLength;
}
