package com.nway.system.identity.web.model;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 生物识别 challenge 申请参数。
 */
@Data
public class BioChallengeDto {
    /**
     * 客户端类型：pc / mobile
     */
    @NotBlank(message = "客户端类型不能为空")
    private String clientType;

    /**
     * 可选：本地已保存的 credentialId（仅用于把登录 challenge 绑定到该凭证）
     */
    private String credentialId;
}
