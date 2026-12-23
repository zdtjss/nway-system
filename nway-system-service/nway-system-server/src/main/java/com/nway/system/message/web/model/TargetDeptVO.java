package com.nway.system.message.web.model;

import lombok.Data;

import java.util.List;

/**
 * 接收目标-部门树节点。
 */
@Data
public class TargetDeptVO {
    private String id;
    private String deptCode;
    private String deptName;
    private String parentId;
    private List<TargetDeptVO> children;
}
