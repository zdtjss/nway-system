package com.nway.system.message.config;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.configcenter.ConfigKeyDefinition;
import com.nway.system.configcenter.ConfigKeyRegistry;
import com.nway.system.configcenter.ConfigValueValidator;
import com.nway.system.configcenter.NwayConfigService;
import com.nway.system.file.support.FileStorageRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * 消息中心新增配置项的校验规则。
 */
class MessageConfigValidatorTest {

    private ConfigValueValidator validator;

    @BeforeEach
    void setUp() {
        validator = new ConfigValueValidator(mock(NwayConfigService.class), mock(FileStorageRegistry.class));
    }

    @Test
    @DisplayName("短信接口地址必须是 http/https，空值允许（未启用）")
    void validatesSmsEndpoint() {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get(MessageConfigKeys.SMS_ENDPOINT);
        assertThatCode(() -> validator.validate(definition, "")).doesNotThrowAnyException();
        assertThatCode(() -> validator.validate(definition, "https://sms.example.com/api"))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> validator.validate(definition, "ftp://sms.example.com"))
                .isInstanceOf(NwaySystemException.class);
    }

    @Test
    @DisplayName("重试退避间隔必须为正整数列表")
    void validatesRetryBackoff() {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get(MessageConfigKeys.RETRY_BACKOFF_SECONDS);
        assertThatCode(() -> validator.validate(definition, "60,300,900")).doesNotThrowAnyException();
        assertThatThrownBy(() -> validator.validate(definition, "60,0,900"))
                .isInstanceOf(NwaySystemException.class);
        assertThatThrownBy(() -> validator.validate(definition, ""))
                .isInstanceOf(NwaySystemException.class);
    }

    @Test
    @DisplayName("内部服务允许渠道仅接受已知渠道或通配")
    void validatesInternalAllowedChannels() {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get(MessageConfigKeys.INTERNAL_ALLOWED_CHANNELS);
        assertThatCode(() -> validator.validate(definition, "inbox,sms,email"))
                .doesNotThrowAnyException();
        assertThatCode(() -> validator.validate(definition, "inbox,dingtalk"))
                .doesNotThrowAnyException();
        assertThatCode(() -> validator.validate(definition, "*")).doesNotThrowAnyException();
        assertThatThrownBy(() -> validator.validate(definition, "inbox,wechat"))
                .isInstanceOf(NwaySystemException.class);
    }

    @Test
    @DisplayName("手机号正则必须是合法正则表达式")
    void validatesPhonePattern() {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get(MessageConfigKeys.SMS_PHONE_PATTERN);
        assertThatCode(() -> validator.validate(definition, "^(1[3-9]\\d{9}|\\+?[1-9]\\d{6,14})$"))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> validator.validate(definition, "("))
                .isInstanceOf(NwaySystemException.class);
    }

    @Test
    @DisplayName("消息限额配置必须大于 0")
    void validatesPositiveLimits() {
        for (String key : new String[]{MessageConfigKeys.SMS_RATE_LIMIT_PER_MINUTE, MessageConfigKeys.SMS_DAILY_LIMIT,
                MessageConfigKeys.RETRY_MAX_RETRY, MessageConfigKeys.SEND_MAX_RECIPIENTS,
                MessageConfigKeys.SEND_MAX_TITLE_LENGTH, MessageConfigKeys.SEND_MAX_CONTENT_LENGTH,
                MessageConfigKeys.DISPATCH_LEASE_SECONDS}) {
            ConfigKeyDefinition definition = ConfigKeyRegistry.get(key);
            assertThatThrownBy(() -> validator.validate(definition, "0"))
                    .as(key)
                    .isInstanceOf(NwaySystemException.class)
                    .hasMessageContaining("必须大于 0");
        }
    }

    @Test
    @DisplayName("钉钉配置项已注册，AgentId 允许 0 但不允许负数")
    void validatesDingtalkKeys() {
        ConfigKeyDefinition agentId = ConfigKeyRegistry.get(MessageConfigKeys.DINGTALK_AGENT_ID);
        org.assertj.core.api.Assertions.assertThat(agentId).isNotNull();
        assertThatCode(() -> validator.validate(agentId, "0")).doesNotThrowAnyException();
        assertThatCode(() -> validator.validate(agentId, "10086")).doesNotThrowAnyException();
        assertThatThrownBy(() -> validator.validate(agentId, "-1"))
                .isInstanceOf(NwaySystemException.class);
        ConfigKeyDefinition appSecret = ConfigKeyRegistry.get(MessageConfigKeys.DINGTALK_APP_SECRET);
        org.assertj.core.api.Assertions.assertThat(appSecret).isNotNull();
        org.assertj.core.api.Assertions.assertThat(appSecret.sensitive()).isTrue();
        org.assertj.core.api.Assertions.assertThat(ConfigKeyRegistry.contains(MessageConfigKeys.DINGTALK_APP_KEY)).isTrue();
    }

    @Test
    @DisplayName("短信凭据为敏感项；消息相关配置均已注册")
    void sensitiveKeysRegistered() {
        ConfigKeyDefinition secret = ConfigKeyRegistry.get(MessageConfigKeys.SMS_ACCESS_KEY_SECRET);
        org.assertj.core.api.Assertions.assertThat(secret).isNotNull();
        org.assertj.core.api.Assertions.assertThat(secret.sensitive()).isTrue();
        for (String key : new String[]{MessageConfigKeys.SMS_ENABLED, MessageConfigKeys.SMS_PROVIDER,
                MessageConfigKeys.SMS_ACCESS_KEY_ID, MessageConfigKeys.SMS_SIGN_NAME,
                MessageConfigKeys.MAIL_REPLY_TO, MessageConfigKeys.EMAIL_ENABLED,
                MessageConfigKeys.SEND_MAX_RECIPIENTS, MessageConfigKeys.SEND_MAX_TITLE_LENGTH,
                MessageConfigKeys.SEND_MAX_CONTENT_LENGTH, MessageConfigKeys.RETRY_BACKOFF_SECONDS,
                MessageConfigKeys.DISPATCH_LEASE_SECONDS}) {
            org.assertj.core.api.Assertions.assertThat(ConfigKeyRegistry.contains(key)).as(key).isTrue();
        }
    }
}
