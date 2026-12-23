package com.nway.system.message.dao;

import com.nway.spring.jdbc.SqlExecutor;
import com.nway.spring.jdbc.sql.SQL;
import com.nway.system.message.entity.MessageSendLog;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;
import org.springframework.util.CollectionUtils;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Repository
public class MessageSendLogDao {

    @Autowired
    private SqlExecutor sqlExecutor;

    public void insertBatch(List<MessageSendLog> logs) {
        if (logs == null || logs.isEmpty()) {
            return;
        }
        sqlExecutor.batchInsert(logs);
    }

    public MessageSendLog selectById(String id) {
        return sqlExecutor.queryById(id, MessageSendLog.class);
    }

    public List<MessageSendLog> queryByMessage(String messageId) {
        return sqlExecutor.queryList(SQL.query(MessageSendLog.class)
                .eq(MessageSendLog::getMessageId, messageId)
                .orderBy(MessageSendLog::getCreateTime));
    }

    /**
     * 查询指定消息、接收人、渠道的发送记录（同一接收人同一渠道仅一条）。
     */
    public MessageSendLog queryByReceiverChannel(String messageId, String receiverId, String channel) {
        return sqlExecutor.queryFirst(SQL.query(MessageSendLog.class)
                .eq(MessageSendLog::getMessageId, messageId)
                .eq(MessageSendLog::getReceiverId, receiverId)
                .eq(MessageSendLog::getChannel, channel));
    }

    /**
     * 批量查询接收人的投递任务，用于收件箱渠道状态聚合。
     */
    public List<MessageSendLog> queryByReceiverIds(Collection<String> receiverIds) {
        if (CollectionUtils.isEmpty(receiverIds)) {
            return List.of();
        }
        return sqlExecutor.queryList(SQL.query(MessageSendLog.class)
                .in(MessageSendLog::getReceiverId, receiverIds));
    }

    public List<MessageSendLog> queryByMessageIds(Collection<String> messageIds) {
        if (CollectionUtils.isEmpty(messageIds)) {
            return List.of();
        }
        return sqlExecutor.queryList(SQL.query(MessageSendLog.class)
                .in(MessageSendLog::getMessageId, messageIds));
    }

    /**
     * 统计租户在指定时间之后的短信投递任务数（配额/频率控制）。
     */
    public long countByTenantChannelSince(String tenantCode, String channel, LocalDateTime since) {
        String sql = "SELECT COUNT(*) FROM message_send_log WHERE is_deleted = 0 AND tenant_code = ? "
                + "AND channel = ? AND create_time >= ?";
        Long count = sqlExecutor.getJdbcTemplate().queryForObject(sql, Long.class,
                tenantCode, channel, since);
        return count == null ? 0L : count;
    }
}
