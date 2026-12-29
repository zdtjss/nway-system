package com.nway.system.identity.dao;

import com.nway.spring.jdbc.SqlExecutor;
import com.nway.spring.jdbc.sql.SQL;
import com.nway.spring.jdbc.sql.builder.QueryBuilder;
import com.nway.spring.jdbc.sql.builder.UpdateBuilder;
import com.nway.system.identity.entity.UserBioCredential;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

/**
 * 用户生物识别（WebAuthn）凭证 DAO。
 */
@Repository
public class UserBioCredentialDao {

    @Autowired
    private SqlExecutor sqlExecutor;

    /**
     * 按 credentialId 摘要查询有效凭证。
     * <p>登录为匿名路径，调用方须在系统上下文（TenantUtil.callAsSystem）中执行全局查询。
     */
    public UserBioCredential getByCredentialIdHash(String credentialIdHash) {
        QueryBuilder queryBuilder = SQL.query(UserBioCredential.class)
                .eq(UserBioCredential::getCredentialIdHash, credentialIdHash)
                .eq(UserBioCredential::getIsValid, true);
        return sqlExecutor.queryFirst(queryBuilder);
    }

    /**
     * 按工号 + 终端类型查询凭证（不限定是否有效，用于重新注册时复用同一行）。
     */
    public UserBioCredential getByEmployeeAndClientType(String employeeId, String clientType) {
        QueryBuilder queryBuilder = SQL.query(UserBioCredential.class)
                .eq(UserBioCredential::getEmployeeId, employeeId)
                .eq(UserBioCredential::getClientType, clientType);
        return sqlExecutor.queryFirst(queryBuilder);
    }

    public void insert(UserBioCredential credential) {
        sqlExecutor.insert(credential);
    }

    public int updateCredential(UserBioCredential credential) {
        UpdateBuilder updateBuilder = SQL.update(UserBioCredential.class).ignoreInvalid(true);
        updateBuilder.set(UserBioCredential::getUserHandle, credential.getUserHandle());
        updateBuilder.set(UserBioCredential::getCredentialId, credential.getCredentialId());
        updateBuilder.set(UserBioCredential::getCredentialIdHash, credential.getCredentialIdHash());
        updateBuilder.set(UserBioCredential::getPublicKey, credential.getPublicKey());
        updateBuilder.set(UserBioCredential::getAlgorithm, credential.getAlgorithm());
        updateBuilder.set(UserBioCredential::getSignCount, credential.getSignCount());
        updateBuilder.set(UserBioCredential::getTransports, credential.getTransports());
        updateBuilder.set(UserBioCredential::getIsValid, credential.getIsValid());
        updateBuilder.eq(UserBioCredential::getId, credential.getId());
        return sqlExecutor.update(updateBuilder);
    }

    public int updateSignCount(String id, Long signCount) {
        UpdateBuilder updateBuilder = SQL.update(UserBioCredential.class).ignoreInvalid(true);
        updateBuilder.set(UserBioCredential::getSignCount, signCount);
        updateBuilder.eq(UserBioCredential::getId, id);
        return sqlExecutor.update(updateBuilder);
    }

    public int disableByEmployeeAndClientType(String employeeId, String clientType) {
        UpdateBuilder updateBuilder = SQL.update(UserBioCredential.class).ignoreInvalid(true);
        updateBuilder.set(UserBioCredential::getIsValid, false);
        updateBuilder.eq(UserBioCredential::getEmployeeId, employeeId);
        updateBuilder.eq(UserBioCredential::getClientType, clientType);
        return sqlExecutor.update(updateBuilder);
    }

    /**
     * 按工号更新生物识别凭证的租户编码（用户跨租户迁移专用）。
     */
    public void updateTenantCodeByEmployeeId(String employeeId, String tenantCode) {
        UpdateBuilder updateBuilder = SQL.update(UserBioCredential.class).ignoreInvalid(true);
        updateBuilder.set(UserBioCredential::getTenantCode, tenantCode);
        updateBuilder.eq(UserBioCredential::getEmployeeId, employeeId);
        sqlExecutor.update(updateBuilder);
    }
}
