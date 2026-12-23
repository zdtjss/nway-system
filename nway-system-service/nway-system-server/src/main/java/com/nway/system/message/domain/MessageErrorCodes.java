package com.nway.system.message.domain;

/**
 * 消息模块错误码/错误描述常量（统一维护，避免魔法字符串散落）。
 */
public final class MessageErrorCodes {

    private MessageErrorCodes() {
    }

    // ==================== 受理校验 ====================
    public static final String CHANNEL_EMPTY = "发送渠道不能为空";
    public static final String TARGET_EMPTY = "消息目标不能为空";
    public static final String TARGET_INVALID = "目标无效或无权限";
    public static final String CHANNEL_DISABLED = "渠道 %s 未启用";
    public static final String CHANNEL_SCOPE_MISSING = "无权限使用渠道: %s（缺少 scope: %s）";
    public static final String CHANNEL_NOT_ALLOWED = "当前调用方无权使用渠道: %s";
    public static final String TEMPLATE_NOT_FOUND = "模板不存在或已停用: %s（渠道: %s）";
    public static final String TEMPLATE_VAR_MISSING = "缺少模板变量: %s";
    public static final String TEMPLATE_VAR_TOO_LONG = "模板变量过长: %s";
    public static final String TEMPLATE_REQUIRED = "渠道 %s 必须使用模板发送";
    public static final String RECIPIENT_LIMIT = "单次接收人数超过上限 %d";
    public static final String SMS_RATE_LIMITED = "短信发送频率超限，请稍后重试";
    public static final String SMS_DAILY_LIMIT = "短信发送量已达当日上限，请稍后重试";
    public static final String REQUEST_ID_CONFLICT = "请求标识已被占用: %s";
    public static final String POPUP_REQUIRES_INBOX = "弹窗提醒仅支持站内信渠道(inbox)";
    public static final String HTML_ONLY_EMAIL = "HTML 内容仅支持邮件渠道";
    public static final String EXPIRE_TIME_INVALID = "过期时间必须晚于当前时间";
    public static final String TITLE_TOO_LONG = "消息标题不能超过 %d 字";
    public static final String CONTENT_TOO_LONG = "消息正文不能超过 %d 字";
    public static final String TITLE_HEADER_INJECTION = "消息标题包含非法字符（CR/LF）";

    // ==================== 投递错误码 ====================
    public static final String ERR_PHONE_INVALID = "phone_invalid";
    public static final String ERR_EMAIL_INVALID = "email_invalid";
    public static final String ERR_CHANNEL_DISABLED = "channel_disabled";
    public static final String ERR_PROVIDER_UNCONFIGURED = "provider_unconfigured";
    public static final String ERR_PROVIDER_BUSINESS = "provider_business_failed";
    public static final String ERR_PROVIDER_NETWORK = "provider_network_error";
    public static final String ERR_TEMPLATE_MISSING = "template_missing";
    public static final String ERR_RECIPIENT_MISSING = "recipient_missing";
    public static final String ERR_CONTENT_INVALID = "content_invalid";
    public static final String ERR_HEADER_INJECTION = "header_injection";
}
