package com.nway.system.identity.web.model;

import com.nway.system.common.web.PageParam;
import lombok.Data;

import java.util.List;

/**
 * 用户信息
 */
@Data
public class UserQuery extends PageParam {
    /**
     * 工号
     */
    private String employeeId;
    /**
     * 真实姓名
     */
    private String realName;
    /**
     * 关键字：姓名或工号模糊搜索（管理员任命等场景专用）
     */
    private String keyword;
    /**
     * 关键字是否同时匹配手机号（默认 false，仅开放平台选人搜索使用；不影响既有查询行为）
     */
    private boolean keywordMatchPhone;
    /**
     * 用户状态筛选（using/disabled），为空时不筛选
     */
    private String status;
    /**
     * 部门 id 集合筛选（业务筛选条件；数据权限条件由 DataScopeSql 显式注入，不写入该字段）
     */
    private List<String> deptIdIn;
    /**
     * 创建人工号筛选（业务筛选条件）
     */
    private String creatorId;
    /**
     * 按租户编码过滤（用于角色绑定用户时指定角色所属租户）
     */
    private String tenantCode;

}
