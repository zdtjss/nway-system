package com.nway.system.message.api;

/**
 * 消息渠道规范编码常量与开放平台渠道级 scope 映射。
 * <p>
 * 规范编码：{@code inbox}（站内信）、{@code sms}（手机短信）、{@code email}（电子邮件）、{@code wxwork}（企业微信）、
 * {@code dingtalk}（钉钉）。
 * 过渡期兼容别名：{@code inner} → {@code inbox}，{@code inner_pop} → {@code inbox} + {@code popup=true}。
 */
public final class MessageChannels {

    public static final String INBOX = "inbox";
    public static final String SMS = "sms";
    public static final String EMAIL = "email";
    public static final String WXWORK = "wxwork";
    public static final String DINGTALK = "dingtalk";

    /** 开放平台发送站内信所需 scope（保持 msg:send 现有语义）。 */
    public static final String SCOPE_INBOX_SEND = "msg:send";
    public static final String SCOPE_SMS_SEND = "msg:sms:send";
    public static final String SCOPE_EMAIL_SEND = "msg:email:send";
    public static final String SCOPE_WXWORK_SEND = "msg:wxwork:send";
    public static final String SCOPE_DINGTALK_SEND = "msg:dingtalk:send";
    public static final String SCOPE_MSG_READ = "msg:read";

    private MessageChannels() {
    }

    /**
     * 渠道对应的开放平台发送 scope。
     */
    public static String sendScopeOf(String channel) {
        if (channel == null) {
            return null;
        }
        return switch (channel.trim().toLowerCase()) {
            case INBOX -> SCOPE_INBOX_SEND;
            case SMS -> SCOPE_SMS_SEND;
            case EMAIL -> SCOPE_EMAIL_SEND;
            case WXWORK -> SCOPE_WXWORK_SEND;
            case DINGTALK -> SCOPE_DINGTALK_SEND;
            default -> null;
        };
    }
}
