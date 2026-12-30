package com.nway.system.authorization.datapermission;

import com.nway.spring.jdbc.sql.builder.SqlBuilder;
import com.nway.spring.jdbc.sql.permission.WhereCondition;
import com.nway.system.common.datapermission.DataPermission;
import com.nway.system.common.datapermission.DataScopeContext;
import com.nway.system.common.datapermission.DataScopeSql;
import com.nway.system.common.datapermission.ResolvedDataScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/**
 * 数据权限门面：解析范围、一行包裹、忽略数据权限、委托显式注入。
 * <p>
 * 命名约定：{@code withPermissions} 只接收 {@link Supplier}，{@code runWithPermissions}
 * 只接收 {@link Runnable}，避免表达式 Lambda 同时兼容两者产生歧义。
 */
@Component
public class DataPermissions {

    private static final Logger log = LoggerFactory.getLogger(DataPermissions.class);

    private static final String DEFAULT_APP_CODE = "nway-system";

    private final DataScopeResolver resolver;

    public DataPermissions(DataScopeResolver resolver) {
        this.resolver = resolver;
    }

    public ResolvedDataScope resolve(String resourceCode, String action) {
        return resolver.resolve(resourceCode, action);
    }

    public ResolvedDataScope resolve(String appCode, String resourceCode, String action) {
        return resolver.resolve(appCode, resourceCode, action);
    }

    public <R> R withPermissions(String resourceCode, String action, Supplier<R> supplier) {
        return withPermissions(DEFAULT_APP_CODE, resourceCode, action, supplier);
    }

    public <R> R withPermissions(String appCode, String resourceCode, String action, Supplier<R> supplier) {
        return DataScopeContext.run(resolveSafely(appCode, resourceCode, action), supplier);
    }

    public void runWithPermissions(String resourceCode, String action, Runnable runnable) {
        runWithPermissions(DEFAULT_APP_CODE, resourceCode, action, runnable);
    }

    public void runWithPermissions(String appCode, String resourceCode, String action, Runnable runnable) {
        DataScopeContext.run(resolveSafely(appCode, resourceCode, action), runnable);
    }

    public <R> R ignorePermissions(Supplier<R> supplier) {
        return DataScopeContext.bypass(supplier);
    }

    public void runIgnoringPermissions(Runnable action) {
        DataScopeContext.bypass(action);
    }

    public <T> void apply(SqlBuilder<?> builder, ResolvedDataScope scope, DataPermission<T> mapping) {
        DataScopeSql.apply(builder, scope, mapping);
    }

    public <T> WhereCondition whereCondition(ResolvedDataScope scope, DataPermission<T> mapping) {
        return DataScopeSql.whereCondition(scope, mapping);
    }

    private ResolvedDataScope resolveSafely(String appCode, String resourceCode, String action) {
        try {
            ResolvedDataScope scope = resolver.resolve(appCode, resourceCode, action);
            return scope == null ? ResolvedDataScope.none() : scope;
        } catch (RuntimeException e) {
            log.error("数据范围解析失败，按无数据处理执行: app={}, resource={}, action={}",
                    appCode, resourceCode, action, e);
            return ResolvedDataScope.none();
        }
    }
}
