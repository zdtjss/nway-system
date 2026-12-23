package com.nway.system.message.web.model;

import lombok.Data;

import java.util.List;

/**
 * 受众预览结果：解析去重人数、无效/空结果目标提示、样例列表。
 */
@Data
public class TargetPreviewVO {
    private int recipientCount;
    private List<TargetItem> targets;
    private List<RecipientSample> sample;
    /** 按所选渠道统计可送达人数与缺失项（未传渠道时为空） */
    private List<ChannelPreview> channelPreviews;

    @Data
    public static class TargetItem {
        private String type;
        private String targetId;
        private String targetName;
        private int resolvedCount;
        private boolean valid;
        private String message;
    }

    @Data
    public static class RecipientSample {
        private String userId;
        private String realName;
    }

    @Data
    public static class ChannelPreview {
        private String channel;
        private String name;
        private boolean enabled;
        private String disabledReason;
        private int deliverableCount;
        private int undeliverableCount;
        private String message;
    }
}
