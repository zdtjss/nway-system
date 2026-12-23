package com.nway.system.message.application.send;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.TypeReference;
import com.nway.spring.jdbc.sql.fill.incrementer.IdWorker;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.message.api.MessageChannels;
import com.nway.system.message.api.SendMessageDto;
import com.nway.system.message.api.SendMessageResult;
import com.nway.system.message.application.MessageAuditService;
import com.nway.system.message.application.dispatch.DeliveryDispatcher;
import com.nway.system.message.application.target.MessageTargetService;
import com.nway.system.message.application.target.MessageTargetService.Recipient;
import com.nway.system.message.application.target.MessageTargetService.ResolvedAudience;
import com.nway.system.message.application.target.MessageTargetService.TargetSnapshot;
import com.nway.system.message.application.template.MessageTemplateService;
import com.nway.system.message.application.template.TemplateRenderer;
import com.nway.system.message.config.MessageConfigService;
import com.nway.system.message.dao.DeliveryClaimRepository;
import com.nway.system.message.dao.MessageInfoDao;
import com.nway.system.message.dao.MessageReceiverDao;
import com.nway.system.message.dao.MessageSendLogDao;
import com.nway.system.message.dao.MessageTargetDao;
import com.nway.system.message.domain.ChannelNormalizer;
import com.nway.system.message.domain.DeliveryStatus;
import com.nway.system.message.domain.MessageChannel;
import com.nway.system.message.domain.MessageErrorCodes;
import com.nway.system.message.domain.MessageStatus;
import com.nway.system.message.domain.SenderType;
import com.nway.system.message.entity.MessageInfo;
import com.nway.system.message.entity.MessageReceiver;
import com.nway.system.message.entity.MessageSendLog;
import com.nway.system.message.entity.MessageTarget;
import com.nway.system.message.entity.MessageTemplate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 消息发送应用服务：校验 → 受众解析 → 模板渲染 → 事务内落库（消息/目标/接收人/投递任务）
 * → 事务后派发（Outbox）。
 * <p>
 * 一消息一租户：消息、目标、接收人、投递任务均归属有效发送租户。
 * 幂等：同租户下 requestId 唯一，重复请求返回既有 messageId。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageSendService {

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int MAX_TARGET_ITEMS = 1000;

    private final MessageInfoDao messageInfoDao;
    private final MessageReceiverDao messageReceiverDao;
    private final MessageSendLogDao messageSendLogDao;
    private final MessageTargetDao messageTargetDao;
    private final MessageTargetService targetService;
    private final MessageTemplateService templateService;
    private final TemplateRenderer templateRenderer;
    private final MessageConfigService configService;
    private final MessageAuditService auditService;
    private final DeliveryDispatcher deliveryDispatcher;
    private final DeliveryClaimRepository claimRepository;
    private final PlatformTransactionManager transactionManager;
    private final Clock messageClock;

    private record PreparedSend(
            String title,
            String content,
            String contentType,
            List<MessageChannel> channels,
            boolean popup,
            String templateCode,
            String templateParamsJson,
            LocalDateTime expireTime,
            ResolvedAudience audience) {

        boolean onlyInbox() {
            return channels.size() == 1 && channels.get(0) == MessageChannel.INBOX;
        }

        MessageStatus initialStatus() {
            return onlyInbox() ? MessageStatus.SENT : MessageStatus.QUEUED;
        }
    }

    /**
     * 发送新消息（管理端直发 / 开放平台 / 内部服务）。
     */
    public SendMessageResult send(SenderContext sender, SendMessageDto request) {
        PreparedSend prepared = prepare(sender, request);
        String requestId = request == null ? null : normalizeRequestId(request.resolveRequestId());
        SendMessageResult existing = findIdempotent(sender, requestId);
        if (existing != null) {
            return existing;
        }
        String messageId;
        try {
            messageId = inTx(() -> persistNew(sender, prepared, requestId));
        } catch (DuplicateKeyException e) {
            SendMessageResult duplicated = findIdempotent(sender, requestId);
            if (duplicated != null) {
                return duplicated;
            }
            throw new NwaySystemException("消息发送冲突，请重试");
        }
        auditSend(sender, prepared, messageId);
        return buildResult(messageId, requestId, prepared);
    }

    /**
     * 提交草稿并发送（管理端）。
     */
    public SendMessageResult sendDraft(SenderContext sender, String draftMessageId, SendMessageDto submitRequest) {
        if (StringUtils.isBlank(draftMessageId)) {
            throw new NwaySystemException("草稿ID不能为空");
        }
        String requestId = submitRequest == null ? null : normalizeRequestId(submitRequest.resolveRequestId());
        if (requestId != null) {
            SendMessageResult existing = findIdempotent(sender, requestId);
            if (existing != null) {
                return existing;
            }
        }
        MessageInfo draft = TenantUtil.callAsSystem(() -> messageInfoDao.selectById(draftMessageId));
        if (draft == null || !sender.tenantCode().equals(draft.getTenantCode())
                || !MessageStatus.DRAFT.code().equals(draft.getStatus())) {
            throw new NwaySystemException("草稿不存在或已提交");
        }
        SendMessageDto request = fromDraft(draft);
        request.setRequestId(requestId);
        PreparedSend prepared = prepare(sender, request);
        String messageId;
        try {
            messageId = inTx(() -> persistDraftSubmit(sender, draft.getId(), prepared, requestId));
        } catch (DuplicateKeyException e) {
            SendMessageResult duplicated = findIdempotent(sender, requestId);
            if (duplicated != null) {
                return duplicated;
            }
            throw new NwaySystemException("消息发送冲突，请重试");
        }
        auditSend(sender, prepared, messageId);
        return buildResult(messageId, requestId, prepared);
    }

    // ==================== 校验与准备 ====================

    private PreparedSend prepare(SenderContext sender, SendMessageDto request) {
        if (sender == null || StringUtils.isBlank(sender.tenantCode())) {
            throw new NwaySystemException("缺少有效发送租户");
        }
        if (request == null) {
            throw new NwaySystemException("请求不能为空");
        }
        String tenantCode = sender.tenantCode();
        ChannelNormalizer.NormalizedChannels normalized =
                ChannelNormalizer.normalize(request.getChannels(), request.getPopup());
        List<MessageChannel> channels = new ArrayList<>(normalized.channels());
        for (MessageChannel channel : channels) {
            checkChannelAllowed(sender, channel);
            configService.assertChannelEnabled(channel);
        }
        if (request.getTargets() == null || request.getTargets().isEmpty()) {
            throw new NwaySystemException(MessageErrorCodes.TARGET_EMPTY);
        }
        if (request.getTargets().size() > MAX_TARGET_ITEMS) {
            throw new NwaySystemException("目标数量超过上限 " + MAX_TARGET_ITEMS);
        }

        String templateCode = StringUtils.trimToNull(request.getTemplateCode());
        String title;
        String content;
        String contentType;
        String templateParamsJson = null;
        if (templateCode != null) {
            Map<String, String> params = request.resolvedTemplateParams();
            Map<MessageChannel, MessageTemplate> templates = new LinkedHashMap<>();
            for (MessageChannel channel : channels) {
                MessageTemplate template = templateService.requireEnabledTemplate(tenantCode, templateCode, channel.getCode());
                String templateContentType = StringUtils.defaultIfBlank(template.getContentType(), "TEXT").trim().toUpperCase();
                if ("HTML".equals(templateContentType) && channels.size() > 1) {
                    throw new NwaySystemException(MessageErrorCodes.HTML_ONLY_EMAIL);
                }
                if (channel == MessageChannel.SMS && StringUtils.isBlank(template.getProviderTemplateId())) {
                    throw new NwaySystemException("短信模板必须配置供应商模板ID: " + templateCode);
                }
                templates.put(channel, template);
            }
            MessageTemplate primary = templates.get(channels.get(0));
            TemplateRenderer.RenderedContent rendered = templateRenderer.render(primary, params);
            title = rendered.title();
            content = rendered.content();
            contentType = rendered.contentType();
            if ("HTML".equals(contentType) && !(channels.size() == 1 && channels.get(0) == MessageChannel.EMAIL)) {
                throw new NwaySystemException(MessageErrorCodes.HTML_ONLY_EMAIL);
            }
            if (channels.contains(MessageChannel.SMS)) {
                // 仅短信等需要供应商模板的渠道落库变量快照，用于可靠重试；不写日志/审计
                templateParamsJson = params.isEmpty() ? null : JSON.toJSONString(params);
            }
        } else {
            if (channels.contains(MessageChannel.SMS)) {
                throw new NwaySystemException(String.format(MessageErrorCodes.TEMPLATE_REQUIRED, MessageChannel.SMS.getCode()));
            }
            TemplateRenderer.RenderedContent rendered = templateRenderer.renderFreeContent(
                    request.getTitle(), request.getContent(), request.getContentType());
            title = rendered.title();
            content = rendered.content();
            contentType = rendered.contentType();
            if ("HTML".equals(contentType) && !(channels.size() == 1 && channels.get(0) == MessageChannel.EMAIL)) {
                throw new NwaySystemException(MessageErrorCodes.HTML_ONLY_EMAIL);
            }
        }

        validateContent(channels, title, content, contentType);
        LocalDateTime now = LocalDateTime.now(messageClock);
        LocalDateTime expireTime = parseExpireTime(request.getExpireTime());
        if (expireTime != null && !expireTime.isAfter(now)) {
            throw new NwaySystemException(MessageErrorCodes.EXPIRE_TIME_INVALID);
        }
        ResolvedAudience audience = targetService.resolveStrict(tenantCode, request.getTargets());
        if (channels.contains(MessageChannel.SMS)) {
            checkSmsQuota(tenantCode, audience.recipients().size(), now);
        }
        return new PreparedSend(title, content, contentType, channels, normalized.popup(), templateCode,
                templateParamsJson, expireTime, audience);
    }

    private void checkChannelAllowed(SenderContext sender, MessageChannel channel) {
        if (sender.senderType() == SenderType.OPEN) {
            String scope = MessageChannels.sendScopeOf(channel.getCode());
            Set<String> scopes = sender.grantedScopes() == null ? Set.of() : sender.grantedScopes();
            if (scope != null && !scopes.contains("*") && !scopes.contains(scope)) {
                throw new NwaySystemException(403,
                        String.format(MessageErrorCodes.CHANNEL_SCOPE_MISSING, channel.getCode(), scope));
            }
        }
        if (sender.allowedChannels() != null && !sender.allowedChannels().contains(channel)) {
            throw new NwaySystemException(403,
                    String.format(MessageErrorCodes.CHANNEL_NOT_ALLOWED, channel.getCode()));
        }
    }

    private void validateContent(List<MessageChannel> channels, String title, String content, String contentType) {
        if (StringUtils.isBlank(content)) {
            throw new NwaySystemException("消息内容不能为空");
        }
        int maxTitle = configService.maxTitleLength();
        if (title != null && title.length() > maxTitle) {
            throw new NwaySystemException(String.format(MessageErrorCodes.TITLE_TOO_LONG, maxTitle));
        }
        if (title != null && (title.indexOf('\r') >= 0 || title.indexOf('\n') >= 0)) {
            throw new NwaySystemException(MessageErrorCodes.TITLE_HEADER_INJECTION);
        }
        int maxContent = configService.maxContentLength();
        if (content.length() > maxContent) {
            throw new NwaySystemException(String.format(MessageErrorCodes.CONTENT_TOO_LONG, maxContent));
        }
        for (MessageChannel channel : channels) {
            var capabilities = channel.capabilities();
            if ("HTML".equals(contentType) && !capabilities.supportsHtml()) {
                throw new NwaySystemException(MessageErrorCodes.HTML_ONLY_EMAIL);
            }
            if (channel == MessageChannel.EMAIL && StringUtils.isBlank(title)) {
                throw new NwaySystemException("邮件渠道必须填写标题");
            }
            if (channel != MessageChannel.SMS && content.length() > capabilities.maxContentLength()) {
                throw new NwaySystemException(
                        String.format(MessageErrorCodes.CONTENT_TOO_LONG, capabilities.maxContentLength()));
            }
        }
    }

    private void checkSmsQuota(String tenantCode, int newRecipients, LocalDateTime now) {
        int rateLimit = configService.smsRateLimitPerMinute();
        if (rateLimit > 0) {
            long count = TenantUtil.callAsSystem(() ->
                    messageSendLogDao.countByTenantChannelSince(tenantCode, MessageChannel.SMS.getCode(),
                            now.minusSeconds(60)));
            if (count + newRecipients > rateLimit) {
                throw new NwaySystemException(429, MessageErrorCodes.SMS_RATE_LIMITED);
            }
        }
        int dailyLimit = configService.smsDailyLimit();
        if (dailyLimit > 0) {
            long count = TenantUtil.callAsSystem(() ->
                    messageSendLogDao.countByTenantChannelSince(tenantCode, MessageChannel.SMS.getCode(),
                            now.toLocalDate().atStartOfDay()));
            if (count + newRecipients > dailyLimit) {
                throw new NwaySystemException(429, MessageErrorCodes.SMS_DAILY_LIMIT);
            }
        }
    }

    private LocalDateTime parseExpireTime(String raw) {
        if (StringUtils.isBlank(raw)) {
            return null;
        }
        try {
            return LocalDateTime.parse(raw.trim(), TIME_FORMATTER);
        } catch (DateTimeParseException e) {
            throw new NwaySystemException("过期时间格式应为 yyyy-MM-dd HH:mm:ss");
        }
    }

    // ==================== 持久化（事务内） ====================

    private String persistNew(SenderContext sender, PreparedSend prepared, String requestId) {
        LocalDateTime now = LocalDateTime.now(messageClock);
        List<String> channelCodes = prepared.channels().stream().map(MessageChannel::getCode).toList();
        MessageInfo message = new MessageInfo();
        message.setTitle(StringUtils.defaultString(prepared.title()));
        message.setContent(prepared.content());
        message.setContentType(prepared.contentType());
        message.setSenderId(StringUtils.left(sender.senderId(), 32));
        message.setSenderName(StringUtils.left(StringUtils.defaultString(sender.senderName()), 32));
        message.setSenderType(sender.senderType().code());
        message.setCreatorId(StringUtils.left(sender.senderId(), 10));
        message.setCreatorName(StringUtils.left(StringUtils.defaultString(sender.senderName()), 10));
        message.setStatus(prepared.initialStatus().code());
        message.setChannels(JSON.toJSONString(channelCodes));
        message.setPopup(prepared.popup());
        message.setTemplateCode(prepared.templateCode());
        message.setTemplateParams(prepared.templateParamsJson());
        message.setClientRequestId(requestId);
        message.setSendTime(now);
        message.setExpireTime(prepared.expireTime());
        message.setTenantCode(sender.tenantCode());
        messageInfoDao.insert(message);
        if (StringUtils.isBlank(message.getId())) {
            throw new NwaySystemException("消息创建失败");
        }
        persistReceiversAndDeliveries(message, prepared, now);
        deliveryDispatcher.dispatchAfterCommit(message.getId());
        return message.getId();
    }

    private String persistDraftSubmit(SenderContext sender, String messageId, PreparedSend prepared, String requestId) {
        LocalDateTime now = LocalDateTime.now(messageClock);
        List<String> channelCodes = prepared.channels().stream().map(MessageChannel::getCode).toList();
        MessageInfo message = new MessageInfo();
        message.setId(messageId);
        message.setTitle(StringUtils.defaultString(prepared.title()));
        message.setContent(prepared.content());
        message.setContentType(prepared.contentType());
        message.setChannels(JSON.toJSONString(channelCodes));
        message.setPopup(prepared.popup());
        message.setTemplateCode(prepared.templateCode());
        message.setTemplateParams(prepared.templateParamsJson());
        message.setStatus(prepared.initialStatus().code());
        message.setSendTime(now);
        message.setExpireTime(prepared.expireTime());
        message.setClientRequestId(requestId);
        messageInfoDao.updateSubmit(message);
        messageTargetDao.deleteByMessageId(messageId);
        messageTargetDao.insertBatch(targetService.toTargetEntities(messageId, prepared.audience().snapshots()));
        message.setTenantCode(sender.tenantCode());
        message.setSenderId(StringUtils.left(sender.senderId(), 32));
        message.setCreatorId(StringUtils.left(sender.senderId(), 10));
        message.setCreatorName(StringUtils.left(StringUtils.defaultString(sender.senderName()), 10));
        persistReceiversAndDeliveries(message, prepared, now);
        deliveryDispatcher.dispatchAfterCommit(messageId);
        return messageId;
    }

    private void persistReceiversAndDeliveries(MessageInfo message, PreparedSend prepared, LocalDateTime now) {
        List<MessageReceiver> receivers = new ArrayList<>();
        for (Recipient recipient : prepared.audience().recipients()) {
            MessageReceiver receiver = new MessageReceiver();
            receiver.setId(IdWorker.getIdStr());
            receiver.setMessageId(message.getId());
            receiver.setUserId(recipient.userId());
            receiver.setTenantCode(message.getTenantCode());
            receiver.setIsRead(false);
            // is_new 语义：仅 popup=1 的消息作为待弹窗提醒
            receiver.setIsNew(prepared.popup());
            receiver.setCreatorId(message.getCreatorId());
            receiver.setCreatorName(message.getCreatorName());
            receivers.add(receiver);
        }
        messageReceiverDao.insertBatch(receivers);
        int maxRetry = configService.retryMaxRetry();
        List<MessageSendLog> logs = new ArrayList<>();
        for (MessageChannel channel : prepared.channels()) {
            for (MessageReceiver receiver : receivers) {
                MessageSendLog logEntry = new MessageSendLog();
                logEntry.setId(IdWorker.getIdStr());
                logEntry.setTenantCode(message.getTenantCode());
                logEntry.setMessageId(message.getId());
                logEntry.setReceiverId(receiver.getId());
                logEntry.setUserId(receiver.getUserId());
                logEntry.setChannel(channel.getCode());
                logEntry.setRetryCount(0);
                logEntry.setMaxRetry(maxRetry);
                logEntry.setReceiptStatus("unknown");
                logEntry.setCreatorId(message.getCreatorId());
                logEntry.setCreatorName(message.getCreatorName());
                if (channel == MessageChannel.INBOX) {
                    logEntry.setStatus(DeliveryStatus.SUCCESS.code());
                    logEntry.setProvider("inbox");
                    logEntry.setSendTime(now);
                    logEntry.setLastAttemptTime(now);
                } else {
                    logEntry.setStatus(DeliveryStatus.PENDING.code());
                }
                logs.add(logEntry);
            }
        }
        messageSendLogDao.insertBatch(logs);
    }

    // ==================== 幂等与结果 ====================

    private SendMessageResult findIdempotent(SenderContext sender, String requestId) {
        if (requestId == null) {
            return null;
        }
        MessageInfo existing = TenantUtil.callAsSystem(
                () -> messageInfoDao.queryByIdempotent(sender.tenantCode(), requestId));
        if (existing == null) {
            return null;
        }
        if (!sender.senderType().code().equals(existing.getSenderType())
                || !java.util.Objects.equals(StringUtils.left(sender.senderId(), 32), existing.getSenderId())) {
            throw new NwaySystemException(String.format(MessageErrorCodes.REQUEST_ID_CONFLICT, requestId));
        }
        long recipientCount = TenantUtil.callAsSystem(() -> claimRepository.countReceivers(existing.getId()));
        return new SendMessageResult(existing.getId(), requestId, existing.getStatus(),
                parseChannelCodes(existing.getChannels()), (int) recipientCount, true);
    }

    private String normalizeRequestId(String requestId) {
        if (StringUtils.isBlank(requestId)) {
            return null;
        }
        String trimmed = requestId.trim();
        if (trimmed.length() > 64) {
            throw new NwaySystemException("请求标识不能超过 64 字符");
        }
        return trimmed;
    }

    private SendMessageResult buildResult(String messageId, String requestId, PreparedSend prepared) {
        List<String> channelCodes = prepared.channels().stream().map(MessageChannel::getCode).toList();
        return new SendMessageResult(messageId, requestId, prepared.initialStatus().code(), channelCodes,
                prepared.audience().recipients().size(), true);
    }

    private <T> T inTx(Supplier<T> action) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        return template.execute(status -> action.get());
    }

    private SendMessageDto fromDraft(MessageInfo draft) {
        SendMessageDto request = new SendMessageDto();
        request.setTitle(draft.getTitle());
        request.setContent(draft.getContent());
        request.setContentType(draft.getContentType());
        request.setChannels(parseChannelCodes(draft.getChannels()));
        request.setPopup(draft.getPopup());
        request.setTemplateCode(draft.getTemplateCode());
        if (StringUtils.isNotBlank(draft.getTemplateParams())) {
            try {
                Map<String, String> params = JSON.parseObject(draft.getTemplateParams(),
                        new TypeReference<Map<String, String>>() {
                        });
                request.setTemplateParams(params);
            } catch (RuntimeException ignored) {
                // 解析失败按无变量处理，由模板校验报缺失变量
            }
        }
        List<MessageTarget> targets = TenantUtil.callAsSystem(() -> messageTargetDao.queryByMessageId(draft.getId()));
        request.setTargets(targetService.fromTargetEntities(targets));
        if (draft.getExpireTime() != null) {
            request.setExpireTime(draft.getExpireTime().format(TIME_FORMATTER));
        }
        return request;
    }

    private List<String> parseChannelCodes(String channelsJson) {
        if (StringUtils.isBlank(channelsJson)) {
            return List.of();
        }
        try {
            List<String> raw = JSON.parseArray(channelsJson, String.class);
            List<String> result = new ArrayList<>();
            if (raw != null) {
                for (String item : raw) {
                    MessageChannel channel = MessageChannel.ofNullable(item);
                    if (channel != null && !result.contains(channel.getCode())) {
                        result.add(channel.getCode());
                    }
                }
            }
            return result;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private void auditSend(SenderContext sender, PreparedSend prepared, String messageId) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("messageId", messageId);
        detail.put("tenantCode", sender.tenantCode());
        detail.put("senderType", sender.senderType().code());
        detail.put("senderId", sender.senderId());
        detail.put("channels", prepared.channels().stream().map(MessageChannel::getCode).toList());
        detail.put("popup", prepared.popup());
        detail.put("templateCode", prepared.templateCode());
        Map<String, Integer> targetCounts = new LinkedHashMap<>();
        for (TargetSnapshot snapshot : prepared.audience().snapshots()) {
            targetCounts.merge(snapshot.type().getName(), 1, Integer::sum);
        }
        detail.put("targets", targetCounts);
        detail.put("recipientCount", prepared.audience().recipients().size());
        detail.put("result", "ACCEPTED");
        auditService.record("MSG_SEND", "/message/send", detail);
    }
}
