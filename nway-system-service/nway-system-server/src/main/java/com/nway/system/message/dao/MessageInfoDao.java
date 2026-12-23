package com.nway.system.message.dao;

import com.nway.spring.jdbc.SqlExecutor;
import com.nway.spring.jdbc.pagination.Page;
import com.nway.spring.jdbc.sql.SQL;
import com.nway.spring.jdbc.sql.builder.QueryBuilder;
import com.nway.spring.jdbc.sql.builder.UpdateBuilder;
import com.nway.system.message.entity.MessageInfo;
import com.nway.system.message.web.model.MessageQuery;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;
import org.springframework.util.CollectionUtils;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;

@Repository
public class MessageInfoDao {

    @Autowired
    private SqlExecutor sqlExecutor;

    public void insert(MessageInfo message) {
        sqlExecutor.insert(message);
    }

    public MessageInfo selectById(String id) {
        return sqlExecutor.queryById(id, MessageInfo.class);
    }

    public Map<String, MessageInfo> queryByIds(Collection<String> ids) {
        if (CollectionUtils.isEmpty(ids)) {
            return Collections.emptyMap();
        }
        return sqlExecutor.queryListMap(SQL.query(MessageInfo.class).in(MessageInfo::getId, ids), MessageInfo::getId);
    }

    public Page<MessageInfo> queryPage(MessageQuery query) {
        QueryBuilder queryBuilder = buildManageQuery(query).orderByDesc(MessageInfo::getCreateTime);
        return sqlExecutor.queryPage(queryBuilder, query.getCurrent(), query.getSize());
    }

    private QueryBuilder buildManageQuery(MessageQuery query) {
        return SQL.query(MessageInfo.class).ignoreInvalidDeep(true)
                .like(MessageInfo::getTitle, query.getTitle())
                .like(MessageInfo::getContent, query.getContent())
                .eq(MessageInfo::getSenderId, query.getSenderId())
                .like(MessageInfo::getSenderName, query.getSenderName())
                .eq(MessageInfo::getStatus, query.getStatus())
                .ge(MessageInfo::getCreateTime, query.getCreateTimeBegin())
                .le(MessageInfo::getCreateTime, query.getCreateTimeEnd());
    }

    /**
     * 幂等查询：同租户 + 幂等键。调用方需在系统上下文或目标租户上下文执行。
     */
    public MessageInfo queryByIdempotent(String tenantCode, String clientRequestId) {
        if (clientRequestId == null || clientRequestId.isBlank()) {
            return null;
        }
        return sqlExecutor.queryFirst(SQL.query(MessageInfo.class)
                .eq(MessageInfo::getTenantCode, tenantCode)
                .eq(MessageInfo::getClientRequestId, clientRequestId));
    }

    /**
     * 更新草稿字段（显式更新以支持置空）。
     */
    public void updateDraft(MessageInfo message) {
        UpdateBuilder ub = SQL.update(MessageInfo.class)
                .set(MessageInfo::getTitle, message.getTitle())
                .set(MessageInfo::getContent, message.getContent())
                .set(MessageInfo::getContentType, message.getContentType())
                .set(MessageInfo::getChannels, message.getChannels())
                .set(MessageInfo::getPopup, message.getPopup())
                .set(MessageInfo::getTemplateCode, message.getTemplateCode())
                .set(MessageInfo::getTemplateParams, message.getTemplateParams())
                .set(MessageInfo::getExpireTime, message.getExpireTime())
                .eq(MessageInfo::getId, message.getId());
        sqlExecutor.update(ub);
    }

    /**
     * 提交发送时更新消息主体（状态与发送时间）。
     */
    public void updateSubmit(MessageInfo message) {
        UpdateBuilder ub = SQL.update(MessageInfo.class)
                .set(MessageInfo::getTitle, message.getTitle())
                .set(MessageInfo::getContent, message.getContent())
                .set(MessageInfo::getContentType, message.getContentType())
                .set(MessageInfo::getChannels, message.getChannels())
                .set(MessageInfo::getPopup, message.getPopup())
                .set(MessageInfo::getTemplateCode, message.getTemplateCode())
                .set(MessageInfo::getTemplateParams, message.getTemplateParams())
                .set(MessageInfo::getStatus, message.getStatus())
                .set(MessageInfo::getClientRequestId, message.getClientRequestId())
                .set(MessageInfo::getSendTime, message.getSendTime())
                .set(MessageInfo::getExpireTime, message.getExpireTime())
                .eq(MessageInfo::getId, message.getId());
        sqlExecutor.update(ub);
    }

    /**
     * 派发/重试后回写消息状态（不覆盖草稿与已撤回状态）。
     */
    public int updateStatusForDispatch(String messageId, String status, LocalDateTime now) {
        String sql = "UPDATE message_info SET status = ?, modified_time = ? "
                + "WHERE id = ? AND is_deleted = 0 AND status NOT IN ('DRAFT', 'REVOKED')";
        return sqlExecutor.getJdbcTemplate().update(sql, status, now, messageId);
    }

    /**
     * 撤回站内展示：SENT / PARTIAL_FAILED -> REVOKED。
     */
    public int revoke(String messageId, LocalDateTime now) {
        String sql = "UPDATE message_info SET status = 'REVOKED', modified_time = ? "
                + "WHERE id = ? AND is_deleted = 0 AND status IN ('SENT', 'PARTIAL_FAILED')";
        return sqlExecutor.getJdbcTemplate().update(sql, now, messageId);
    }

    public void deleteDraft(String messageId) {
        sqlExecutor.deleteById(messageId, MessageInfo.class);
    }
}
