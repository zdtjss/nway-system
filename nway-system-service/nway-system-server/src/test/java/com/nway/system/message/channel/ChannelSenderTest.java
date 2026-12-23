package com.nway.system.message.channel;

import com.nway.system.identity.entity.User;
import com.nway.system.message.channel.dingtalk.DingtalkChannelSender;
import com.nway.system.message.channel.email.EmailChannelSender;
import com.nway.system.message.channel.sms.SmsChannelSender;
import com.nway.system.message.channel.sms.SmsProviderRegistry;
import com.nway.system.message.config.MessageConfigService;
import com.nway.system.message.domain.DeliveryRequest;
import com.nway.system.message.domain.DeliveryResult;
import com.nway.system.message.domain.MessageChannel;
import com.nway.system.message.domain.MessageErrorCodes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.javamail.JavaMailSender;

import java.util.Map;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 渠道显式失败：无邮箱/无手机号/格式非法/供应商未配置均明确失败，不再静默成功。
 */
class ChannelSenderTest {

    private static DeliveryRequest request(MessageChannel channel, User user, String providerTemplateId) {
        return new DeliveryRequest("m1", "r1", user.getEmployeeId(), channel, "标题", "内容", "TEXT",
                providerTemplateId == null ? null : "TPL", providerTemplateId, null, Map.of("name", "张三"),
                user, null);
    }

    private static User user() {
        User user = new User();
        user.setEmployeeId("EMP001");
        user.setRealName("张三");
        return user;
    }

    @Test
    @DisplayName("邮件：未配置邮箱/邮箱格式非法显式失败")
    void emailChannelFailsExplicitlyWithoutValidEmail() {
        @SuppressWarnings("unchecked")
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        MessageConfigService config = mock(MessageConfigService.class);
        EmailChannelSender sender = new EmailChannelSender(provider, config);
        User user = user();

        assertThatThrownBy(() -> sender.validateRecipient(request(MessageChannel.EMAIL, user, null)))
                .isInstanceOf(MessageDeliveryException.class)
                .hasMessageContaining("未配置有效邮箱");

        user.setEmail("bad\r\nBcc:evil@example.com");
        assertThatThrownBy(() -> sender.validateRecipient(request(MessageChannel.EMAIL, user, null)))
                .isInstanceOf(MessageDeliveryException.class)
                .hasMessageContaining("邮箱格式不合法");
        assertThat(MessageChannel.EMAIL.capabilities().supportsHtml()).isTrue();
    }

    @Test
    @DisplayName("邮件：未配置 JavaMailSender 时显式失败而非成功")
    void emailChannelFailsWhenMailSenderMissing() {
        @SuppressWarnings("unchecked")
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        MessageConfigService config = mock(MessageConfigService.class);
        when(config.mailFrom()).thenReturn("noreply@example.com");
        EmailChannelSender sender = new EmailChannelSender(provider, config);
        User user = user();
        user.setEmail("user@example.com");

        DeliveryResult result = sender.send(request(MessageChannel.EMAIL, user, null));

        assertThat(result.success()).isFalse();
        assertThat(result.errorMessage()).contains("邮件渠道未配置");
    }

    @Test
    @DisplayName("短信：手机号缺失/格式错/模板ID缺失显式失败")
    void smsChannelValidatesRecipient() {
        MessageConfigService config = mock(MessageConfigService.class);
        when(config.smsPhonePattern()).thenReturn(Pattern.compile("^(?:1[3-9]\\d{9}|\\+?[1-9]\\d{6,14})$"));
        SmsProviderRegistry registry = mock(SmsProviderRegistry.class);
        SmsChannelSender sender = new SmsChannelSender(config, registry);
        User user = user();
        user.setPhoneNumber("12345");

        assertThatThrownBy(() -> sender.validateRecipient(request(MessageChannel.SMS, user, "SMS_TPL")))
                .isInstanceOf(MessageDeliveryException.class)
                .hasMessageContaining("手机号格式不合法");
        user.setPhoneNumber(null);
        assertThatThrownBy(() -> sender.validateRecipient(request(MessageChannel.SMS, user, "SMS_TPL")))
                .isInstanceOf(MessageDeliveryException.class)
                .hasMessageContaining("未配置有效手机号");
        user.setPhoneNumber("13800138000");
        assertThatThrownBy(() -> sender.validateRecipient(request(MessageChannel.SMS, user, null)))
                .isInstanceOf(MessageDeliveryException.class)
                .hasMessageContaining("供应商模板ID");
    }

    @Test
    @DisplayName("短信：渠道未启用时受理/投递明确失败")
    void smsChannelDisabledFails() {
        MessageConfigService config = mock(MessageConfigService.class);
        when(config.isSmsEnabled()).thenReturn(false);
        when(config.smsProvider()).thenReturn("generic-http");
        SmsProviderRegistry registry = mock(SmsProviderRegistry.class);
        SmsChannelSender sender = new SmsChannelSender(config, registry);
        User user = user();
        user.setPhoneNumber("13800138000");

        DeliveryResult result = sender.send(request(MessageChannel.SMS, user, "SMS_TPL"));

        assertThat(result.success()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorCode()).isEqualTo(MessageErrorCodes.ERR_CHANNEL_DISABLED);
    }

    @Test
    @DisplayName("短信：供应商未注册明确失败")
    void smsProviderMissingFails() {
        MessageConfigService config = mock(MessageConfigService.class);
        when(config.isSmsEnabled()).thenReturn(true);
        when(config.smsProvider()).thenReturn("unknown-provider");
        SmsProviderRegistry registry = mock(SmsProviderRegistry.class);
        when(registry.get("unknown-provider")).thenReturn(null);
        SmsChannelSender sender = new SmsChannelSender(config, registry);
        User user = user();
        user.setPhoneNumber("13800138000");

        DeliveryResult result = sender.send(request(MessageChannel.SMS, user, "SMS_TPL"));

        assertThat(result.success()).isFalse();
        assertThat(result.errorCode()).isEqualTo(MessageErrorCodes.ERR_PROVIDER_UNCONFIGURED);
    }

    @Test
    @DisplayName("钉钉：无有效工号校验失败，未配置凭据时显式失败")
    void dingtalkChannelValidatesRecipientAndConfig() {
        MessageConfigService config = mock(MessageConfigService.class);
        DingtalkChannelSender sender = new DingtalkChannelSender(config);
        User user = user();
        sender.validateRecipient(request(MessageChannel.DINGTALK, user, null));

        user.setEmployeeId(null);
        assertThatThrownBy(() -> sender.validateRecipient(request(MessageChannel.DINGTALK, user, null)))
                .isInstanceOf(MessageDeliveryException.class)
                .hasMessageContaining("未配置有效钉钉账号");

        when(config.dingtalkAppKey()).thenReturn("");
        when(config.dingtalkAppSecret()).thenReturn("");
        when(config.dingtalkAgentId()).thenReturn(0);
        DeliveryResult result = sender.send(request(MessageChannel.DINGTALK, user(), null));
        assertThat(result.success()).isFalse();
        assertThat(result.retryable()).isFalse();
        assertThat(result.errorCode()).isEqualTo(MessageErrorCodes.ERR_CHANNEL_DISABLED);
    }

    @Test
    @DisplayName("短信：渠道 capability 声明模板必填且支持回执")
    void smsCapabilitiesDeclared() {
        assertThat(MessageChannel.SMS.capabilities().templateRequired()).isTrue();
        assertThat(MessageChannel.SMS.capabilities().supportsReceipt()).isTrue();
        assertThat(MessageChannel.INBOX.capabilities().templateRequired()).isFalse();
    }
}
