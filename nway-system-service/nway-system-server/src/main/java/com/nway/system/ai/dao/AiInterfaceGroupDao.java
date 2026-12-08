package com.nway.system.ai.dao;

import com.nway.spring.jdbc.SqlExecutor;
import com.nway.spring.jdbc.sql.SQL;
import com.nway.spring.jdbc.sql.builder.QueryBuilder;
import com.nway.system.ai.entity.AiInterfaceGroup;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

/**
 * AI 接口组 DAO。
 *
 * @author nway
 */
@Repository
public class AiInterfaceGroupDao {

    @Autowired
    private SqlExecutor sqlExecutor;

    public void insert(AiInterfaceGroup entity) {
        sqlExecutor.insert(entity);
    }

    public void updateById(AiInterfaceGroup entity) {
        sqlExecutor.updateById(entity);
    }

    public void deleteById(String id) {
        sqlExecutor.deleteById(id, AiInterfaceGroup.class);
    }

    public AiInterfaceGroup queryById(String id) {
        return sqlExecutor.queryById(id, AiInterfaceGroup.class);
    }

    public AiInterfaceGroup queryByCode(String groupCode) {
        QueryBuilder qb = SQL.query(AiInterfaceGroup.class).eq(AiInterfaceGroup::getGroupCode, groupCode);
        return sqlExecutor.queryFirst(qb);
    }

    public List<AiInterfaceGroup> queryAll() {
        QueryBuilder qb = SQL.query(AiInterfaceGroup.class).orderByDesc(AiInterfaceGroup::getModifiedTime);
        return sqlExecutor.queryList(qb);
    }

    public List<AiInterfaceGroup> queryByStatus(String status) {
        QueryBuilder qb = SQL.query(AiInterfaceGroup.class)
                .eq(AiInterfaceGroup::getStatus, status)
                .orderByDesc(AiInterfaceGroup::getModifiedTime);
        return sqlExecutor.queryList(qb);
    }

    /**
     * 按租户集合查询已发布组（系统上下文调用，租户条件显式给出）。
     */
    public List<AiInterfaceGroup> queryPublishedInTenants(Collection<String> tenantCodes) {
        QueryBuilder qb = SQL.query(AiInterfaceGroup.class)
                .eq(AiInterfaceGroup::getStatus, "PUBLISHED")
                .in(AiInterfaceGroup::getTenantCode, tenantCodes)
                .orderByDesc(AiInterfaceGroup::getModifiedTime);
        return sqlExecutor.queryList(qb);
    }
}
