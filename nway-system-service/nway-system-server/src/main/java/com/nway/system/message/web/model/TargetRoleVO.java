package com.nway.system.message.web.model;

import lombok.Data;

/**
 * 接收目标-角色搜索候选。
 */
@Data
public class TargetRoleVO {
    private String id;
    private String roleCode;
    private String roleName;
    private String tenantCode;
}
