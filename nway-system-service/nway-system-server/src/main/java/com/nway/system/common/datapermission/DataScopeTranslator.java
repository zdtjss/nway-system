package com.nway.system.common.datapermission;

import com.nway.spring.jdbc.sql.permission.WhereCondition;

import java.util.Collections;
import java.util.List;

/**
 * 范围 + 列角色 → {@link WhereCondition}。
 * <p>
 * 恒假条件 {@code 1 = 0} 必须配空集合（不能传 null），否则 nway-jdbc 会多追加一个无占位符对应的参数。
 */
public final class DataScopeTranslator {

    private DataScopeTranslator() {
    }

    static WhereCondition deny() {
        return new WhereCondition("1 = 0", List.of());
    }

    static WhereCondition eq(String column, String value) {
        return new WhereCondition(column + " = ?", value);
    }

    static WhereCondition in(String column, List<String> values) {
        if (values == null || values.isEmpty()) {
            return deny();
        }
        String placeholders = String.join(", ", Collections.nCopies(values.size(), "?"));
        return new WhereCondition(column + " IN (" + placeholders + ")", values);
    }

    /**
     * 显式模式：按映射翻译；缺列/空值/未知一律 deny。
     */
    static WhereCondition forMapping(ResolvedDataScope scope, String deptColumn, String ownerColumn) {
        if (scope == null || scope.kind() == null) {
            return deny();
        }
        return switch (scope.kind()) {
            case IGNORE, ALL -> null;
            case SELF -> (ownerColumn == null || ownerColumn.isBlank()
                    || scope.employeeId() == null || scope.employeeId().isBlank())
                    ? deny()
                    : eq(ownerColumn, scope.employeeId());
            case DEPT -> (deptColumn == null || deptColumn.isBlank() || scope.deptIds().isEmpty())
                    ? deny()
                    : in(deptColumn, scope.deptIds());
            case NONE -> deny();
        };
    }
}
