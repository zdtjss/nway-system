package com.nway.system.jwt;

/**
 * JWT 密钥作用域。
 *
 * @author nway
 */
public enum JwtKeyScope {

    /** 用户 Token */
    USER,

    /** 开放平台 Token */
    OPEN;

    public static JwtKeyScope parse(String value) {
        if (value == null || value.isBlank()) {
            return USER;
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("不支持的 JWT 密钥作用域：" + value);
        }
    }
}
