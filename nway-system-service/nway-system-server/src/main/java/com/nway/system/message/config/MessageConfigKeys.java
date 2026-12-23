package com.nway.system.message.config;

/**
 * 消息中心配置键常量（运行期配置，统一登记在 ConfigKeyRegistry）。
 */
public final class MessageConfigKeys {

    private MessageConfigKeys() {
    }

    // ==================== 邮件 ====================
    public static final String MAIL_FROM = "nway.message.mail.from";
    public static final String MAIL_REPLY_TO = "nway.message.mail.reply-to";
    public static final String EMAIL_ENABLED = "nway.message.email.enabled";

    // ==================== 企业微信 ====================
    public static final String WXWORK_CORP_ID = "nway.message.wxwork.corpid";
    public static final String WXWORK_CORP_SECRET = "nway.message.wxwork.corpsecret";
    public static final String WXWORK_AGENT_ID = "nway.message.wxwork.agentid";

    // ==================== 钉钉 ====================
    public static final String DINGTALK_APP_KEY = "nway.message.dingtalk.app-key";
    public static final String DINGTALK_APP_SECRET = "nway.message.dingtalk.app-secret";
    public static final String DINGTALK_AGENT_ID = "nway.message.dingtalk.agentid";

    // ==================== 短信 ====================
    public static final String SMS_ENABLED = "nway.message.sms.enabled";
    public static final String SMS_PROVIDER = "nway.message.sms.provider";
    public static final String SMS_ENDPOINT = "nway.message.sms.endpoint";
    public static final String SMS_ACCESS_KEY_ID = "nway.message.sms.access-key-id";
    public static final String SMS_ACCESS_KEY_SECRET = "nway.message.sms.access-key-secret";
    public static final String SMS_SIGN_NAME = "nway.message.sms.sign-name";
    public static final String SMS_PHONE_PATTERN = "nway.message.sms.phone-pattern";
    public static final String SMS_RATE_LIMIT_PER_MINUTE = "nway.message.sms.rate-limit-per-minute";
    public static final String SMS_DAILY_LIMIT = "nway.message.sms.daily-limit";

    // ==================== 重试与限额 ====================
    public static final String RETRY_MAX_RETRY = "nway.message.retry.max-retry";
    public static final String RETRY_BACKOFF_SECONDS = "nway.message.retry.backoff-seconds";
    public static final String SEND_MAX_RECIPIENTS = "nway.message.send.max-recipients";
    public static final String SEND_MAX_TITLE_LENGTH = "nway.message.send.max-title-length";
    public static final String SEND_MAX_CONTENT_LENGTH = "nway.message.send.max-content-length";
    public static final String DISPATCH_LEASE_SECONDS = "nway.message.dispatch.lease-seconds";

    // ==================== 内部服务 ====================
    public static final String INTERNAL_ALLOWED_CHANNELS = "nway.internal.service.allowed-channels";

    public static final String DEFAULT_SMS_PROVIDER = "generic-http";
    public static final String DEFAULT_PHONE_PATTERN = "^(?:1[3-9]\\d{9}|\\+?[1-9]\\d{6,14})$";
}
