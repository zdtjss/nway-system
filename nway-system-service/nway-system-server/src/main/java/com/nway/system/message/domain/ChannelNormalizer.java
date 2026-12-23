package com.nway.system.message.domain;

import com.nway.system.common.exception.NwaySystemException;
import lombok.extern.slf4j.Slf4j;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 渠道边界归一化：接受规范编码与过渡期别名。
 * <ul>
 *   <li>{@code inner} → {@code inbox}（弃用别名）</li>
 *   <li>{@code inner_pop} → {@code inbox} + {@code popup=true}（弃用别名）</li>
 * </ul>
 */
@Slf4j
public final class ChannelNormalizer {

    private ChannelNormalizer() {
    }

    /**
     * 归一化结果。
     *
     * @param channels 规范渠道集合（顺序按输入首次出现）
     * @param popup    是否弹窗提醒
     */
    public record NormalizedChannels(Set<MessageChannel> channels, boolean popup) {
    }

    /**
     * 归一化渠道列表与弹窗标记。
     *
     * @throws NwaySystemException 渠道为空、未知渠道或 popup 未配合 inbox
     */
    public static NormalizedChannels normalize(List<String> rawChannels, Boolean popupFlag) {
        if (rawChannels == null || rawChannels.isEmpty()) {
            throw new NwaySystemException("发送渠道不能为空");
        }
        Set<MessageChannel> channels = new LinkedHashSet<>();
        boolean popup = Boolean.TRUE.equals(popupFlag);
        for (String raw : rawChannels) {
            if (raw == null || raw.isBlank()) {
                throw new NwaySystemException("发送渠道不能为空");
            }
            String token = raw.trim().toLowerCase(Locale.ROOT);
            switch (token) {
                case "inner" -> {
                    log.warn("渠道别名 inner 已弃用，请使用规范编码 inbox");
                    channels.add(MessageChannel.INBOX);
                }
                case "inner_pop" -> {
                    log.warn("渠道别名 inner_pop 已弃用，请使用 inbox + popup=true");
                    channels.add(MessageChannel.INBOX);
                    popup = true;
                }
                case "dingding" -> {
                    log.warn("渠道别名 dingding 已弃用，请使用规范编码 dingtalk");
                    channels.add(MessageChannel.DINGTALK);
                }
                default -> {
                    // 规范编码按 MessageChannel 枚举匹配，新增渠道只需登记枚举并提供发送器
                    MessageChannel channel = MessageChannel.ofNullable(token);
                    if (channel == null) {
                        throw new NwaySystemException("无效的消息渠道: " + raw);
                    }
                    channels.add(channel);
                }
            }
        }
        if (channels.isEmpty()) {
            throw new NwaySystemException("发送渠道不能为空");
        }
        if (popup && !channels.contains(MessageChannel.INBOX)) {
            throw new NwaySystemException("弹窗提醒仅支持站内信渠道(inbox)");
        }
        return new NormalizedChannels(channels, popup);
    }

    /**
     * 归一化单个渠道（用于重发等单渠道场景）。
     */
    public static MessageChannel normalizeSingle(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new NwaySystemException("发送渠道不能为空");
        }
        String token = raw.trim().toLowerCase(Locale.ROOT);
        if ("inner".equals(token) || "inner_pop".equals(token)) {
            return MessageChannel.INBOX;
        }
        if ("dingding".equals(token)) {
            return MessageChannel.DINGTALK;
        }
        MessageChannel channel = MessageChannel.ofNullable(token);
        if (channel == null) {
            throw new NwaySystemException("无效的消息渠道: " + raw);
        }
        return channel;
    }
}
