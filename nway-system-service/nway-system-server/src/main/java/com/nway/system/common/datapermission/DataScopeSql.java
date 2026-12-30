package com.nway.system.common.datapermission;

import com.nway.spring.jdbc.sql.builder.SqlBuilder;
import com.nway.spring.jdbc.sql.permission.WhereCondition;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * 显式注入：把数据范围条件追加到 nway-jdbc Builder，或输出原生 SQL 片段。
 * <p>
 * scope 为 ALL / IGNORE 时不追加；缺列、空值、NONE、未知一律 fail-closed 为 {@code 1 = 0}。
 */
public final class DataScopeSql {

    private DataScopeSql() {
    }

    /** 追加到 nway-jdbc Builder；scope 为 ALL/IGNORE 时不追加 */
    public static <T> void apply(SqlBuilder<?> builder, ResolvedDataScope scope, DataPermission<T> mapping) {
        WhereCondition condition = whereCondition(scope, mapping);
        if (condition != null) {
            builder.appendCondition(condition);
        }
    }

    public static <T> WhereCondition whereCondition(ResolvedDataScope scope, DataPermission<T> mapping) {
        return DataScopeTranslator.forMapping(scope,
                mapping == null ? null : mapping.deptColumnName(),
                mapping == null ? null : mapping.ownerColumnName());
    }

    /** 原生 SQL 兜底：把 WhereCondition 展开为 expr + 有序参数 */
    public static <T> SqlFragment fragment(ResolvedDataScope scope, DataPermission<T> mapping) {
        WhereCondition condition = whereCondition(scope, mapping);
        if (condition == null) {
            return null;
        }
        return new SqlFragment(condition.getExpr(), toParams(condition.getValue()));
    }

    private static List<Object> toParams(Object value) {
        if (value == null) {
            return List.of();
        }
        List<Object> params = new ArrayList<>();
        if (value instanceof Collection<?> collection) {
            params.addAll(collection);
        } else if (value.getClass().isArray()) {
            int length = Array.getLength(value);
            for (int i = 0; i < length; i++) {
                params.add(Array.get(value, i));
            }
        } else {
            params.add(value);
        }
        return Collections.unmodifiableList(params);
    }

    public record SqlFragment(String sql, List<Object> params) {
        public SqlFragment {
            params = params == null ? List.of()
                    : Collections.unmodifiableList(new ArrayList<>(params));
        }
    }
}
