package com.nway.system.authorization.entity;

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
 * 授权模板（租户开通套餐）：一组角色 + 角色内授权清单。
 */
@Data
@Table("sys_grant_template")
public class SysGrantTemplate {

    @Column(type = ColumnType.ID, fillStrategy = StringIdStrategy.class)
    private String id;

    private String templateCode;

    private String name;

    private String description;

    /** 主应用（角色默认所属应用） */
    private String appCode;

    /** 角色与授权清单（JSON，结构见迁移脚本注释） */
    private String itemsJson;

    /** ACTIVE/DISABLED */
    private String status;

    /**
     * 模板归属租户：{@code public} 表示平台级模板，其余表示租户模板。
     * <p>
     * 写入时显式赋值；fill 仅兜底当前租户。读隔离按本列自动过滤：
     * 平台模板（public）对所有租户可见，租户模板仅归属租户可见。
     */
    @Column(fillStrategy = TenantCodeStrategy.class, permissionStrategy = TenantPermissionStrategy.class)
    private String ownerTenantCode;

    /** PLATFORM/TENANT */
    private String tenantScope;

    private String creatorId;

    private String creatorName;

    private String modifierId;

    private String modifierName;

    private LocalDateTime createTime;

    private LocalDateTime modifiedTime;

    @Column(fillStrategy = LogicFieldStrategy.class, permissionStrategy = LogicFieldStrategy.class)
    private Boolean isDeleted;
}
