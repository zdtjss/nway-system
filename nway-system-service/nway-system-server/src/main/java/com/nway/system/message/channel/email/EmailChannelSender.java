package com.nway.system.message.channel.email;

import com.nway.system.common.util.SensitiveDataUtil;
import com.nway.system.message.channel.MessageChannelSender;
import com.nway.system.message.channel.MessageDeliveryException;
import com.nway.system.message.config.MessageConfigService;
import com.nway.system.message.domain.ChannelRecipientAccounts;
import com.nway.system.message.domain.DeliveryRequest;
import com.nway.system.message.domain.DeliveryResult;
import com.nway.system.message.domain.MessageChannel;
import com.nway.system.message.domain.MessageErrorCodes;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * 电子邮件渠道：封装 Spring JavaMailSender，支持 TEXT/HTML、显式失败与头注入防护。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EmailChannelSender implements MessageChannelSender {

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^@\\s\\r\\n]+@[^@\\s\\r\\n]+\\.[^@\\s\\r\\n]+$");

    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final MessageConfigService configService;

    @Override
    public MessageChannel channel() {
        return MessageChannel.EMAIL;
    }

    @Override
    public String provider() {
        return "smtp";
    }

    @Override
    public void validateRecipient(DeliveryRequest request) {
        String email = ChannelRecipientAccounts.email(request.recipient());
        if (StringUtils.isBlank(email)) {
            throw new MessageDeliveryException(MessageErrorCodes.ERR_EMAIL_INVALID,
                    "未配置有效邮箱", false);
        }
        if (containsCrLf(email) || !EMAIL_PATTERN.matcher(email).matches()) {
            throw new MessageDeliveryException(MessageErrorCodes.ERR_EMAIL_INVALID,
                    "邮箱格式不合法", false);
        }
    }

    @Override
    public DeliveryResult send(DeliveryRequest request) {
        String email = ChannelRecipientAccounts.email(request.recipient());
        if (StringUtils.isBlank(email)) {
            return DeliveryResult.permanentFailure(provider(), MessageErrorCodes.ERR_EMAIL_INVALID,
                    "未配置有效邮箱");
        }
        String from = StringUtils.trimToEmpty(configService.mailFrom());
        if (StringUtils.isBlank(from)) {
            return DeliveryResult.permanentFailure(provider(), MessageErrorCodes.ERR_PROVIDER_UNCONFIGURED,
                    "邮件发送方未配置(nway.message.mail.from)");
        }
        if (containsCrLf(from) || !EMAIL_PATTERN.matcher(from).matches()) {
            return DeliveryResult.permanentFailure(provider(), MessageErrorCodes.ERR_HEADER_INJECTION,
                    "邮件发送方配置不合法");
        }
        String replyTo = StringUtils.trimToEmpty(configService.mailReplyTo());
        if (StringUtils.isNotBlank(replyTo)
                && (containsCrLf(replyTo) || !EMAIL_PATTERN.matcher(replyTo).matches())) {
            return DeliveryResult.permanentFailure(provider(), MessageErrorCodes.ERR_HEADER_INJECTION,
                    "邮件回复地址配置不合法");
        }
        String subject = StringUtils.defaultIfBlank(request.title(), "系统消息");
        if (containsCrLf(subject)) {
            return DeliveryResult.permanentFailure(provider(), MessageErrorCodes.ERR_HEADER_INJECTION,
                    "邮件主题包含非法字符");
        }
        JavaMailSender mailSender = mailSenderProvider.getIfAvailable();
        if (mailSender == null) {
            return DeliveryResult.permanentFailure(provider(), MessageErrorCodes.ERR_PROVIDER_UNCONFIGURED,
                    "邮件渠道未配置(spring.mail.host)");
        }
        try {
            MimeMessage mimeMessage = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mimeMessage, false, StandardCharsets.UTF_8.name());
            helper.setFrom(from);
            helper.setTo(email);
            helper.setSubject(subject);
            if (StringUtils.isNotBlank(replyTo)) {
                helper.setReplyTo(replyTo);
            }
            boolean html = "HTML".equalsIgnoreCase(request.contentType());
            helper.setText(StringUtils.defaultString(request.content()), html);
            mailSender.send(mimeMessage);
            log.info("邮件投递成功 messageId={} receiverId={} channel=email provider=smtp recipient={}",
                    request.messageId(), request.receiverId(), SensitiveDataUtil.maskEmail(email));
            return DeliveryResult.success(provider(), mimeMessage.getMessageID());
        } catch (MailException e) {
            log.warn("邮件投递失败 messageId={} receiverId={} recipient={} reason={}",
                    request.messageId(), request.receiverId(),
                    SensitiveDataUtil.maskEmail(email), truncate(e.getMessage()));
            return DeliveryResult.permanentFailure(provider(), MessageErrorCodes.ERR_PROVIDER_BUSINESS,
                    "邮件发送失败: " + truncate(e.getMessage()));
        } catch (Exception e) {
            log.warn("邮件构造失败 messageId={} receiverId={} reason={}",
                    request.messageId(), request.receiverId(), truncate(e.getMessage()));
            return DeliveryResult.permanentFailure(provider(), MessageErrorCodes.ERR_PROVIDER_BUSINESS,
                    "邮件发送失败: " + truncate(e.getMessage()));
        }
    }

    private static boolean containsCrLf(String value) {
        return value != null && (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0);
    }

    private static String truncate(String value) {
        return StringUtils.left(StringUtils.defaultString(value), 500);
    }
}
