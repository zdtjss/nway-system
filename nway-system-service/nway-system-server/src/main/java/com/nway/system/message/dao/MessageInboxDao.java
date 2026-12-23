package com.nway.system.message.dao;

import com.nway.spring.jdbc.SqlExecutor;
import com.nway.spring.jdbc.pagination.Page;
import com.nway.system.message.web.model.MessageQuery;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;
import org.springframework.util.CollectionUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 个人收件箱查询：筛选与分页全部下推 SQL（显式系统上下文执行，兼容历史跨租户数据）。
 */
@Repository
public class MessageInboxDao {

    private static final String BASE_SELECT = "SELECT r.id AS receiver_id, r.message_id AS message_id, "
            + "r.is_read AS is_read, r.read_time AS read_time, r.create_time AS receive_time, "
            + "m.title AS title, m.content AS content, m.sender_id AS sender_id, m.sender_name AS sender_name, "
            + "m.content_type AS content_type, m.channels AS channels, m.popup AS popup, "
            + "m.template_code AS template_code, m.create_time AS message_create_time, "
            + "m.send_time AS send_time, m.status AS status "
            + "FROM message_receiver r INNER JOIN message_info m ON r.message_id = m.id ";

    private static final String INBOX_CONDITION = "r.is_deleted = 0 AND m.is_deleted = 0 "
            + "AND m.status NOT IN ('DRAFT', 'REVOKED') "
            + "AND JSON_CONTAINS(m.channels, JSON_QUOTE('inbox')) "
            + "AND (m.expire_time IS NULL OR m.expire_time > ?) ";

    @Autowired
    private SqlExecutor sqlExecutor;

    public Page<InboxMessageRow> queryInboxPage(String userId, MessageQuery query, LocalDateTime now) {
        StringBuilder sql = new StringBuilder(BASE_SELECT);
        List<Object> params = new ArrayList<>();
        sql.append("WHERE ").append(INBOX_CONDITION);
        params.add(now);
        sql.append("AND r.user_id = ? ");
        params.add(userId);
        if (query.getIsRead() != null) {
            sql.append("AND r.is_read = ? ");
            params.add(query.getIsRead() ? 1 : 0);
        }
        if (query.getCreateTimeBegin() != null) {
            sql.append("AND r.create_time >= ? ");
            params.add(query.getCreateTimeBegin());
        }
        if (query.getCreateTimeEnd() != null) {
            sql.append("AND r.create_time <= ? ");
            params.add(query.getCreateTimeEnd());
        }
        if (StringUtils.isNotBlank(query.getTitle())) {
            sql.append("AND m.title LIKE ? ");
            params.add("%" + query.getTitle().trim() + "%");
        }
        if (StringUtils.isNotBlank(query.getContent())) {
            sql.append("AND m.content LIKE ? ");
            params.add("%" + query.getContent().trim() + "%");
        }
        if (StringUtils.isNotBlank(query.getSenderName())) {
            sql.append("AND m.sender_name LIKE ? ");
            params.add("%" + query.getSenderName().trim() + "%");
        }
        if (!CollectionUtils.isEmpty(query.getChannels())) {
            sql.append("AND (");
            for (int i = 0; i < query.getChannels().size(); i++) {
                if (i > 0) {
                    sql.append(" OR ");
                }
                sql.append("JSON_CONTAINS(m.channels, JSON_QUOTE(?))");
                params.add(query.getChannels().get(i));
            }
            sql.append(") ");
        }
        sql.append("ORDER BY r.create_time DESC, r.id DESC");
        return sqlExecutor.queryPage(sql.toString(), params.toArray(),
                query.getCurrent(), query.getSize(), InboxMessageRow.class);
    }

    /**
     * 待弹窗提醒：popup=1、含 inbox、未读、未 ack、未过期、未撤回；只读。
     */
    public List<InboxMessageRow> queryPopupCandidates(String userId, LocalDateTime now, int limit) {
        String sql = BASE_SELECT + "WHERE " + INBOX_CONDITION
                + "AND r.user_id = ? AND r.is_read = 0 AND r.is_new = 1 AND m.popup = 1 "
                + "ORDER BY r.create_time DESC, r.id DESC LIMIT ?";
        return sqlExecutor.queryList(sql, InboxMessageRow.class, now, userId, limit);
    }

    /**
     * 未读数：is_read=0 且未过期、未撤回、含 inbox 的站内消息。
     */
    public long countUnread(String userId, LocalDateTime now) {
        String sql = "SELECT COUNT(*) FROM message_receiver r INNER JOIN message_info m ON r.message_id = m.id "
                + "WHERE " + INBOX_CONDITION + "AND r.user_id = ? AND r.is_read = 0";
        Long count = sqlExecutor.getJdbcTemplate().queryForObject(sql, Long.class, now, userId);
        return count == null ? 0L : count;
    }
}
