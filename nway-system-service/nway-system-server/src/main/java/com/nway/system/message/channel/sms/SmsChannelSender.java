package com.nway.system.message.channel.sms;

import com.nway.system.common.util.SensitiveDataUtil;
import com.nway.system.message.channel.MessageChannelSender;
import com.nway.system.message.channel.MessageDeliveryException;
import com.nway.system.message.config.MessageConfigService;
import com.nway.system.message.domain.ChannelRecipientAccounts;
import com.nway.system.message.domain.DeliveryRequest;
import com.nway.system.message.domain.DeliveryResult;
import com.nway.system.message.domain.MessageChannel;
import com.nway.system.message.domain.MessageErrorCodes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.regex.Pattern;

/**
 * 手机短信渠道：强制模板发送，委托 {@link SmsProvider} 适配具体供应商。
 * <p>
 * 手机号与模板变量不写日志；日志仅记录脱敏手机号。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SmsChannelSender implements MessageChannelSender {

    private final MessageConfigService configService;
    private final SmsProviderRegistry providerRegistry;

    @Override
    public MessageChannel channel() {
        return MessageChannel.SMS;
    }

    @Override
    public String provider() {
        return configService.smsProvider();
    }

    @Override
    public void validateRecipient(DeliveryRequest request) {
        String phone = ChannelRecipientAccounts.phone(request.recipient());
        if (StringUtils.isBlank(phone)) {
            throw new MessageDeliveryException(MessageErrorCodes.ERR_PHONE_INVALID,
                    "未配置有效手机号", false);
        }
        Pattern pattern = configService.smsPhonePattern();
        if (!pattern.matcher(phone).matches()) {
            throw new MessageDeliveryException(MessageErrorCodes.ERR_PHONE_INVALID,
                    "手机号格式不合法", false);
        }
        if (StringUtils.isBlank(request.providerTemplateId())) {
            throw new MessageDeliveryException(MessageErrorCodes.ERR_TEMPLATE_MISSING,
                    "短信模板缺少供应商模板ID", false);
        }
    }

    @Override
    public DeliveryResult send(DeliveryRequest request) {
        if (!configService.isSmsEnabled()) {
            return DeliveryResult.permanentFailure(provider(), MessageErrorCodes.ERR_CHANNEL_DISABLED,
                    "短信渠道未启用");
        }
        String providerCode = configService.smsProvider();
        SmsProvider provider = providerRegistry.get(providerCode);
        if (provider == null) {
            return DeliveryResult.permanentFailure(providerCode, MessageErrorCodes.ERR_PROVIDER_UNCONFIGURED,
                    "短信供应商实现未注册: " + providerCode);
        }
        String signName = StringUtils.defaultIfBlank(request.signName(), configService.smsSignName());
        if (StringUtils.isBlank(signName)) {
            return DeliveryResult.permanentFailure(provider.providerCode(), MessageErrorCodes.ERR_PROVIDER_UNCONFIGURED,
                    "短信签名未配置(nway.message.sms.sign-name)");
        }
        String phone = ChannelRecipientAccounts.phone(request.recipient());
        if (StringUtils.isBlank(phone)) {
            return DeliveryResult.permanentFailure(provider(), MessageErrorCodes.ERR_PHONE_INVALID,
                    "未配置有效手机号");
        }
        Map<String, String> variables = request.variables() == null ? Map.of() : request.variables();
        SmsSendResult result = provider.send(new SmsSendRequest(phone, signName, request.providerTemplateId(), variables));
        String maskedPhone = SensitiveDataUtil.maskPhone(phone);
        if (result.success()) {
            log.info("短信投递成功 messageId={} receiverId={} provider={} recipient={}",
                    request.messageId(), request.receiverId(), provider.providerCode(), maskedPhone);
            return DeliveryResult.success(provider.providerCode(), result.providerMessageId());
        }
        log.warn("短信投递失败 messageId={} receiverId={} provider={} recipient={} code={} retryable={}",
                request.messageId(), request.receiverId(), provider.providerCode(), maskedPhone,
                result.errorCode(), result.retryable());
        return new DeliveryResult(false, provider.providerCode(), null, result.errorCode(),
                StringUtils.left(StringUtils.defaultString(result.errorMessage()), 500), result.retryable());
    }
}
