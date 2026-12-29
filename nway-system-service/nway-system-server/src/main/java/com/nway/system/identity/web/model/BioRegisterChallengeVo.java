package com.nway.system.identity.web.model;

/**
 * 生物识别注册 challenge 响应。
 *
 * @param challenge   base64url 编码的一次性 challenge
 * @param challengeId 服务端 challenge 标识（注册提交时回传）
 * @param rpId        WebAuthn RP ID
 * @param userId      WebAuthn user.id（平台内用工号）
 * @param userName    WebAuthn user.name
 * @param displayName WebAuthn user.displayName
 */
public record BioRegisterChallengeVo(String challenge, String challengeId, String rpId,
                                     String userId, String userName, String displayName) {
}
