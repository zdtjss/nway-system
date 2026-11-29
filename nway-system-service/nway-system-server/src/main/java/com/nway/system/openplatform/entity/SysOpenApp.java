package com.nway.system.openplatform.entity;

import com.nway.spring.jdbc.annotation.Table;
import com.nway.system.common.persistence.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 开放平台应用。
 *
 * @author nway
 */
@Data
@Table("sys_open_app")
@EqualsAndHashCode(callSuper = false)
public class SysOpenApp extends BaseEntity {

    /**
     * 应用编码
     */
    private String appCode;
    /**
     * 应用名称
     */
    private String appName;
    /**
     * 密钥（BCrypt 加密存储）
     */
    private String appSecret;
    /**
     * 状态：using/disabled
     */
    private String status;
    /**
     * 已授权 scope JSON 数组，如 ["user:read","org:read"]
     */
    private String grantedScopes;
    /**
     * 应用数据范围类型：ALL/DEPT/DEPT_WITH_SUB/CUSTOM/NONE
     */
    private String dataScopeType;
    /**
     * 策略包可查询目标范围：SELF/APP_TENANT/CONFIGURED/ALL
     */
    private String bundleScopeType;
    /**
     * CONFIGURED 时可查询的租户编码 JSON 数组
     */
    private String bundleTenantCodes;
    /**
     * 是否允许向超管目标下发通配策略包（仅平台级应用）
     */
    private Boolean allowSuperAdminBundle;
    /**
     * SSO 回调地址白名单 JSON 数组；空/NULL 表示该应用禁止 SSO。
     * 支持 https://host/path 精确匹配或 https://host/path* 前缀匹配。
     */
    private String ssoRedirectUris;
    /**
     * 密钥版本：重置密钥/禁用/删除时递增，旧开放 Token 立即失效
     */
    private Integer secretVersion;
    /**
     * 可访问部门 ID JSON 数组，CUSTOM 时有值
     */
    private String dataScopeDeptIds;
    /**
     * 每秒请求上限
     */
    private Integer rateLimit;
    /**
     * 每日请求上限
     */
    private Integer dailyLimit;
    /**
     * IP 白名单 JSON，空为不限
     */
    private String allowedIps;
    /**
     * 负责人工号
     */
    private String ownerEmployeeId;
    /**
     * 过期时间
     */
    private LocalDateTime expireTime;
}
