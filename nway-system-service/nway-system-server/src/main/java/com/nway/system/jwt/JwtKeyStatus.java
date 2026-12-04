package com.nway.system.jwt;

/**
 * JWT 密钥状态。
 *
 * @author nway
 */
public enum JwtKeyStatus {

    /** 已生成、公钥已发布，但尚未用于签发 */
    PREPARED,

    /** 当前签发使用的唯一密钥 */
    ACTIVE,

    /** 已停止签发，宽限期内仍用于验签 */
    PREVIOUS,

    /** 已退役，不再验签、不再下发 JWKS */
    RETIRED
}
