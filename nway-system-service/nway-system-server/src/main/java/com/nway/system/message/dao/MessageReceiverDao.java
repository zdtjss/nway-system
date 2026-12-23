package com.nway.system.message.dao;

import com.nway.spring.jdbc.SqlExecutor;
import com.nway.spring.jdbc.sql.SQL;
import com.nway.spring.jdbc.sql.builder.QueryBuilder;
import com.nway.system.message.entity.MessageReceiver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;
import org.springframework.util.CollectionUtils;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Repository
public class MessageReceiverDao {

    @Autowired
    private SqlExecutor sqlExecutor;

    public void insertBatch(List<MessageReceiver> receiverList) {
        if (receiverList == null || receiverList.isEmpty()) {
            return;
        }
        sqlExecutor.batchInsert(receiverList);
    }

    public MessageReceiver selectById(String id) {
        return sqlExecutor.queryById(id, MessageReceiver.class);
    }

    public List<MessageReceiver> queryByMessageIds(Collection<String> messageIds) {
        if (CollectionUtils.isEmpty(messageIds)) {
            return List.of();
        }
        QueryBuilder queryBuilder = SQL.query(MessageReceiver.class)
                .in(MessageReceiver::getMessageId, messageIds);
        return sqlExecutor.queryList(queryBuilder);
    }

    public List<MessageReceiver> queryByMessageId(String messageId) {
        return sqlExecutor.queryList(SQL.query(MessageReceiver.class)
                .eq(MessageReceiver::getMessageId, messageId));
    }

    /**
     * 标记已读：写入阅读时间，并清除待弹窗提醒。
     */
    public int markAsRead(String receiverId, String userId, LocalDateTime now) {
        String sql = "UPDATE message_receiver SET is_read = 1, is_new = 0, read_time = ?, modified_time = ? "
                + "WHERE id = ? AND user_id = ? AND is_deleted = 0";
        return sqlExecutor.getJdbcTemplate().update(sql, now, now, receiverId, userId);
    }

    /**
     * 全部已读：当前用户全部未读记录（显式跨租户，兼容历史数据）。
     */
    public int markAllRead(String userId, LocalDateTime now) {
        String sql = "UPDATE message_receiver SET is_read = 1, is_new = 0, read_time = ?, modified_time = ? "
                + "WHERE user_id = ? AND is_read = 0 AND is_deleted = 0";
        return sqlExecutor.getJdbcTemplate().update(sql, now, now, userId);
    }

    /**
     * 弹窗展示确认（ack）：清除待弹窗标记，校验归属当前用户。
     */
    public int ack(List<String> receiverIds, String userId, LocalDateTime now) {
        if (CollectionUtils.isEmpty(receiverIds)) {
            return 0;
        }
        StringBuilder sql = new StringBuilder("UPDATE message_receiver SET is_new = 0, modified_time = ? "
                + "WHERE user_id = ? AND is_deleted = 0 AND id IN (");
        for (int i = 0; i < receiverIds.size(); i++) {
            if (i > 0) {
                sql.append(',');
            }
            sql.append('?');
        }
        sql.append(')');
        Object[] params = new Object[2 + receiverIds.size()];
        params[0] = now;
        params[1] = userId;
        for (int i = 0; i < receiverIds.size(); i++) {
            params[2 + i] = receiverIds.get(i);
        }
        return sqlExecutor.getJdbcTemplate().update(sql.toString(), params);
    }

    /**
     * 清除消息下全部接收人的待弹窗标记（撤回时调用）。
     */
    public int clearNewByMessageId(String messageId, LocalDateTime now) {
        String sql = "UPDATE message_receiver SET is_new = 0, modified_time = ? "
                + "WHERE message_id = ? AND is_new = 1 AND is_deleted = 0";
        return sqlExecutor.getJdbcTemplate().update(sql, now, messageId);
    }
}
