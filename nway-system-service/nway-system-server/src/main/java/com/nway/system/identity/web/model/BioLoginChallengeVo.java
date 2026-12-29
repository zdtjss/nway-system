package com.nway.system.identity.web.model;

/**
 * 生物识别登录 challenge 响应。
 *
 * @param challenge   base64url 编码的一次性 challenge
 * @param challengeId 服务端 challenge 标识（登录提交时回传）
 * @param rpId        WebAuthn RP ID
 */
public record BioLoginChallengeVo(String challenge, String challengeId, String rpId) {
}
