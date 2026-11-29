package com.nway.system.identity.entity;

import com.nway.spring.jdbc.annotation.Column;
import com.nway.spring.jdbc.annotation.Table;
import com.nway.spring.jdbc.annotation.enums.ColumnType;
import com.nway.spring.jdbc.sql.LogicFieldStrategy;
import com.nway.spring.jdbc.sql.fill.StringIdStrategy;
import com.nway.system.common.persistence.TenantCodeStrategy;
import com.nway.system.common.persistence.TenantPermissionStrategy;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户角色关联
 */
@Data
@Table("sys_user_role")
public class UserRole {

    @Column(type = ColumnType.ID, fillStrategy = StringIdStrategy.class)
    private String id;

    private String employeeId;

    private String roleId;

    /**
     * 绑定归属租户（= 用户租户）。
     * <p>
     * 角色所属租户通过 {@code role_id} 关联 {@code sys_role} 获得；
     * 本列只表达「这条绑定属于哪个租户」，参与租户读写隔离，
     * 因此写 public 角色绑定不再需要 public 写授权（绑定归属仍为用户租户）。
     */
    @Column(fillStrategy = TenantCodeStrategy.class, permissionStrategy = TenantPermissionStrategy.class)
    private String tenantCode;

    private String creatorId;

    private LocalDateTime createTime;

    @Column(fillStrategy = LogicFieldStrategy.class, permissionStrategy = LogicFieldStrategy.class)
    private Boolean isDeleted;
}
