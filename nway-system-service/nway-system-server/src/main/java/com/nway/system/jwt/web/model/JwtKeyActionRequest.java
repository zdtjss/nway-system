package com.nway.system.jwt.web.model;

/**
 * JWT 密钥操作请求。
 *
 * @param scope USER / OPEN，缺省 USER
 * @param kid   目标密钥标识
 * @param alg   prepare / emergency-rotate 使用的算法，缺省 RS256
 * @param force activate 时是否跳过传播等待
 * @author nway
 */
public record JwtKeyActionRequest(String scope, String kid, String alg, Boolean force) {
}
