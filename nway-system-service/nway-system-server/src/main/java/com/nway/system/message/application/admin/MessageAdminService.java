package com.nway.system.message.application.admin;

import com.alibaba.fastjson2.JSON;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.common.web.PageVo;
import com.nway.system.message.api.SendMessageDto;
import com.nway.system.message.api.SendMessageResult;
import com.nway.system.message.application.MessageAuditService;
import com.nway.system.message.application.MessageTenantSupport;
import com.nway.system.message.application.dispatch.DeliveryDispatcher;
import com.nway.system.message.application.dispatch.MessageStatusRecomputer;
import com.nway.system.message.application.send.MessageSendService;
import com.nway.system.message.application.send.SenderContext;
import com.nway.system.message.application.target.MessageTargetService;
import com.nway.system.message.config.MessageConfigService;
import com.nway.system.message.dao.DeliveryClaimRepository;
import com.nway.system.message.dao.MessageInfoDao;
import com.nway.system.message.dao.MessageReceiverDao;
import com.nway.system.message.dao.MessageSendLogDao;
import com.nway.system.message.dao.MessageTargetDao;
import com.nway.system.message.dao.MessageTargetQueryDao;
import com.nway.system.message.domain.ChannelNormalizer;
import com.nway.system.message.domain.DeliveryStatus;
import com.nway.system.message.domain.MessageChannel;
import com.nway.system.message.domain.MessageErrorCodes;
import com.nway.system.message.domain.MessageStatus;
import com.nway.system.message.domain.MessageTargetType;
import com.nway.system.message.entity.MessageInfo;
import com.nway.system.message.entity.MessageReceiver;
import com.nway.system.message.entity.MessageSendLog;
import com.nway.system.message.entity.MessageTarget;
import com.nway.system.message.web.model.ChannelStatVO;
import com.nway.system.message.web.model.MessageChannelVO;
import com.nway.system.message.web.model.MessageDetailVO;
import com.nway.system.message.web.model.MessageManageVO;
import com.nway.system.message.web.model.MessageQuery;
import com.nway.system.message.web.model.MessageSendLogVO;
import com.nway.system.message.web.model.MessageTargetVO;
import com.nway.system.message.web.model.TargetDeptVO;
import com.nway.system.message.web.model.TargetPreviewRequest;
import com.nway.system.message.web.model.TargetPreviewVO;
import com.nway.system.message.web.model.TargetRoleVO;
import com.nway.system.message.web.model.TargetUserVO;
import com.nway.system.tenant.service.TenantNameResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 管理端消息中心：预览受众、草稿、提交发送、检索、详情、日志、重发、撤回、删除草稿。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageAdminService {

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final MessageInfoDao messageInfoDao;
    private final MessageReceiverDao messageReceiverDao;
    private final MessageSendLogDao messageSendLogDao;
    private final MessageTargetDao messageTargetDao;
    private final MessageTargetQueryDao targetQueryDao;
    private final MessageTargetService targetService;
    private final MessageSendService sendService;
    private final MessageConfigService configService;
    private final MessageTenantSupport tenantSupport;
    private final MessageAuditService auditService;
    private final DeliveryClaimRepository claimRepository;
    private final DeliveryDispatcher deliveryDispatcher;
    private final MessageStatusRecomputer statusRecomputer;
    private final TenantNameResolver tenantNameResolver;
    private final PlatformTransactionManager transactionManager;
    private final Clock messageClock;

    private record DraftFields(String title, String content, String contentType, List<MessageChannel> channels,
                               boolean popup, String templateCode, String templateParamsJson,
                               LocalDateTime expireTime) {
    }

    // ==================== 预览 ====================

    public TargetPreviewVO preview(TargetPreviewRequest request) {
        String tenant = tenantSupport.effectiveTenant(request == null ? null : request.getTargetTenantCode());
        return targetService.preview(tenant, request == null ? null : request.getTargets(),
                request == null ? null : request.getChannels());
    }

    /**
     * 渠道目录：返回全部渠道的能力声明与当前启用状态，供发送页动态渲染。
     */
    public List<MessageChannelVO> getChannelCatalog() {
        List<MessageChannelVO> result = new ArrayList<>();
        for (MessageChannel channel : MessageChannel.values()) {
            MessageChannelVO vo = new MessageChannelVO();
            vo.setChannel(channel.getCode());
            vo.setName(channel.getDesc());
            vo.setEnabled(configService.isChannelEnabled(channel));
            vo.setDisabledReason(configService.disabledReason(channel));
            vo.setTemplateRequired(channel.capabilities().templateRequired());
            vo.setSupportsTitle(channel.capabilities().supportsTitle());
            vo.setSupportsHtml(channel.capabilities().supportsHtml());
            vo.setSupportsBatch(channel.capabilities().supportsBatch());
            vo.setSupportsReceipt(channel.capabilities().supportsReceipt());
            vo.setMaxContentLength(channel.capabilities().maxContentLength());
            result.add(vo);
        }
        return result;
    }

    // ==================== 目标选择器 ====================

    public List<TargetDeptVO> getTargetDeptTree() {
        String tenant = tenantSupport.effectiveTenant(null);
        return targetService.listDeptTree(tenant);
    }

    public List<TargetUserVO> searchTargetUsers(String keyword, String deptId) {
        String tenant = tenantSupport.effectiveTenant(null);
        return targetService.searchUsers(tenant, keyword, deptId);
    }

    public List<TargetRoleVO> searchTargetRoles(String keyword) {
        String tenant = tenantSupport.effectiveTenant(null);
        return targetService.searchRoles(tenant, keyword);
    }

    // ==================== 草稿 ====================

    public String createDraft(SendMessageDto request) {
        if (request == null) {
            throw new NwaySystemException("请求不能为空");
        }
        LoginUser user = tenantSupport.requireLogin();
        String tenant = tenantSupport.effectiveTenant(request.getTargetTenantCode());
        DraftFields fields = validateDraft(request, tenant);
        List<MessageTarget> targets = targetService.buildDraftTargets(null, tenant, request.getTargets());
        LocalDateTime now = LocalDateTime.now(messageClock);

        TransactionTemplate template = new TransactionTemplate(transactionManager);
        String messageId = template.execute(status -> {
            MessageInfo message = new MessageInfo();
            message.setTitle(fields.title());
            message.setContent(fields.content());
            message.setContentType(fields.contentType());
            message.setSenderId(StringUtils.left(user.getEmployeeId(), 32));
            message.setSenderName(StringUtils.left(StringUtils.defaultString(user.getRealName()), 32));
            message.setCreatorId(StringUtils.left(user.getEmployeeId(), 10));
            message.setCreatorName(StringUtils.left(StringUtils.defaultString(user.getRealName()), 10));
            message.setSenderType(com.nway.system.message.domain.SenderType.USER.code());
            message.setStatus(MessageStatus.DRAFT.code());
            message.setChannels(JSON.toJSONString(fields.channels().stream().map(MessageChannel::getCode).toList()));
            message.setPopup(fields.popup());
            message.setTemplateCode(fields.templateCode());
            message.setTemplateParams(fields.templateParamsJson());
            message.setExpireTime(fields.expireTime());
            message.setSendTime(now);
            message.setTenantCode(tenant);
            messageInfoDao.insert(message);
            if (StringUtils.isBlank(message.getId())) {
                throw new NwaySystemException("草稿创建失败");
            }
            for (MessageTarget target : targets) {
                target.setMessageId(message.getId());
            }
            messageTargetDao.insertBatch(targets);
            return message.getId();
        });
        Map<String, Object> detail = draftAuditDetail(messageId, tenant, fields, targets.size());
        auditService.record("MSG_DRAFT_CREATE", "/message/manage/save", detail);
        return messageId;
    }

    public void updateDraft(String messageId, SendMessageDto request) {
        if (StringUtils.isBlank(messageId)) {
            throw new NwaySystemException("草稿ID不能为空");
        }
        if (request == null) {
            throw new NwaySystemException("请求不能为空");
        }
        String tenant = tenantSupport.effectiveTenant(request.getTargetTenantCode());
        MessageInfo existing = TenantUtil.callAsSystem(() -> messageInfoDao.selectById(messageId));
        if (existing == null || !tenant.equals(existing.getTenantCode())
                || !MessageStatus.DRAFT.code().equals(existing.getStatus())) {
            throw new NwaySystemException("草稿不存在或已提交");
        }
        DraftFields fields = validateDraft(request, tenant);
        List<MessageTarget> targets = targetService.buildDraftTargets(messageId, tenant, request.getTargets());
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.executeWithoutResult(status -> {
            MessageInfo update = new MessageInfo();
            update.setId(messageId);
            update.setTitle(fields.title());
            update.setContent(fields.content());
            update.setContentType(fields.contentType());
            update.setChannels(JSON.toJSONString(fields.channels().stream().map(MessageChannel::getCode).toList()));
            update.setPopup(fields.popup());
            update.setTemplateCode(fields.templateCode());
            update.setTemplateParams(fields.templateParamsJson());
            update.setExpireTime(fields.expireTime());
            messageInfoDao.updateDraft(update);
            messageTargetDao.deleteByMessageId(messageId);
            messageTargetDao.insertBatch(targets);
        });
        auditService.record("MSG_DRAFT_UPDATE", "/message/manage/draft/update",
                draftAuditDetail(messageId, tenant, fields, targets.size()));
    }

    public void deleteDraft(String messageId) {
        if (StringUtils.isBlank(messageId)) {
            throw new NwaySystemException("草稿ID不能为空");
        }
        MessageInfo existing = TenantUtil.callAsSystem(() -> messageInfoDao.selectById(messageId));
        if (existing == null) {
            throw new NwaySystemException("消息不存在");
        }
        tenantSupport.assertCanAccessTenant(existing.getTenantCode());
        if (!MessageStatus.DRAFT.code().equals(existing.getStatus())) {
            throw new NwaySystemException("仅草稿消息可删除");
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.executeWithoutResult(status -> {
            messageTargetDao.deleteByMessageId(messageId);
            messageInfoDao.deleteDraft(messageId);
        });
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("messageId", messageId);
        detail.put("tenantCode", existing.getTenantCode());
        detail.put("result", "DELETED");
        auditService.record("MSG_DRAFT_DELETE", "/message/manage/delete", detail);
    }

    // ==================== 发送 ====================

    public SendMessageResult submitSend(String draftMessageId, SendMessageDto request) {
        LoginUser user = tenantSupport.requireLogin();
        String tenant;
        if (StringUtils.isNotBlank(draftMessageId)
                && (request == null || StringUtils.isBlank(request.getTargetTenantCode()))) {
            // 草稿提交：未显式指定租户时以草稿归属租户为准（并校验当前用户可访问）
            MessageInfo draft = TenantUtil.callAsSystem(() -> messageInfoDao.selectById(draftMessageId));
            if (draft != null) {
                tenantSupport.assertCanAccessTenant(draft.getTenantCode());
                tenant = draft.getTenantCode();
            } else {
                tenant = tenantSupport.effectiveTenant(null);
            }
        } else {
            tenant = tenantSupport.effectiveTenant(request == null ? null : request.getTargetTenantCode());
        }
        SenderContext sender = SenderContext.user(user, tenant);
        if (StringUtils.isBlank(draftMessageId)) {
            return sendService.send(sender, request);
        }
        return sendService.sendDraft(sender, draftMessageId, request);
    }

    // ==================== 查询 ====================

    public PageVo<MessageManageVO> getManageList(MessageQuery query) {
        MessageQuery safeQuery = query == null ? new MessageQuery() : query;
        com.nway.spring.jdbc.pagination.Page<MessageInfo> page = messageInfoDao.queryPage(safeQuery);
        if (page == null || CollectionUtils.isEmpty(page.getPageData())) {
            return new PageVo<>(Collections.emptyList(), 0L);
        }
        List<MessageInfo> messageList = page.getPageData();
        List<String> messageIds = messageList.stream().map(MessageInfo::getId).toList();
        List<MessageReceiver> receivers = TenantUtil.callAsSystem(
                () -> messageReceiverDao.queryByMessageIds(messageIds));
        Map<String, List<MessageReceiver>> receiverGroup = receivers.stream()
                .collect(Collectors.groupingBy(MessageReceiver::getMessageId));
        List<MessageManageVO> voList = new ArrayList<>(messageList.size());
        for (MessageInfo message : messageList) {
            MessageManageVO vo = new MessageManageVO();
            vo.setMessageId(message.getId());
            vo.setTitle(message.getTitle());
            vo.setContent(message.getContent());
            vo.setSenderId(message.getSenderId());
            vo.setSenderName(message.getSenderName());
            vo.setSenderType(message.getSenderType());
            vo.setStatus(message.getStatus());
            vo.setPopup(message.getPopup());
            vo.setTemplateCode(message.getTemplateCode());
            vo.setSendTime(message.getSendTime());
            vo.setExpireTime(message.getExpireTime());
            vo.setCreateTime(message.getCreateTime());
            vo.setChannels(parseChannels(message.getChannels()));
            vo.setTenantCode(message.getTenantCode());
            List<MessageReceiver> group = receiverGroup.getOrDefault(message.getId(), Collections.emptyList());
            vo.setReceiverCount(group.size());
            vo.setReadCount((int) group.stream().filter(r -> Boolean.TRUE.equals(r.getIsRead())).count());
            voList.add(vo);
        }
        fillTenantNames(voList);
        return new PageVo<>(voList, page.getTotal());
    }

    public MessageDetailVO getDetail(String messageId) {
        MessageInfo message = requireAccessibleMessage(messageId);
        MessageDetailVO vo = new MessageDetailVO();
        vo.setMessageId(message.getId());
        vo.setTitle(message.getTitle());
        vo.setContent(message.getContent());
        vo.setContentType(StringUtils.defaultIfBlank(message.getContentType(), "TEXT"));
        vo.setSenderId(message.getSenderId());
        vo.setSenderName(message.getSenderName());
        vo.setSenderType(message.getSenderType());
        vo.setStatus(message.getStatus());
        vo.setChannels(parseChannels(message.getChannels()));
        vo.setPopup(message.getPopup());
        vo.setTemplateCode(message.getTemplateCode());
        vo.setSendTime(message.getSendTime());
        vo.setExpireTime(message.getExpireTime());
        vo.setCreateTime(message.getCreateTime());
        vo.setTenantCode(message.getTenantCode());
        vo.setTenantName(resolveTenantNames(Set.of(message.getTenantCode())).get(message.getTenantCode()));

        List<MessageTarget> targets = TenantUtil.callAsSystem(() -> messageTargetDao.queryByMessageId(messageId));
        List<MessageTargetVO> targetVOList = new ArrayList<>();
        for (MessageTarget target : targets) {
            MessageTargetVO targetVO = new MessageTargetVO();
            targetVO.setTargetType(target.getTargetType());
            MessageTargetType type = target.getTargetType() == null ? null
                    : MessageTargetType.parse(target.getTargetType(), null);
            targetVO.setTypeName(type == null ? null : type.getName());
            targetVO.setTargetId(target.getTargetId());
            targetVO.setTargetName(target.getTargetName());
            targetVOList.add(targetVO);
        }
        vo.setTargets(targetVOList);

        List<MessageReceiver> receivers = TenantUtil.callAsSystem(() -> messageReceiverDao.queryByMessageId(messageId));
        vo.setReceiverCount(receivers.size());
        vo.setReadCount((int) receivers.stream().filter(r -> Boolean.TRUE.equals(r.getIsRead())).count());
        List<MessageSendLog> logs = TenantUtil.callAsSystem(() -> messageSendLogDao.queryByMessage(messageId));
        vo.setChannelStats(buildChannelStats(logs));
        return vo;
    }

    public List<MessageSendLogVO> getSendLogs(String messageId) {
        requireAccessibleMessage(messageId);
        List<MessageSendLog> logs = TenantUtil.callAsSystem(() -> messageSendLogDao.queryByMessage(messageId));
        Set<String> userIds = logs.stream().map(MessageSendLog::getUserId).collect(Collectors.toSet());
        Map<String, String> userNameMap = new HashMap<>();
        if (!userIds.isEmpty()) {
            TenantUtil.callAsSystem(() -> {
                for (com.nway.system.identity.entity.User user : targetQueryDao.queryUsersByEmployeeIds(userIds)) {
                    userNameMap.put(user.getEmployeeId(), user.getRealName());
                }
                return null;
            });
        }
        List<MessageSendLogVO> result = new ArrayList<>();
        for (MessageSendLog logEntry : logs) {
            MessageSendLogVO vo = new MessageSendLogVO();
            vo.setId(logEntry.getId());
            vo.setMessageId(logEntry.getMessageId());
            vo.setReceiverId(logEntry.getReceiverId());
            vo.setUserId(logEntry.getUserId());
            vo.setUserName(userNameMap.get(logEntry.getUserId()));
            vo.setChannel(logEntry.getChannel());
            vo.setStatus(logEntry.getStatus());
            vo.setProvider(logEntry.getProvider());
            vo.setProviderMessageId(logEntry.getProviderMessageId());
            vo.setErrorMsg(logEntry.getErrorMsg());
            vo.setRetryCount(logEntry.getRetryCount());
            vo.setMaxRetry(logEntry.getMaxRetry());
            vo.setSendTime(logEntry.getSendTime());
            vo.setLastAttemptTime(logEntry.getLastAttemptTime());
            vo.setNextRetryTime(logEntry.getNextRetryTime());
            vo.setReceiptStatus(logEntry.getReceiptStatus());
            vo.setReceiptTime(logEntry.getReceiptTime());
            result.add(vo);
        }
        return result;
    }

    // ==================== 管理动作 ====================

    public int resendFailed(String messageId, String receiverId, String channel) {
        MessageInfo message = requireAccessibleMessage(messageId);
        if (MessageStatus.DRAFT.code().equals(message.getStatus())) {
            throw new NwaySystemException("草稿消息请先提交发送");
        }
        String canonicalChannel = StringUtils.isBlank(channel)
                ? null : ChannelNormalizer.normalizeSingle(channel).getCode();
        LocalDateTime now = LocalDateTime.now(messageClock);
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        Integer updated = template.execute(status -> {
            int rows = claimRepository.resetFailedToPending(messageId, receiverId, canonicalChannel, now);
            if (rows > 0) {
                statusRecomputer.recompute(messageId);
                deliveryDispatcher.dispatchAfterCommit(messageId);
            }
            return rows;
        });
        if (updated == null || updated == 0) {
            throw new NwaySystemException("没有可重发的失败投递任务");
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("messageId", messageId);
        detail.put("tenantCode", message.getTenantCode());
        detail.put("receiverId", receiverId);
        detail.put("channel", canonicalChannel);
        detail.put("count", updated);
        detail.put("result", "RESEND_QUEUED");
        auditService.record("MSG_RESEND", "/message/manage/resend", detail);
        return updated;
    }

    public void revoke(String messageId) {
        MessageInfo message = requireAccessibleMessage(messageId);
        String status = message.getStatus();
        if (!MessageStatus.SENT.code().equals(status) && !MessageStatus.PARTIAL_FAILED.code().equals(status)) {
            throw new NwaySystemException("仅已发送或部分失败的消息可撤回（当前状态：" + status + "）");
        }
        LocalDateTime now = LocalDateTime.now(messageClock);
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        Integer updated = template.execute(statusResult -> {
            int rows = messageInfoDao.revoke(messageId, now);
            if (rows > 0) {
                messageReceiverDao.clearNewByMessageId(messageId, now);
            }
            return rows;
        });
        if (updated == null || updated == 0) {
            throw new NwaySystemException("当前状态不可撤回");
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("messageId", messageId);
        detail.put("tenantCode", message.getTenantCode());
        detail.put("result", "REVOKED");
        detail.put("notice", "仅撤回站内展示，已发出的短信/邮件/企微不可召回");
        auditService.record("MSG_REVOKE", "/message/manage/revoke", detail);
    }

    // ==================== 内部辅助 ====================

    private DraftFields validateDraft(SendMessageDto request, String tenant) {
        if (request == null) {
            throw new NwaySystemException("请求不能为空");
        }
        ChannelNormalizer.NormalizedChannels normalized =
                ChannelNormalizer.normalize(request.getChannels(), request.getPopup());
        List<MessageChannel> channels = new ArrayList<>(normalized.channels());
        for (MessageChannel channel : channels) {
            configService.assertChannelEnabled(channel);
        }
        String title = StringUtils.defaultString(request.getTitle());
        if (title.length() > configService.maxTitleLength()) {
            throw new NwaySystemException(String.format(MessageErrorCodes.TITLE_TOO_LONG, configService.maxTitleLength()));
        }
        if (title.indexOf('\r') >= 0 || title.indexOf('\n') >= 0) {
            throw new NwaySystemException(MessageErrorCodes.TITLE_HEADER_INJECTION);
        }
        String contentType = StringUtils.defaultIfBlank(request.getContentType(), "TEXT").trim().toUpperCase();
        if (!"TEXT".equals(contentType) && !"HTML".equals(contentType)) {
            throw new NwaySystemException("正文格式仅支持 TEXT/HTML");
        }
        if ("HTML".equals(contentType) && !(channels.size() == 1 && channels.get(0) == MessageChannel.EMAIL)) {
            throw new NwaySystemException(MessageErrorCodes.HTML_ONLY_EMAIL);
        }
        String templateCode = StringUtils.trimToNull(request.getTemplateCode());
        String content = StringUtils.defaultString(request.getContent());
        String templateParamsJson = null;
        if (templateCode != null) {
            Map<String, String> params = request.resolvedTemplateParams();
            templateParamsJson = params.isEmpty() ? null : JSON.toJSONString(params);
        } else if (StringUtils.isBlank(content)) {
            throw new NwaySystemException("消息内容不能为空");
        }
        if (content.length() > configService.maxContentLength()) {
            throw new NwaySystemException(String.format(MessageErrorCodes.CONTENT_TOO_LONG, configService.maxContentLength()));
        }
        LocalDateTime expireTime = parseExpireTime(request.getExpireTime());
        if (expireTime != null && !expireTime.isAfter(LocalDateTime.now(messageClock))) {
            throw new NwaySystemException(MessageErrorCodes.EXPIRE_TIME_INVALID);
        }
        if (StringUtils.isNotBlank(tenant)) {
            // 目标在保存时做结构校验（至少一个目标）
            if (request.getTargets() == null || request.getTargets().isEmpty()) {
                throw new NwaySystemException(MessageErrorCodes.TARGET_EMPTY);
            }
        }
        return new DraftFields(title, content, contentType, channels, normalized.popup(),
                templateCode, templateParamsJson, expireTime);
    }

    private MessageInfo requireAccessibleMessage(String messageId) {
        if (StringUtils.isBlank(messageId)) {
            throw new NwaySystemException("消息ID不能为空");
        }
        MessageInfo message = TenantUtil.callAsSystem(() -> messageInfoDao.selectById(messageId));
        if (message == null) {
            throw new NwaySystemException("消息不存在");
        }
        tenantSupport.assertCanAccessTenant(message.getTenantCode());
        return message;
    }

    private Map<String, Object> draftAuditDetail(String messageId, String tenant, DraftFields fields, int targetCount) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("messageId", messageId);
        detail.put("tenantCode", tenant);
        detail.put("channels", fields.channels().stream().map(MessageChannel::getCode).toList());
        detail.put("popup", fields.popup());
        detail.put("templateCode", fields.templateCode());
        detail.put("targetCount", targetCount);
        detail.put("result", "SAVED");
        return detail;
    }

    private List<String> parseChannels(String channelsJson) {
        if (StringUtils.isBlank(channelsJson)) {
            return List.of();
        }
        try {
            List<String> list = JSON.parseArray(channelsJson, String.class);
            return list == null ? List.of() : list;
        } catch (RuntimeException e) {
            return List.of();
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

    private List<ChannelStatVO> buildChannelStats(List<MessageSendLog> logs) {
        Map<String, ChannelStatVO> grouped = new LinkedHashMap<>();
        for (MessageSendLog logEntry : logs) {
            ChannelStatVO stat = grouped.computeIfAbsent(logEntry.getChannel(),
                    channel -> new ChannelStatVO(channel, 0, 0, 0, 0, 0));
            stat.setTotal(stat.getTotal() + 1);
            String status = logEntry.getStatus();
            if (DeliveryStatus.PENDING.code().equals(status)) {
                stat.setPending(stat.getPending() + 1);
            } else if (DeliveryStatus.SENDING.code().equals(status)) {
                stat.setSending(stat.getSending() + 1);
            } else if (DeliveryStatus.SUCCESS.code().equals(status)) {
                stat.setSuccess(stat.getSuccess() + 1);
            } else if (DeliveryStatus.FAILED.code().equals(status)) {
                stat.setFailed(stat.getFailed() + 1);
            }
        }
        return new ArrayList<>(grouped.values());
    }

    private void fillTenantNames(List<MessageManageVO> list) {
        if (list == null || list.isEmpty()) {
            return;
        }
        Set<String> tenantCodes = list.stream().map(MessageManageVO::getTenantCode)
                .filter(StringUtils::isNotBlank).collect(Collectors.toSet());
        if (tenantCodes.isEmpty()) {
            return;
        }
        Map<String, String> nameMap = resolveTenantNames(tenantCodes);
        for (MessageManageVO vo : list) {
            if (StringUtils.isNotBlank(vo.getTenantCode())) {
                vo.setTenantName(nameMap.get(vo.getTenantCode()));
            }
        }
    }

    private Map<String, String> resolveTenantNames(Collection<String> tenantCodes) {
        if (CollectionUtils.isEmpty(tenantCodes)) {
            return Map.of();
        }
        try {
            Map<String, String> names = tenantNameResolver.resolveNames(tenantCodes);
            return names == null ? Map.of() : names;
        } catch (Exception e) {
            log.warn("解析租户名称失败（已忽略）：{}", e.getMessage());
            return Map.of();
        }
    }
}
