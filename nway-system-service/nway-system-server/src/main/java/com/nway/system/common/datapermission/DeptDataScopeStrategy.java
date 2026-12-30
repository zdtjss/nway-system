package com.nway.system.common.datapermission;

import com.nway.spring.jdbc.sql.SqlType;
import com.nway.spring.jdbc.sql.permission.PermissionStrategy;
import com.nway.spring.jdbc.sql.permission.WhereCondition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 部门列注解策略：DEPT 时追加 {@code column IN (...)}，NONE/无上下文/空集合 fail-closed。
 */
public class DeptDataScopeStrategy implements PermissionStrategy {

    private static final Logger log = LoggerFactory.getLogger(DeptDataScopeStrategy.class);

    @Override
    public WhereCondition getSqlSegment(SqlType sqlType, String column) {
        if (sqlType == SqlType.INSERT) {
            return null;
        }
        ResolvedDataScope scope = DataScopeContext.current();
        if (scope == null) {
            log.error("数据权限缺少上下文，已拒绝 {} 对列 {} 的访问（fail-closed）", sqlType, column);
            return DataScopeTranslator.deny();
        }
        if (scope.kind() == null) {
            return DataScopeTranslator.deny();
        }
        return switch (scope.kind()) {
            case IGNORE, ALL, SELF -> null;
            case DEPT -> DataScopeTranslator.in(column, scope.deptIds());
            case NONE -> DataScopeTranslator.deny();
        };
    }
}
