package com.nway.system.message.dao;

import com.nway.spring.jdbc.SqlExecutor;
import com.nway.spring.jdbc.pagination.Page;
import com.nway.spring.jdbc.sql.SQL;
import com.nway.spring.jdbc.sql.builder.QueryBuilder;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.identity.entity.Role;
import com.nway.system.identity.entity.SysDept;
import com.nway.system.identity.entity.SysUserDept;
import com.nway.system.identity.entity.User;
import com.nway.system.identity.entity.UserRole;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;
import org.springframework.util.CollectionUtils;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 受众解析查询（由 {@link com.nway.system.message.application.target.MessageTargetService}
 * 在显式系统上下文中调用，并按有效发送租户显式过滤，避免跨租户解析）。
 */
@Repository
public class MessageTargetQueryDao {

    @Autowired
    private SqlExecutor sqlExecutor;

    public User findUserByEmployeeId(String employeeId) {
        return sqlExecutor.queryFirst(SQL.query(User.class).eq(User::getEmployeeId, employeeId));
    }

    public List<User> queryUsersByEmployeeIds(Collection<String> employeeIds) {
        if (CollectionUtils.isEmpty(employeeIds)) {
            return List.of();
        }
        return sqlExecutor.queryList(SQL.query(User.class).in(User::getEmployeeId, employeeIds));
    }

    public SysDept findDeptById(String deptId) {
        return sqlExecutor.queryFirst(SQL.query(SysDept.class).eq(SysDept::getId, deptId));
    }

    /**
     * 查询租户内指定层级编码前缀的有效部门（含自身与子部门）。
     */
    public List<SysDept> queryActiveDeptSubtree(String tenantCode, String deptCodePrefix) {
        return sqlExecutor.queryList(SQL.query(SysDept.class)
                .eq(SysDept::getTenantCode, tenantCode)
                .likeRight(SysDept::getDeptCode, deptCodePrefix)
                .eq(SysDept::getStatus, "using")
                .orderBy(SysDept::getDeptCode));
    }

    /**
     * 查询租户内全部在用部门（按层级编码排序）。
     */
    public List<SysDept> queryActiveDepts(String tenantCode) {
        return sqlExecutor.queryList(SQL.query(SysDept.class)
                .eq(SysDept::getTenantCode, tenantCode)
                .eq(SysDept::getStatus, "using")
                .orderBy(SysDept::getDeptCode));
    }

    public List<SysDept> queryDeptsByIds(Collection<String> deptIds) {
        if (CollectionUtils.isEmpty(deptIds)) {
            return List.of();
        }
        return sqlExecutor.queryList(SQL.query(SysDept.class).in(SysDept::getId, deptIds));
    }

    /**
     * 查询租户内指定部门集合的用户任职关系（含主部门与兼职）。
     */
    public List<SysUserDept> queryUserDeptsInTenantAndDeptIds(String tenantCode, Collection<String> deptIds) {
        if (CollectionUtils.isEmpty(deptIds)) {
            return List.of();
        }
        return sqlExecutor.queryList(SQL.query(SysUserDept.class)
                .eq(SysUserDept::getTenantCode, tenantCode)
                .in(SysUserDept::getDeptId, deptIds));
    }

    public List<User> queryActiveUsersByTenantAndDeptIds(String tenantCode, Collection<String> deptIds) {
        if (CollectionUtils.isEmpty(deptIds)) {
            return List.of();
        }
        return sqlExecutor.queryList(SQL.query(User.class)
                .eq(User::getTenantCode, tenantCode)
                .in(User::getDeptId, deptIds)
                .eq(User::getStatus, "using"));
    }

    public Role findRoleById(String roleId) {
        return sqlExecutor.queryFirst(SQL.query(Role.class).eq(Role::getId, roleId));
    }

    public List<UserRole> queryRoleBindingsInTenant(String roleId, String tenantCode) {
        return sqlExecutor.queryList(SQL.query(UserRole.class)
                .eq(UserRole::getRoleId, roleId)
                .eq(UserRole::getTenantCode, tenantCode));
    }

    public List<User> queryActiveUsersByEmployeeIdsInTenant(String tenantCode, Collection<String> employeeIds) {
        if (CollectionUtils.isEmpty(employeeIds)) {
            return List.of();
        }
        return sqlExecutor.queryList(SQL.query(User.class)
                .eq(User::getTenantCode, tenantCode)
                .in(User::getEmployeeId, employeeIds)
                .eq(User::getStatus, "using"));
    }

    /**
     * 目标选择器-搜索租户内有效用户：关键字匹配姓名/工号，可按部门子树（含跨部门任职）过滤。
     */
    public List<User> searchActiveUsers(String tenantCode, String keyword, Collection<String> deptIds, int limit) {
        QueryBuilder queryBuilder = SQL.query(User.class)
                .eq(User::getTenantCode, tenantCode)
                .eq(User::getStatus, "using")
                .orderBy(User::getRealName);
        if (StringUtils.isNotBlank(keyword)) {
            String like = "%" + keyword.trim() + "%";
            queryBuilder.and(e -> e.like(User::getEmployeeId, like).or().like(User::getRealName, like));
        }
        if (!CollectionUtils.isEmpty(deptIds)) {
            Set<String> relationEmployeeIds = queryEmployeeIdsByDeptIds(tenantCode, deptIds);
            if (relationEmployeeIds.isEmpty()) {
                queryBuilder.in(User::getDeptId, deptIds);
            } else {
                queryBuilder.and(e -> e.in(User::getDeptId, deptIds)
                        .or().in(User::getEmployeeId, relationEmployeeIds));
            }
        }
        Page<User> page = sqlExecutor.queryPage(queryBuilder, 1, Math.max(1, limit));
        if (page == null || page.getPageData() == null) {
            return List.of();
        }
        return page.getPageData();
    }

    /**
     * 目标选择器-搜索角色：本租户角色 + public 共享角色。
     */
    public List<Role> searchActiveRoles(String tenantCode, String keyword, int limit) {
        QueryBuilder queryBuilder = SQL.query(Role.class)
                .in(Role::getTenantCode, List.of(tenantCode, TenantUtil.PUBLIC_TENANT_CODE))
                .orderBy(Role::getRoleName);
        if (StringUtils.isNotBlank(keyword)) {
            String like = "%" + keyword.trim() + "%";
            queryBuilder.and(e -> e.like(Role::getRoleName, like).or().like(Role::getRoleCode, like));
        }
        Page<Role> page = sqlExecutor.queryPage(queryBuilder, 1, Math.max(1, limit));
        if (page == null || page.getPageData() == null) {
            return List.of();
        }
        return page.getPageData();
    }

    private Set<String> queryEmployeeIdsByDeptIds(String tenantCode, Collection<String> deptIds) {
        List<SysUserDept> relations = sqlExecutor.queryList(SQL.query(SysUserDept.class)
                .eq(SysUserDept::getTenantCode, tenantCode)
                .in(SysUserDept::getDeptId, deptIds));
        Set<String> employeeIds = new LinkedHashSet<>();
        if (relations == null) {
            return employeeIds;
        }
        for (SysUserDept relation : relations) {
            if (StringUtils.isNotBlank(relation.getEmployeeId())) {
                employeeIds.add(relation.getEmployeeId());
            }
        }
        return employeeIds;
    }
}
