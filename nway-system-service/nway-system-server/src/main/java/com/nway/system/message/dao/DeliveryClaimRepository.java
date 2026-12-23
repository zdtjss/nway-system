package com.nway.system.message.dao;

import com.nway.spring.jdbc.SqlExecutor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 投递任务抢占与回写（多实例安全）：通过条件 UPDATE 抢占 + 租约（lock_owner / locked_until）回收。
 */
@Repository
public class DeliveryClaimRepository {

    @Autowired
    private SqlExecutor sqlExecutor;

    /**
     * 抢占单条投递任务：pending、到期的 failed、或租约过期的 sending。
     *
     * @return 1 表示抢占成功
     */
    public int claim(String deliveryId, String lockOwner, LocalDateTime now, LocalDateTime lockedUntil) {
        String sql = "UPDATE message_send_log SET status = 'sending', lock_owner = ?, locked_until = ?, "
                + "last_attempt_time = ?, modified_time = ? "
                + "WHERE id = ? AND is_deleted = 0 AND ("
                + "status = 'pending' "
                + "OR (status = 'failed' AND retry_count < max_retry "
                + "    AND (next_retry_time IS NULL OR next_retry_time <= ?)) "
                + "OR (status = 'sending' AND locked_until IS NOT NULL AND locked_until < ?)"
                + ")";
        return sqlExecutor.getJdbcTemplate().update(sql, lockOwner, lockedUntil, now, now,
                deliveryId, now, now);
    }

    /**
     * 抢占成功并回写成功结果（按 id + lock_owner 保护，防止租约丢失后重复回写）。
     */
    public int completeSuccess(String deliveryId, String lockOwner, String provider,
                               String providerMessageId, LocalDateTime now) {
        String sql = "UPDATE message_send_log SET status = 'success', provider = ?, provider_message_id = ?, "
                + "error_msg = NULL, next_retry_time = NULL, send_time = ?, last_attempt_time = ?, "
                + "lock_owner = NULL, locked_until = NULL, modified_time = ? "
                + "WHERE id = ? AND lock_owner = ? AND status = 'sending' AND is_deleted = 0";
        return sqlExecutor.getJdbcTemplate().update(sql, provider, providerMessageId, now, now, now,
                deliveryId, lockOwner);
    }

    /**
     * 抢占成功并回写失败结果（失败次数、下次重试时间、错误原因）。
     */
    public int completeFailure(String deliveryId, String lockOwner, String provider, String providerMessageId,
                               String errorMsg, int retryCount, LocalDateTime nextRetryTime, LocalDateTime now) {
        String sql = "UPDATE message_send_log SET status = 'failed', provider = ?, provider_message_id = ?, "
                + "error_msg = ?, retry_count = ?, next_retry_time = ?, send_time = ?, last_attempt_time = ?, "
                + "lock_owner = NULL, locked_until = NULL, modified_time = ? "
                + "WHERE id = ? AND lock_owner = ? AND status = 'sending' AND is_deleted = 0";
        return sqlExecutor.getJdbcTemplate().update(sql, provider, providerMessageId, errorMsg, retryCount,
                nextRetryTime, now, now, now, deliveryId, lockOwner);
    }

    /**
     * 查询待派发任务：pending、到期可重试的 failed、租约过期的 sending。
     */
    public List<String> queryDueDeliveryIds(LocalDateTime now, int limit) {
        String sql = "SELECT id FROM message_send_log WHERE is_deleted = 0 AND ("
                + "status = 'pending' "
                + "OR (status = 'failed' AND retry_count < max_retry "
                + "    AND (next_retry_time IS NULL OR next_retry_time <= ?)) "
                + "OR (status = 'sending' AND locked_until IS NOT NULL AND locked_until < ?)"
                + ") ORDER BY create_time ASC LIMIT ?";
        return sqlExecutor.getJdbcTemplate().queryForList(sql, String.class, now, now, limit);
    }

    /**
     * 查询某消息待派发的任务（初始提交后立即派发）。
     */
    public List<String> queryPendingDeliveryIds(String messageId) {
        String sql = "SELECT id FROM message_send_log WHERE message_id = ? AND status = 'pending' "
                + "AND is_deleted = 0 ORDER BY create_time ASC";
        return sqlExecutor.getJdbcTemplate().queryForList(sql, String.class, messageId);
    }

    /**
     * 重置失败任务为 pending（个人/管理端重发）。
     *
     * @param messageId  必填
     * @param receiverId 可选
     * @param channel    可选
     * @return 受影响行数
     */
    public int resetFailedToPending(String messageId, String receiverId, String channel, LocalDateTime now) {
        StringBuilder sql = new StringBuilder("UPDATE message_send_log SET status = 'pending', retry_count = 0, "
                + "next_retry_time = NULL, error_msg = NULL, lock_owner = NULL, locked_until = NULL, "
                + "modified_time = ? WHERE message_id = ? AND status = 'failed' AND is_deleted = 0");
        List<Object> params = new java.util.ArrayList<>();
        params.add(now);
        params.add(messageId);
        if (receiverId != null && !receiverId.isBlank()) {
            sql.append(" AND receiver_id = ?");
            params.add(receiverId);
        }
        if (channel != null && !channel.isBlank()) {
            sql.append(" AND channel = ?");
            params.add(channel);
        }
        return sqlExecutor.getJdbcTemplate().update(sql.toString(), params.toArray());
    }

    /**
     * 统计指定消息的接收人记录数（返回整个消息接收人快照数量用于受理摘要）。
     */
    public long countReceivers(String messageId) {
        String sql = "SELECT COUNT(*) FROM message_receiver WHERE message_id = ? AND is_deleted = 0";
        Long count = sqlExecutor.getJdbcTemplate().queryForObject(sql, Long.class, messageId);
        return count == null ? 0L : count;
    }
}
