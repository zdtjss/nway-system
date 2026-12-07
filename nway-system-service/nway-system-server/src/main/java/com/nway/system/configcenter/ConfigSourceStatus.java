package com.nway.system.configcenter;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.Instant;
import java.util.List;

/**
 * 配置源状态。
 *
 * @param source      当前源类型
 * @param sourceName  当前源名称
 * @param hash        当前快照 hash
 * @param loadedAt    最近加载时间
 * @param dbAvailable DB 源是否可用；null 表示尚未检测
 * @param warning     异常提示
 * @param loaded      是否已成功加载过配置快照（false 表示仅尝试过，可重试）
 * @param sources     已注册配置源
 * @author nway
 */
public record ConfigSourceStatus(
        String source,
        String sourceName,
        String hash,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8") Instant loadedAt,
        Boolean dbAvailable,
        String warning,
        boolean loaded,
        List<SourceInfo> sources) {

    /**
     * 已注册配置源摘要。
     */
    public record SourceInfo(String type, String name, boolean available, boolean writable) {
    }
}
