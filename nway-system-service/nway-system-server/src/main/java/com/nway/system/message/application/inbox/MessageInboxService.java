package com.nway.system.message.application.inbox;

import com.alibaba.fastjson2.JSON;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.common.web.PageVo;
import com.nway.system.message.application.MessageAuditService;
import com.nway.system.message.application.MessageTenantSupport;
import com.nway.system.message.application.dispatch.DeliveryDispatcher;
import com.nway.system.message.application.dispatch.MessageStatusRecomputer;
import com.nway.system.message.dao.DeliveryClaimRepository;
import com.nway.system.message.dao.InboxMessageRow;
import com.nway.system.message.dao.MessageInboxDao;
import com.nway.system.message.dao.MessageInfoDao;
import com.nway.system.message.dao.MessageReceiverDao;
import com.nway.system.message.dao.MessageSendLogDao;
import com.nway.system.message.domain.ChannelNormalizer;
import com.nway.system.message.domain.DeliveryStatus;
import com.nway.system.message.entity.MessageInfo;
import com.nway.system.message.entity.MessageReceiver;
import com.nway.system.message.entity.MessageSendLog;
import com.nway.system.message.web.model.MessagePollingResultVO;
import com.nway.system.message.web.model.MessagePollingVO;
import com.nway.system.message.web.model.MessageQuery;
import com.nway.system.message.web.model.MessageVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 个人收件箱与提醒：所有接口只从登录上下文取当前工号，不接受客户端传入 userId。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageInboxService {

    private static final int POPUP_LIMIT = 5;

    private final MessageInboxDao inboxDao;
    private final MessageReceiverDao receiverDao;
    private final MessageSendLogDao sendLogDao;
    private final MessageInfoDao messageInfoDao;
    private final DeliveryClaimRepository claimRepository;
    private final DeliveryDispatcher deliveryDispatcher;
    private final MessageStatusRecomputer statusRecomputer;
    private final MessageTenantSupport tenantSupport;
    private final MessageAuditService auditService;
    private final PlatformTransactionManager transactionManager;
    private final Clock messageClock;

    /**
     * 我的消息列表：时间/已读/标题/内容/渠道筛选与分页下推 SQL，过滤过期与已撤回。
     */
    public PageVo<MessageVO> getPersonalMessages(MessageQuery query) {
        String userId = tenantSupport.currentEmployeeId();
        MessageQuery safeQuery = query == null ? new MessageQuery() : query;
        LocalDateTime now = LocalDateTime.now(messageClock);
        com.nway.spring.jdbc.pagination.Page<InboxMessageRow> page = TenantUtil.callAsSystem(
                () -> inboxDao.queryInboxPage(userId, safeQuery, now));
        if (page == null || page.getPageData() == null || page.getPageData().isEmpty()) {
            return new PageVo<>(List.of(), 0L);
        }
        List<InboxMessageRow> rows = page.getPageData();
        List<String> receiverIds = rows.stream().map(InboxMessageRow::getReceiverId).toList();
        List<MessageSendLog> logs = TenantUtil.callAsSystem(() -> sendLogDao.queryByReceiverIds(receiverIds));
        Map<String, Map<String, String>> statusByReceiver = new HashMap<>();
        for (MessageSendLog logEntry : logs) {
            statusByReceiver.computeIfAbsent(logEntry.getReceiverId(), k -> new HashMap<>())
                    .put(logEntry.getChannel(), StringUtils.defaultIfBlank(logEntry.getStatus(), "unknown"));
        }
        List<MessageVO> voList = new ArrayList<>(rows.size());
        for (InboxMessageRow row : rows) {
            voList.add(toMessageVO(row, statusByReceiver.getOrDefault(row.getReceiverId(), Map.of())));
        }
        return new PageVo<>(voList, page.getTotal());
    }

    /**
     * 轮询：只读，返回待弹窗列表与未读数（不消费 is_new）。
     */
    public MessagePollingResultVO getPolling() {
        String userId = tenantSupport.currentEmployeeId();
        LocalDateTime now = LocalDateTime.now(messageClock);
        List<InboxMessageRow> rows = TenantUtil.callAsSystem(
                () -> inboxDao.queryPopupCandidates(userId, now, POPUP_LIMIT));
        long unreadCount = TenantUtil.callAsSystem(() -> inboxDao.countUnread(userId, now));
        List<MessagePollingVO> data = new ArrayList<>();
        for (InboxMessageRow row : rows) {
            MessagePollingVO vo = new MessagePollingVO();
            vo.setId(row.getReceiverId());
            vo.setReceiverId(row.getReceiverId());
            vo.setMessageId(row.getMessageId());
            vo.setTitle(row.getTitle());
            vo.setSender(row.getSenderName());
            vo.setContent(row.getContent());
            vo.setIsNew(Boolean.TRUE);
            vo.setReceiveTime(row.getReceiveTime());
            data.add(vo);
        }
        return new MessagePollingResultVO(data, unreadCount);
    }

    /**
     * 弹窗展示确认：清除 is_new，校验接收记录归属当前用户。
     */
    public int ack(String receiverId, List<String> receiverIds) {
        String userId = tenantSupport.currentEmployeeId();
        List<String> ids = new ArrayList<>();
        if (StringUtils.isNotBlank(receiverId)) {
            ids.add(receiverId.trim());
        }
        if (receiverIds != null) {
            for (String id : receiverIds) {
                if (StringUtils.isNotBlank(id) && !ids.contains(id.trim())) {
                    ids.add(id.trim());
                }
            }
        }
        if (ids.isEmpty()) {
            throw new NwaySystemException("缺少接收记录ID");
        }
        for (String id : ids) {
            MessageReceiver receiver = TenantUtil.callAsSystem(() -> receiverDao.selectById(id));
            if (receiver == null || !userId.equals(receiver.getUserId())) {
                throw new NwaySystemException("消息不存在或无权操作");
            }
        }
        LocalDateTime now = LocalDateTime.now(messageClock);
        return TenantUtil.callAsSystem(() -> receiverDao.ack(ids, userId, now));
    }

    /**
     * 标记已读：写 is_read=1、is_new=0、read_time。
     */
    public void markAsRead(String receiveId) {
        if (StringUtils.isBlank(receiveId)) {
            throw new NwaySystemException("接收记录ID不能为空");
        }
        String userId = tenantSupport.currentEmployeeId();
        MessageReceiver receiver = TenantUtil.callAsSystem(() -> receiverDao.selectById(receiveId));
        if (receiver == null) {
            throw new NwaySystemException("消息不存在");
        }
        if (!userId.equals(receiver.getUserId())) {
            throw new NwaySystemException("无权操作他人消息");
        }
        LocalDateTime now = LocalDateTime.now(messageClock);
        TenantUtil.callAsSystem(() -> receiverDao.markAsRead(receiveId, userId, now));
    }

    /**
     * 全部已读：当前用户全部未读记录。
     */
    public int markAllRead() {
        String userId = tenantSupport.currentEmployeeId();
        LocalDateTime now = LocalDateTime.now(messageClock);
        return TenantUtil.callAsSystem(() -> receiverDao.markAllRead(userId, now));
    }

    /**
     * 个人重发本人失败渠道：重置投递任务为 pending 并在事务提交后派发。
     */
    public void resend(String messageId, String receiverId, String channel) {
        if (StringUtils.isAnyBlank(messageId, receiverId, channel)) {
            throw new NwaySystemException("参数不完整");
        }
        String userId = tenantSupport.currentEmployeeId();
        MessageReceiver receiver = TenantUtil.callAsSystem(() -> receiverDao.selectById(receiverId));
        if (receiver == null || !userId.equals(receiver.getUserId())
                || !messageId.equals(receiver.getMessageId())) {
            throw new NwaySystemException("无权重发该消息");
        }
        MessageInfo message = TenantUtil.callAsSystem(() -> messageInfoDao.selectById(messageId));
        if (message == null) {
            throw new NwaySystemException("消息不存在，无法重发");
        }
        String canonicalChannel = ChannelNormalizer.normalizeSingle(channel).getCode();
        MessageSendLog logEntry = TenantUtil.callAsSystem(
                () -> sendLogDao.queryByReceiverChannel(messageId, receiverId, canonicalChannel));
        if (logEntry == null) {
            throw new NwaySystemException("发送记录不存在");
        }
        if (!DeliveryStatus.FAILED.code().equals(logEntry.getStatus())) {
            throw new NwaySystemException("该渠道当前非失败状态，无需重发");
        }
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
            throw new NwaySystemException("该渠道当前非失败状态，无需重发");
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("messageId", messageId);
        detail.put("receiverId", receiverId);
        detail.put("tenantCode", message.getTenantCode());
        detail.put("channel", canonicalChannel);
        detail.put("scope", "personal");
        detail.put("result", "RESEND_QUEUED");
        auditService.record("MSG_RESEND", "/message/resend", detail);
    }

    // ==================== Private ====================

    private MessageVO toMessageVO(InboxMessageRow row, Map<String, String> logStatus) {
        MessageVO vo = new MessageVO();
        vo.setId(row.getMessageId());
        vo.setReceiverId(row.getReceiverId());
        vo.setTitle(row.getTitle());
        vo.setContent(row.getContent());
        vo.setContentType(StringUtils.defaultIfBlank(row.getContentType(), "TEXT"));
        vo.setSenderId(row.getSenderId());
        vo.setSenderName(row.getSenderName());
        vo.setCreateTime(row.getMessageCreateTime());
        vo.setReceiveTime(row.getReceiveTime());
        vo.setIsRead(row.getIsRead());
        vo.setReadTime(row.getReadTime());
        vo.setPopup(row.getPopup());
        vo.setTemplateCode(row.getTemplateCode());
        List<String> channels = parseChannels(row.getChannels());
        vo.setChannels(channels);
        Map<String, String> channelStatus = new LinkedHashMap<>();
        for (String channel : channels) {
            channelStatus.put(channel, logStatus.getOrDefault(channel, "unknown"));
        }
        vo.setChannelStatus(channelStatus);
        return vo;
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
}
