package com.nway.system.identity.entity;

import com.nway.spring.jdbc.annotation.Table;
import com.nway.system.common.persistence.BaseEntity;
import lombok.Data;

/**
 * 用户生物识别（WebAuthn）凭证。
 * <p>
 * 每个用户在每个终端类型（PC / 移动端）最多绑定一条有效凭证；
 * 服务端保存公钥与签名计数器，登录时必须校验 WebAuthn 断言签名，不能仅凭 credentialId 登录。
 */
@Data
@Table("sys_user_bio_credential")
public class UserBioCredential extends BaseEntity {
    /**
     * 用户工号
     */
    private String employeeId;
    /**
     * 客户端类型：pc / mobile
     */
    private String clientType;
    /**
     * WebAuthn userHandle（不透明随机标识，不作为个人信息，不暴露工号）
     */
    private String userHandle;
    /**
     * WebAuthn credentialId（base64url 规范形式）
     */
    private String credentialId;
    /**
     * credentialId 的 SHA-256 摘要（用于唯一索引与登录定位）
     */
    private String credentialIdHash;
    /**
     * 公钥（base64url 编码的 SPKI DER）
     */
    private String publicKey;
    /**
     * 签名算法：ES256 / RS256
     */
    private String algorithm;
    /**
     * 签名计数器
     */
    private Long signCount;
    /**
     * 认证器传输方式（逗号分隔，如 internal,hybrid）
     */
    private String transports;
    /**
     * 是否有效（解绑后置 false）
     */
    private Boolean isValid;
}
