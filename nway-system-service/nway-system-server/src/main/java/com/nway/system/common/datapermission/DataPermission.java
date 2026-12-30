package com.nway.system.common.datapermission;

import com.nway.spring.jdbc.sql.SqlBuilderUtils;
import com.nway.spring.jdbc.sql.function.SFunction;

/**
 * 显式 Lambda 列映射。
 * <p>
 * 列名通过带实体 Class 的 {@link SqlBuilderUtils#getColumn(Class, SFunction)} 解析，
 * 保证继承字段（如 BaseEntity 上的字段）在子类实体上也能正确映射。
 */
public final class DataPermission<T> {

    private final Class<T> entityClass;
    private SFunction<T, ?> deptColumn;
    private SFunction<T, ?> ownerColumn;

    private DataPermission(Class<T> entityClass) {
        this.entityClass = entityClass;
    }

    public static <T> DataPermission<T> of(Class<T> entityClass) {
        return new DataPermission<>(entityClass);
    }

    /** 部门列：DEPT / DEPT_TREE 时命中，如 User::getDeptId */
    public <R> DataPermission<T> dept(SFunction<T, R> column) {
        this.deptColumn = column;
        return this;
    }

    /** 本人列：SELF 时命中，如 User::getEmployeeId / Order::getCreatorId */
    public <R> DataPermission<T> owner(SFunction<T, R> column) {
        this.ownerColumn = column;
        return this;
    }

    String deptColumnName() {
        return deptColumn == null ? null : SqlBuilderUtils.getColumn(entityClass, deptColumn);
    }

    String ownerColumnName() {
        return ownerColumn == null ? null : SqlBuilderUtils.getColumn(entityClass, ownerColumn);
    }
}
