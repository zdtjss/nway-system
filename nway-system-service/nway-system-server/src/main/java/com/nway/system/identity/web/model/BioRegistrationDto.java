package com.nway.system.identity.web.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * WebAuthn 注册响应参数（navigator.credentials.create 结果）。
 */
@Data
public class BioRegistrationDto {
    @NotBlank(message = "客户端类型不能为空")
    private String clientType;

    @NotBlank(message = "challengeId 不能为空")
    private String challengeId;

    @NotBlank(message = "凭证 ID 不能为空")
    private String credentialId;

    @NotBlank(message = "rawId 不能为空")
    private String rawId;

    @NotBlank(message = "clientDataJSON 不能为空")
    private String clientDataJSON;

    @NotBlank(message = "authenticatorData 不能为空")
    private String authenticatorData;

    @NotBlank(message = "公钥不能为空")
    private String publicKey;

    @NotNull(message = "公钥算法不能为空")
    private Integer publicKeyAlgorithm;

    /**
     * 认证器传输方式（internal / hybrid / usb / nfc / ble）
     */
    private List<String> transports;
}
