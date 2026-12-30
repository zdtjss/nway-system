package com.nway.system.configcenter;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.Instant;

/**
 * 配置源状态。
 *
 * @param source     当前源类型（启动时由 nway.config.source 固定）
 * @param sourceName 当前源名称
 * @param hash       当前快照 hash
 * @param loadedAt   最近加载时间
 * @param available  当前源是否可用
 * @param warning    异常提示
 * @param loaded     是否已成功加载过配置快照（false 表示仅尝试过，可重试）
 * @author nway
 */
public record ConfigSourceStatus(
        String source,
        String sourceName,
        String hash,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8") Instant loadedAt,
        Boolean available,
        String warning,
        boolean loaded) {
}
