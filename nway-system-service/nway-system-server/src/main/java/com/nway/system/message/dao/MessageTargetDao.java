package com.nway.system.message.dao;

import com.nway.spring.jdbc.SqlExecutor;
import com.nway.spring.jdbc.sql.SQL;
import com.nway.system.message.entity.MessageTarget;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class MessageTargetDao {

    @Autowired
    private SqlExecutor sqlExecutor;

    public void insertBatch(List<MessageTarget> targetList) {
        if (targetList == null || targetList.isEmpty()) {
            return;
        }
        sqlExecutor.batchInsert(targetList);
    }

    public List<MessageTarget> queryByMessageId(String messageId) {
        return sqlExecutor.queryList(SQL.query(MessageTarget.class).eq(MessageTarget::getMessageId, messageId));
    }

    public void deleteByMessageId(String messageId) {
        sqlExecutor.delete(SQL.delete(MessageTarget.class).eq(MessageTarget::getMessageId, messageId));
    }
}
