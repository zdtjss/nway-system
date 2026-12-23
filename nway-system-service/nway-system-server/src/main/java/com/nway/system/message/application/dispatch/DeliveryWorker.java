package com.nway.system.message.application.dispatch;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.TypeReference;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.identity.entity.User;
import com.nway.system.message.channel.ChannelSenderRegistry;
import com.nway.system.message.channel.MessageChannelSender;
import com.nway.system.message.channel.MessageDeliveryException;
import com.nway.system.message.config.MessageConfigService;
import com.nway.system.message.dao.DeliveryClaimRepository;
import com.nway.system.message.dao.MessageInfoDao;
import com.nway.system.message.dao.MessageReceiverDao;
import com.nway.system.message.dao.MessageSendLogDao;
import com.nway.system.message.dao.MessageTargetQueryDao;
import com.nway.system.message.dao.MessageTemplateDao;
import com.nway.system.message.domain.DeliveryRequest;
import com.nway.system.message.domain.DeliveryResult;
import com.nway.system.message.domain.DeliveryStatus;
import com.nway.system.message.domain.MessageChannel;
import com.nway.system.message.domain.MessageErrorCodes;
import com.nway.system.message.entity.MessageInfo;
import com.nway.system.message.entity.MessageReceiver;
import com.nway.system.message.entity.MessageSendLog;
import com.nway.system.message.entity.MessageTemplate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 投递执行器：按任务 ID 抢占（条件 UPDATE + 租约）→ 调用渠道发送器 → 回写结果 → 汇总消息状态。
 * <p>
 * 多实例安全：仅抢占成功的实例发送；回写按 id + lock_owner 保护。
 * 投递语义：外部渠道至少一次；不可重试错误直接终止。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeliveryWorker {

    private final DeliveryClaimRepository claimRepository;
    private final MessageSendLogDao sendLogDao;
    private final MessageInfoDao messageInfoDao;
    private final MessageReceiverDao receiverDao;
    private final MessageTargetQueryDao targetQueryDao;
    private final MessageTemplateDao templateDao;
    private final ChannelSenderRegistry senderRegistry;
    private final MessageConfigService configService;
    private final MessageStatusRecomputer statusRecomputer;
    private final Clock messageClock;

    /**
     * 异步处理单个投递任务（由独立 Bean 调用以触发 Spring 代理）。
     */
    @Async("messageTaskExecutor")
    public void processAsync(String deliveryId) {
        try {
            TenantUtil.callAsSystem(() -> {
                processInternal(deliveryId);
                return null;
            });
        } catch (Exception e) {
            log.error("消息投递任务处理异常 deliveryId={} reason={}", deliveryId,
                    StringUtils.left(StringUtils.defaultString(e.getMessage()), 300), e);
        }
    }

    private void processInternal(String deliveryId) {
        String lockOwner = "worker-" + UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now(messageClock);
        LocalDateTime lockedUntil = now.plusSeconds(configService.dispatchLeaseSeconds());
        int claimed = claimRepository.claim(deliveryId, lockOwner, now, lockedUntil);
        if (claimed != 1) {
            return;
        }
        MessageSendLog logEntry = sendLogDao.selectById(deliveryId);
        if (logEntry == null) {
            return;
        }
        MessageInfo message = messageInfoDao.selectById(logEntry.getMessageId());
        MessageReceiver receiver = receiverDao.selectById(logEntry.getReceiverId());
        User user = targetQueryDao.findUserByEmployeeId(logEntry.getUserId());
        if (message == null || receiver == null || user == null) {
            completeFailure(logEntry, lockOwner, null, null,
                    "消息或接收人不存在", false, now);
            statusRecomputer.recompute(logEntry.getMessageId());
            return;
        }
        MessageChannel channel = MessageChannel.ofNullable(logEntry.getChannel());
        if (channel == null) {
            completeFailure(logEntry, lockOwner, null, null,
                    "无效的消息渠道: " + logEntry.getChannel(), false, now);
            statusRecomputer.recompute(logEntry.getMessageId());
            return;
        }
        long start = System.currentTimeMillis();
        if (channel == MessageChannel.INBOX) {
            claimRepository.completeSuccess(deliveryId, lockOwner, "inbox", null, now);
            log.info("消息投递完成 messageId={} receiverId={} channel=inbox attempt={} provider=inbox durationMs={}",
                    message.getId(), receiver.getId(), attemptOf(logEntry), System.currentTimeMillis() - start);
            statusRecomputer.recompute(message.getId());
            return;
        }
        String disabledReason = configService.disabledReason(channel);
        if (disabledReason != null) {
            completeFailure(logEntry, lockOwner, channel.getCode(), null,
                    disabledReason, false, now);
            statusRecomputer.recompute(message.getId());
            return;
        }
        MessageTemplate template = null;
        String providerTemplateId = null;
        String signName = null;
        Map<String, String> variables = Map.of();
        if (StringUtils.isNotBlank(message.getTemplateCode())) {
            template = templateDao.queryByCode(message.getTenantCode(), message.getTemplateCode(), channel.getCode());
            if (channel == MessageChannel.SMS && template == null) {
                completeFailure(logEntry, lockOwner, channel.getCode(), null,
                        "模板不存在: " + message.getTemplateCode(), false, now);
                statusRecomputer.recompute(message.getId());
                return;
            }
            if (template != null) {
                providerTemplateId = template.getProviderTemplateId();
                signName = template.getSignName();
            }
            variables = parseVariables(message.getTemplateParams());
        }
        DeliveryRequest request = new DeliveryRequest(
                message.getId(), receiver.getId(), receiver.getUserId(), channel,
                message.getTitle(), message.getContent(), StringUtils.defaultIfBlank(message.getContentType(), "TEXT"),
                message.getTemplateCode(), providerTemplateId, signName, variables, user, template);
        MessageChannelSender sender = senderRegistry.require(channel);
        DeliveryResult result;
        try {
            sender.validateRecipient(request);
            result = sender.send(request);
            if (result == null) {
                result = DeliveryResult.permanentFailure(sender.provider(), MessageErrorCodes.ERR_PROVIDER_BUSINESS,
                        "渠道未返回结果");
            }
        } catch (MessageDeliveryException e) {
            result = e.toResult(sender.provider());
        } catch (Exception e) {
            log.error("消息投递异常 messageId={} receiverId={} channel={} attempt={} reason={}",
                    message.getId(), receiver.getId(), channel.getCode(), attemptOf(logEntry),
                    StringUtils.left(StringUtils.defaultString(e.getMessage()), 300), e);
            result = DeliveryResult.retryableFailure(sender.provider(), MessageErrorCodes.ERR_PROVIDER_NETWORK,
                    "渠道发送异常: " + StringUtils.left(StringUtils.defaultString(e.getMessage()), 300));
        }
        long durationMs = System.currentTimeMillis() - start;
        LocalDateTime finishTime = LocalDateTime.now(messageClock);
        if (result.success()) {
            claimRepository.completeSuccess(deliveryId, lockOwner, result.provider(),
                    result.providerMessageId(), finishTime);
            log.info("消息投递完成 messageId={} receiverId={} channel={} attempt={} provider={} durationMs={}",
                    message.getId(), receiver.getId(), channel.getCode(), attemptOf(logEntry),
                    result.provider(), durationMs);
        } else {
            String errorText = StringUtils.defaultIfBlank(result.errorMessage(), result.errorCode());
            completeFailure(logEntry, lockOwner, result.provider(), result.providerMessageId(),
                    errorText, result.retryable(), finishTime);
            log.warn("消息投递失败 messageId={} receiverId={} channel={} attempt={} provider={} errorCode={} "
                            + "retryable={} durationMs={}",
                    message.getId(), receiver.getId(), channel.getCode(), attemptOf(logEntry),
                    result.provider(), result.errorCode(), result.retryable(), durationMs);
        }
        statusRecomputer.recompute(message.getId());
    }

    private void completeFailure(MessageSendLog logEntry, String lockOwner, String provider,
                                 String providerMessageId, String errorMessage, boolean retryable,
                                 LocalDateTime now) {
        int retryCount = (logEntry.getRetryCount() == null ? 0 : logEntry.getRetryCount()) + 1;
        int maxRetry = logEntry.getMaxRetry() == null ? configService.retryMaxRetry() : logEntry.getMaxRetry();
        LocalDateTime nextRetryTime = null;
        if (retryable && retryCount < maxRetry) {
            List<Integer> backoff = configService.retryBackoffSeconds();
            int idx = Math.max(0, Math.min(retryCount - 1, backoff.size() - 1));
            nextRetryTime = now.plusSeconds(backoff.get(idx));
        }
        String errorMsg = StringUtils.left(StringUtils.defaultIfBlank(errorMessage, "发送失败"), 1000);
        claimRepository.completeFailure(logEntry.getId(), lockOwner, provider, providerMessageId,
                errorMsg, retryCount, nextRetryTime, now);
    }

    private static int attemptOf(MessageSendLog logEntry) {
        return (logEntry.getRetryCount() == null ? 0 : logEntry.getRetryCount()) + 1;
    }

    private static Map<String, String> parseVariables(String json) {
        if (StringUtils.isBlank(json)) {
            return Map.of();
        }
        try {
            Map<String, String> map = JSON.parseObject(json, new TypeReference<Map<String, String>>() {
            });
            return map == null ? Map.of() : map;
        } catch (RuntimeException e) {
            return Map.of();
        }
    }
}
