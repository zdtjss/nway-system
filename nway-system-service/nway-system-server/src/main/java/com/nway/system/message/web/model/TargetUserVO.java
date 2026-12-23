package com.nway.system.message.web.model;

import lombok.Data;

/**
 * 接收目标-用户搜索候选。
 */
@Data
public class TargetUserVO {
    private String employeeId;
    private String realName;
    private String deptId;
    private String deptName;
}
