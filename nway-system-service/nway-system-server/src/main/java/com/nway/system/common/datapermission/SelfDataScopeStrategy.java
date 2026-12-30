package com.nway.system.common.datapermission;

import com.nway.spring.jdbc.sql.SqlType;
import com.nway.spring.jdbc.sql.permission.PermissionStrategy;
import com.nway.spring.jdbc.sql.permission.WhereCondition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 本人列注解策略：SELF 时追加 {@code column = ?}，NONE/空工号/无上下文 fail-closed。
 */
public class SelfDataScopeStrategy implements PermissionStrategy {

    private static final Logger log = LoggerFactory.getLogger(SelfDataScopeStrategy.class);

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
            case IGNORE, ALL, DEPT -> null;
            case SELF -> (scope.employeeId() == null || scope.employeeId().isBlank())
                    ? DataScopeTranslator.deny()
                    : DataScopeTranslator.eq(column, scope.employeeId());
            case NONE -> DataScopeTranslator.deny();
        };
    }
}
