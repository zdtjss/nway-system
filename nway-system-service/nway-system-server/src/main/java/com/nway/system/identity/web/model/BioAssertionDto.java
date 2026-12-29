package com.nway.system.identity.web.model;

import lombok.Data;

/**
 * WebAuthn 登录断言（navigator.credentials.get 返回结果）。
 */
@Data
public class BioAssertionDto {
    private String id;
    private String rawId;
    private String clientDataJSON;
    private String authenticatorData;
    private String signature;
    private String userHandle;
}
