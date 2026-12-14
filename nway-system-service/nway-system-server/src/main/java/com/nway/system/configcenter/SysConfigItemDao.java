package com.nway.system.configcenter;

import com.nway.spring.jdbc.SqlExecutor;
import com.nway.spring.jdbc.sql.SQL;
import com.nway.spring.jdbc.sql.builder.UpdateBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 运行期配置覆盖项 DAO。
 *
 * @author nway
 */
@Repository
public class SysConfigItemDao {

    @Autowired
    private SqlExecutor sqlExecutor;

    /** 读取全部生效中的覆盖项。 */
    public List<SysConfigItem> listUsing() {
        return sqlExecutor.queryList(SQL.query(SysConfigItem.class)
                .eq(SysConfigItem::getStatus, "using")
                .orderBy(SysConfigItem::getConfigKey));
    }

    /** 按配置分组读取生效中的覆盖项（命中 idx_config_item_group 索引）。 */
    public List<SysConfigItem> listUsingByGroup(String group) {
        return sqlExecutor.queryList(SQL.query(SysConfigItem.class)
                .eq(SysConfigItem::getStatus, "using")
                .eq(SysConfigItem::getConfigGroup, group)
                .orderBy(SysConfigItem::getConfigKey));
    }

    public SysConfigItem getByKey(String configKey) {
        return sqlExecutor.queryFirst(SQL.query(SysConfigItem.class)
                .eq(SysConfigItem::getConfigKey, configKey));
    }

    public void insert(SysConfigItem item) {
        sqlExecutor.insert(item);
    }

    /**
     * 按版本号乐观锁更新覆盖值。
     *
     * @return 影响行数；0 表示版本冲突
     */
    public int updateWithVersion(SysConfigItem item, long expectedVersion) {
        UpdateBuilder builder = SQL.update(SysConfigItem.class)
                .set(SysConfigItem::getConfigValue, item.getConfigValue())
                .set(SysConfigItem::getValueType, item.getValueType())
                .set(SysConfigItem::getConfigGroup, item.getConfigGroup())
                .set(SysConfigItem::getConfigName, item.getConfigName())
                .set(SysConfigItem::getRemark, item.getRemark())
                .set(SysConfigItem::getSensitive, item.getSensitive())
                .set(SysConfigItem::getEditable, item.getEditable())
                .set(SysConfigItem::getStatus, item.getStatus())
                .set(SysConfigItem::getSource, item.getSource())
                .set(SysConfigItem::getVersion, item.getVersion())
                .set(SysConfigItem::getModifierId, item.getModifierId())
                .set(SysConfigItem::getModifierName, item.getModifierName())
                .set(SysConfigItem::getModifiedTime, item.getModifiedTime())
                .eq(SysConfigItem::getId, item.getId())
                .eq(SysConfigItem::getVersion, expectedVersion);
        return sqlExecutor.update(builder);
    }

    public int deleteByKey(String configKey) {
        return sqlExecutor.delete(SQL.delete(SysConfigItem.class)
                .eq(SysConfigItem::getConfigKey, configKey));
    }
}
