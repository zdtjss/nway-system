package com.nway.system.jwt;

import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Instant;

/**
 * 单把 JWT 签名密钥。
 * <p>
 * {@code toString()} 不输出私钥内容，避免日志/异常泄露。
 *
 * @param kid         RFC 7638 thumbprint
 * @param alg         RS256 / ES256 / HS256(legacy)
 * @param status      密钥状态
 * @param privateKey  私钥（legacy HMAC 为空）
 * @param publicKey   公钥
 * @param publicJwk   公钥 JWK JSON
 * @param activateAt  激活时间
 * @param retireAt    计划退役时间
 * @param createdTime 创建时间
 * @author nway
 */
public record JwtKeyMaterial(String kid, String alg, JwtKeyStatus status,
                             PrivateKey privateKey, PublicKey publicKey, String publicJwk,
                             Instant activateAt, Instant retireAt, Instant createdTime) {

    @Override
    public String toString() {
        return "JwtKeyMaterial{kid='" + kid + "', alg='" + alg + "', status=" + status + "}";
    }
}
