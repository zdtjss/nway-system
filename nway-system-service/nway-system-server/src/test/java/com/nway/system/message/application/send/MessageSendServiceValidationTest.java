package com.nway.system.message.application.send;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.message.api.SendMessageDto;
import com.nway.system.message.application.MessageAuditService;
import com.nway.system.message.application.dispatch.DeliveryDispatcher;
import com.nway.system.message.application.target.MessageTargetService;
import com.nway.system.message.application.template.MessageTemplateService;
import com.nway.system.message.application.template.TemplateRenderer;
import com.nway.system.message.config.MessageConfigService;
import com.nway.system.message.dao.DeliveryClaimRepository;
import com.nway.system.message.dao.MessageInfoDao;
import com.nway.system.message.dao.MessageReceiverDao;
import com.nway.system.message.dao.MessageSendLogDao;
import com.nway.system.message.dao.MessageTargetDao;
import com.nway.system.message.domain.MessageChannel;
import com.nway.system.message.domain.SenderType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 发送受理校验：渠道级 scope、渠道白名单、模板强制、HTML 仅邮件与 popup 约束。
 */
class MessageSendServiceValidationTest {

    private MessageConfigService configService;
    private MessageSendService sendService;

    @BeforeEach
    void setUp() {
        configService = mock(MessageConfigService.class);
        when(configService.maxTitleLength()).thenReturn(200);
        when(configService.maxContentLength()).thenReturn(20000);
        Clock clock = Clock.fixed(Instant.parse("2026-12-23T10:00:00Z"), ZoneId.of("Asia/Shanghai"));
        sendService = new MessageSendService(
                mock(MessageInfoDao.class),
                mock(MessageReceiverDao.class),
                mock(MessageSendLogDao.class),
                mock(MessageTargetDao.class),
                mock(MessageTargetService.class),
                mock(MessageTemplateService.class),
                new TemplateRenderer(),
                configService,
                mock(MessageAuditService.class),
                mock(DeliveryDispatcher.class),
                mock(DeliveryClaimRepository.class),
                mock(PlatformTransactionManager.class),
                clock);
    }

    private static SendMessageDto request(List<String> channels, Boolean popup, String content, String contentType) {
        SendMessageDto dto = new SendMessageDto();
        dto.setChannels(channels);
        dto.setPopup(popup);
        dto.setTitle("标题");
        dto.setContent(content);
        dto.setContentType(contentType);
        SendMessageDto.MessageTargetDTO target = new SendMessageDto.MessageTargetDTO("USER", "EMP001");
        dto.setTargets(List.of(target));
        return dto;
    }

    @Test
    @DisplayName("开放平台缺少渠道 scope 返回 403 并提示缺失 scope")
    void openAppWithoutChannelScopeRejected() {
        SenderContext sender = new SenderContext(SenderType.OPEN, "app1", "应用一", "t1", null, Set.of("msg:send"));

        assertThatThrownBy(() -> sendService.send(sender, request(List.of("sms"), null, "内容", "TEXT")))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("无权限使用渠道: sms（缺少 scope: msg:sms:send）");
    }

    @Test
    @DisplayName("开放平台发送钉钉缺少 msg:dingtalk:send 返回 403")
    void openAppWithoutDingtalkScopeRejected() {
        SenderContext sender = new SenderContext(SenderType.OPEN, "app1", "应用一", "t1", null, Set.of("msg:send"));

        assertThatThrownBy(() -> sendService.send(sender, request(List.of("dingtalk"), null, "内容", "TEXT")))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("无权限使用渠道: dingtalk（缺少 scope: msg:dingtalk:send）");
    }

    @Test
    @DisplayName("内部服务渠道白名单外渠道被拒绝")
    void internalAllowedChannelsEnforced() {
        SenderContext sender = new SenderContext(SenderType.INTERNAL, "workflow", "工作流", "t1",
                Set.of(MessageChannel.INBOX), null);

        assertThatThrownBy(() -> sendService.send(sender, request(List.of("email"), null, "内容", "TEXT")))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("当前调用方无权使用渠道: email");
    }

    @Test
    @DisplayName("短信渠道自由内容被拒绝：必须使用模板")
    void smsRequiresTemplate() {
        SenderContext sender = new SenderContext(SenderType.INTERNAL, "workflow", "工作流", "t1", null, null);

        assertThatThrownBy(() -> sendService.send(sender, request(List.of("sms"), null, "验证码1234", "TEXT")))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("渠道 sms 必须使用模板发送");
    }

    @Test
    @DisplayName("popup=true 但渠道不含 inbox 被拒绝")
    void popupWithoutInboxRejected() {
        SenderContext sender = new SenderContext(SenderType.INTERNAL, "workflow", "工作流", "t1", null, null);

        assertThatThrownBy(() -> sendService.send(sender, request(List.of("email"), true, "内容", "TEXT")))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("弹窗提醒仅支持站内信渠道");
    }

    @Test
    @DisplayName("HTML 内容仅支持纯邮件渠道")
    void htmlOnlyAllowedForEmailOnly() {
        SenderContext sender = new SenderContext(SenderType.INTERNAL, "workflow", "工作流", "t1", null, null);

        assertThatThrownBy(() -> sendService.send(sender,
                request(List.of("inbox", "email"), null, "<p>hi</p>", "HTML")))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("HTML 内容仅支持邮件渠道");
    }

    @Test
    @DisplayName("渠道未启用受理时显式拒绝")
    void disabledChannelRejected() {
        SenderContext sender = new SenderContext(SenderType.INTERNAL, "workflow", "工作流", "t1", null, null);
        org.mockito.Mockito.doThrow(new NwaySystemException("渠道 email 未启用"))
                .when(configService).assertChannelEnabled(MessageChannel.EMAIL);

        assertThatThrownBy(() -> sendService.send(sender, request(List.of("email"), null, "内容", "TEXT")))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("渠道 email 未启用");
    }
}
