package com.nway.system.configcenter;

import com.nway.spring.jdbc.SqlExecutor;
import com.nway.spring.jdbc.sql.SQL;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

/**
 * 配置中心引导配置 DAO。
 *
 * @author nway
 */
@Repository
public class ConfigBootstrapDao {

    /** 当前配置源 */
    public static final String KEY_ACTIVE_SOURCE = "active.source";

    private final SqlExecutor sqlExecutor;

    public ConfigBootstrapDao(SqlExecutor sqlExecutor) {
        this.sqlExecutor = sqlExecutor;
    }

    public String get(String configKey) {
        SysConfigBootstrap row = sqlExecutor.queryFirst(SQL.query(SysConfigBootstrap.class)
                .eq(SysConfigBootstrap::getConfigKey, configKey));
        return row == null ? null : row.getConfigValue();
    }

    /**
     * 写入或更新引导配置；并发插入冲突时重试一次更新。
     */
    public void save(String configKey, String configValue) {
        LocalDateTime now = LocalDateTime.now();
        if (update(configKey, configValue, now) > 0) {
            return;
        }
        SysConfigBootstrap row = new SysConfigBootstrap();
        row.setConfigKey(configKey);
        row.setConfigValue(configValue);
        row.setUpdatedTime(now);
        try {
            sqlExecutor.insert(row);
        } catch (DataIntegrityViolationException e) {
            // 并发首次写入：另一实例已插入，改为更新
            update(configKey, configValue, now);
        }
    }

    private int update(String configKey, String configValue, LocalDateTime now) {
        return sqlExecutor.update(SQL.update(SysConfigBootstrap.class)
                .set(SysConfigBootstrap::getConfigValue, configValue)
                .set(SysConfigBootstrap::getUpdatedTime, now)
                .eq(SysConfigBootstrap::getConfigKey, configKey));
    }
}
