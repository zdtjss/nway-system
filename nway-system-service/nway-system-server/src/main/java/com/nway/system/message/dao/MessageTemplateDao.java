package com.nway.system.message.dao;

import com.nway.spring.jdbc.SqlExecutor;
import com.nway.spring.jdbc.pagination.Page;
import com.nway.spring.jdbc.sql.SQL;
import com.nway.spring.jdbc.sql.builder.QueryBuilder;
import com.nway.spring.jdbc.sql.builder.UpdateBuilder;
import com.nway.system.message.entity.MessageTemplate;
import com.nway.system.message.web.model.MessageTemplateQuery;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class MessageTemplateDao {

    @Autowired
    private SqlExecutor sqlExecutor;

    public void insert(MessageTemplate template) {
        sqlExecutor.insert(template);
    }

    public MessageTemplate selectById(String id) {
        return sqlExecutor.queryById(id, MessageTemplate.class);
    }

    public void update(MessageTemplate template) {
        UpdateBuilder ub = SQL.update(MessageTemplate.class)
                .set(MessageTemplate::getCode, template.getCode())
                .set(MessageTemplate::getChannel, template.getChannel())
                .set(MessageTemplate::getName, template.getName())
                .set(MessageTemplate::getTitleTemplate, template.getTitleTemplate())
                .set(MessageTemplate::getContentTemplate, template.getContentTemplate())
                .set(MessageTemplate::getContentType, template.getContentType())
                .set(MessageTemplate::getProviderTemplateId, template.getProviderTemplateId())
                .set(MessageTemplate::getSignName, template.getSignName())
                .set(MessageTemplate::getVariableSchema, template.getVariableSchema())
                .set(MessageTemplate::getStatus, template.getStatus())
                .eq(MessageTemplate::getId, template.getId());
        sqlExecutor.update(ub);
    }

    public void updateStatus(String id, String status) {
        sqlExecutor.update(SQL.update(MessageTemplate.class)
                .set(MessageTemplate::getStatus, status)
                .eq(MessageTemplate::getId, id));
    }

    /**
     * 查询同租户下指定 (code, channel) 的模板（调用方需处于系统上下文或目标租户上下文）。
     */
    public MessageTemplate queryByCode(String tenantCode, String code, String channel) {
        return sqlExecutor.queryFirst(SQL.query(MessageTemplate.class)
                .eq(MessageTemplate::getTenantCode, tenantCode)
                .eq(MessageTemplate::getCode, code)
                .eq(MessageTemplate::getChannel, channel));
    }

    public Page<MessageTemplate> queryPage(MessageTemplateQuery query, String tenantCode) {
        QueryBuilder qb = buildQuery(query, tenantCode)
                .orderByDesc(MessageTemplate::getCreateTime);
        return sqlExecutor.queryPage(qb, query.getCurrent(), query.getSize());
    }

    private QueryBuilder buildQuery(MessageTemplateQuery query, String tenantCode) {
        return SQL.query(MessageTemplate.class).ignoreInvalidDeep(true)
                .eq(MessageTemplate::getTenantCode, tenantCode)
                .eq(MessageTemplate::getCode, query.getCode())
                .like(MessageTemplate::getName, query.getName())
                .eq(MessageTemplate::getChannel, query.getChannel())
                .eq(MessageTemplate::getStatus, query.getStatus());
    }

    public void deleteById(String id) {
        sqlExecutor.deleteById(id, MessageTemplate.class);
    }
}
