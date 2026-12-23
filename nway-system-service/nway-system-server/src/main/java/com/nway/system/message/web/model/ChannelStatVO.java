package com.nway.system.message.web.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 按渠道聚合的投递统计。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ChannelStatVO {
    private String channel;
    private long total;
    private long pending;
    private long sending;
    private long success;
    private long failed;
}
