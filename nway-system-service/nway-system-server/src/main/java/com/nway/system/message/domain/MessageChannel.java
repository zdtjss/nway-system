package com.nway.system.message.domain;

import com.nway.system.common.exception.NwaySystemException;

import java.util.Locale;

/**
 * 消息渠道（规范编码）。
 * <p>
 * 站内信统一为 {@link #INBOX}，是否需要弹窗由消息级 {@code popup} 标记控制；
 * 原 {@code inner}/{@code inner_pop} 作为过渡期别名由 {@link ChannelNormalizer} 归一化。
 */
public enum MessageChannel {

    INBOX("inbox", "站内信",
            new ChannelCapabilities(true, false, false, true, false, 20000)),
    SMS("sms", "手机短信",
            new ChannelCapabilities(false, false, true, false, true, 500)),
    EMAIL("email", "电子邮件",
            new ChannelCapabilities(true, true, false, true, true, 20000)),
    WXWORK("wxwork", "企业微信",
            new ChannelCapabilities(true, false, false, true, true, 20000)),
    DINGTALK("dingtalk", "钉钉",
            new ChannelCapabilities(true, false, false, true, true, 20000));

    private final String code;
    private final String desc;
    private final ChannelCapabilities capabilities;

    MessageChannel(String code, String desc, ChannelCapabilities capabilities) {
        this.code = code;
        this.desc = desc;
        this.capabilities = capabilities;
    }

    public String getCode() {
        return code;
    }

    public String getDesc() {
        return desc;
    }

    public ChannelCapabilities capabilities() {
        return capabilities;
    }

    /**
     * 按规范编码精确匹配。
     */
    public static MessageChannel of(String code) {
        if (code == null) {
            throw new NwaySystemException("发送渠道不能为空");
        }
        String normalized = code.trim().toLowerCase(Locale.ROOT);
        for (MessageChannel channel : values()) {
            if (channel.code.equals(normalized)) {
                return channel;
            }
        }
        throw new NwaySystemException("无效的消息渠道: " + code);
    }

    public static MessageChannel ofNullable(String code) {
        if (code == null) {
            return null;
        }
        String normalized = code.trim().toLowerCase(Locale.ROOT);
        for (MessageChannel channel : values()) {
            if (channel.code.equals(normalized)) {
                return channel;
            }
        }
        return null;
    }
}
