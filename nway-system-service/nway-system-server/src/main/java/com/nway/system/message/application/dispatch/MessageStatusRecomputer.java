package com.nway.system.message.application.dispatch;

import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.message.dao.MessageInfoDao;
import com.nway.system.message.dao.MessageSendLogDao;
import com.nway.system.message.domain.DeliveryStatus;
import com.nway.system.message.domain.MessageStatus;
import com.nway.system.message.entity.MessageSendLog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 根据投递任务聚合回写消息状态（单一事实源：message_send_log）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MessageStatusRecomputer {

    private final MessageSendLogDao messageSendLogDao;
    private final MessageInfoDao messageInfoDao;
    private final Clock messageClock;

    public void recompute(String messageId) {
        TenantUtil.callAsSystem(() -> {
            List<MessageSendLog> logs = messageSendLogDao.queryByMessage(messageId);
            if (logs == null || logs.isEmpty()) {
                return null;
            }
            long pending = 0;
            long sending = 0;
            long success = 0;
            long failed = 0;
            for (MessageSendLog logEntry : logs) {
                String status = logEntry.getStatus();
                if (DeliveryStatus.PENDING.code().equals(status)) {
                    pending++;
                } else if (DeliveryStatus.SENDING.code().equals(status)) {
                    sending++;
                } else if (DeliveryStatus.SUCCESS.code().equals(status)) {
                    success++;
                } else if (DeliveryStatus.FAILED.code().equals(status)) {
                    failed++;
                }
            }
            MessageStatus status;
            if (pending > 0 || sending > 0) {
                status = MessageStatus.QUEUED;
            } else if (failed == 0 && success > 0) {
                status = MessageStatus.SENT;
            } else if (success == 0 && failed > 0) {
                status = MessageStatus.FAILED;
            } else if (success > 0) {
                status = MessageStatus.PARTIAL_FAILED;
            } else {
                return null;
            }
            messageInfoDao.updateStatusForDispatch(messageId, status.code(), LocalDateTime.now(messageClock));
            return null;
        });
    }
}
