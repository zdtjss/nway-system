package com.nway.system.message.config;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.configcenter.NwayConfigService;
import com.nway.system.message.domain.MessageChannel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 消息中心配置读取（每次实时读取，支持配置中心热更）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageConfigService {

    private final NwayConfigService configService;
    private final Environment environment;

    // ==================== 渠道可用性 ====================

    public boolean isChannelEnabled(MessageChannel channel) {
        return switch (channel) {
            case INBOX -> true;
            case SMS -> configService.getBoolean(MessageConfigKeys.SMS_ENABLED, false)
                    && StringUtils.isNotBlank(smsEndpoint())
                    && StringUtils.isNotBlank(smsAccessKeyId())
                    && StringUtils.isNotBlank(smsAccessKeySecret());
            case EMAIL -> configService.getBoolean(MessageConfigKeys.EMAIL_ENABLED, true)
                    && isMailHostConfigured();
            case WXWORK -> StringUtils.isNotBlank(wxworkCorpId())
                    && StringUtils.isNotBlank(wxworkCorpSecret());
            case DINGTALK -> StringUtils.isNotBlank(dingtalkAppKey())
                    && StringUtils.isNotBlank(dingtalkAppSecret())
                    && dingtalkAgentId() > 0;
        };
    }

    /**
     * 渠道当前不可用时的可读原因；可用返回 null。
     */
    public String disabledReason(MessageChannel channel) {
        if (isChannelEnabled(channel)) {
            return null;
        }
        return switch (channel) {
            case INBOX -> null;
            case SMS -> "渠道 sms 未启用（需开启 nway.message.sms.enabled 并配置 nway.message.sms.endpoint、"
                    + "nway.message.sms.access-key-id、nway.message.sms.access-key-secret）";
            case EMAIL -> "渠道 email 未启用（需配置 spring.mail.host 且 nway.message.email.enabled=true）";
            case WXWORK -> "渠道 wxwork 未启用（需配置 nway.message.wxwork.corpid/corpsecret）";
            case DINGTALK -> "渠道 dingtalk 未启用（需配置 nway.message.dingtalk.app-key、"
                    + "nway.message.dingtalk.app-secret、nway.message.dingtalk.agentid）";
        };
    }

    public void assertChannelEnabled(MessageChannel channel) {
        if (!isChannelEnabled(channel)) {
            throw new NwaySystemException(String.format("渠道 %s 未启用", channel.getCode()));
        }
    }

    // ==================== 邮件 ====================

    public boolean isMailHostConfigured() {
        String host = environment.getProperty("spring.mail.host");
        if (StringUtils.isNotBlank(host)) {
            return true;
        }
        // 兼容通过配置中心覆盖 spring.mail.host 的场景
        String override = configService.getString("spring.mail.host", "");
        return StringUtils.isNotBlank(override);
    }

    public String mailFrom() {
        return configService.getString(MessageConfigKeys.MAIL_FROM, "");
    }

    public String mailReplyTo() {
        return configService.getString(MessageConfigKeys.MAIL_REPLY_TO, "");
    }

    // ==================== 企业微信 ====================

    public String wxworkCorpId() {
        return configService.getString(MessageConfigKeys.WXWORK_CORP_ID, "");
    }

    public String wxworkCorpSecret() {
        return configService.getString(MessageConfigKeys.WXWORK_CORP_SECRET, "");
    }

    public int wxworkAgentId() {
        return configService.getInt(MessageConfigKeys.WXWORK_AGENT_ID, 0);
    }

    // ==================== 钉钉 ====================

    public String dingtalkAppKey() {
        return configService.getString(MessageConfigKeys.DINGTALK_APP_KEY, "");
    }

    public String dingtalkAppSecret() {
        return configService.getString(MessageConfigKeys.DINGTALK_APP_SECRET, "");
    }

    public int dingtalkAgentId() {
        return configService.getInt(MessageConfigKeys.DINGTALK_AGENT_ID, 0);
    }

    // ==================== 短信 ====================

    public boolean isSmsEnabled() {
        return configService.getBoolean(MessageConfigKeys.SMS_ENABLED, false);
    }

    public String smsProvider() {
        return configService.getString(MessageConfigKeys.SMS_PROVIDER, MessageConfigKeys.DEFAULT_SMS_PROVIDER);
    }

    public String smsEndpoint() {
        return configService.getString(MessageConfigKeys.SMS_ENDPOINT, "");
    }

    public String smsAccessKeyId() {
        return configService.getString(MessageConfigKeys.SMS_ACCESS_KEY_ID, "");
    }

    public String smsAccessKeySecret() {
        return configService.getString(MessageConfigKeys.SMS_ACCESS_KEY_SECRET, "");
    }

    public String smsSignName() {
        return configService.getString(MessageConfigKeys.SMS_SIGN_NAME, "");
    }

    public Pattern smsPhonePattern() {
        String raw = configService.getString(MessageConfigKeys.SMS_PHONE_PATTERN, MessageConfigKeys.DEFAULT_PHONE_PATTERN);
        if (StringUtils.isBlank(raw)) {
            raw = MessageConfigKeys.DEFAULT_PHONE_PATTERN;
        }
        try {
            return Pattern.compile(raw);
        } catch (PatternSyntaxException e) {
            log.warn("短信手机号正则配置非法（{}），使用默认规则", raw);
            return Pattern.compile(MessageConfigKeys.DEFAULT_PHONE_PATTERN);
        }
    }

    public int smsRateLimitPerMinute() {
        return configService.getInt(MessageConfigKeys.SMS_RATE_LIMIT_PER_MINUTE, 60);
    }

    public int smsDailyLimit() {
        return configService.getInt(MessageConfigKeys.SMS_DAILY_LIMIT, 1000);
    }

    // ==================== 重试与限额 ====================

    public int retryMaxRetry() {
        int value = configService.getInt(MessageConfigKeys.RETRY_MAX_RETRY, 3);
        return Math.max(1, value);
    }

    public List<Integer> retryBackoffSeconds() {
        List<String> raw = configService.getList(MessageConfigKeys.RETRY_BACKOFF_SECONDS);
        List<Integer> result = new ArrayList<>();
        for (String item : raw) {
            try {
                int seconds = Integer.parseInt(item.trim());
                if (seconds > 0) {
                    result.add(seconds);
                }
            } catch (NumberFormatException ignored) {
                // 忽略非法项
            }
        }
        if (result.isEmpty()) {
            result.addAll(List.of(60, 300, 900));
        }
        return result;
    }

    public int maxRecipients() {
        int value = configService.getInt(MessageConfigKeys.SEND_MAX_RECIPIENTS, 5000);
        return value > 0 ? value : 5000;
    }

    public int maxTitleLength() {
        int value = configService.getInt(MessageConfigKeys.SEND_MAX_TITLE_LENGTH, 200);
        return value > 0 ? value : 200;
    }

    public int maxContentLength() {
        int value = configService.getInt(MessageConfigKeys.SEND_MAX_CONTENT_LENGTH, 20000);
        return value > 0 ? value : 20000;
    }

    public int dispatchLeaseSeconds() {
        int value = configService.getInt(MessageConfigKeys.DISPATCH_LEASE_SECONDS, 300);
        return value > 0 ? value : 300;
    }

    // ==================== 内部服务 ====================

    public List<String> internalAllowedChannels() {
        List<String> raw = configService.getList(MessageConfigKeys.INTERNAL_ALLOWED_CHANNELS,
                List.of("inbox", "sms", "email"));
        List<String> result = new ArrayList<>();
        for (String item : raw) {
            if ("*".equals(item.trim())) {
                result.add("*");
            } else {
                MessageChannel channel = MessageChannel.ofNullable(item);
                if (channel != null) {
                    result.add(channel.getCode());
                } else {
                    log.warn("内部服务允许渠道配置包含未知值: {}", item);
                }
            }
        }
        return result;
    }

    public boolean internalChannelAllowed(String channelCode) {
        List<String> allowed = internalAllowedChannels();
        if (allowed.contains("*")) {
            return true;
        }
        return allowed.stream().anyMatch(item -> item.equalsIgnoreCase(channelCode));
    }
}
