package com.nway.system.jwt;

import com.nway.system.common.exception.NwaySystemException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Set;

/**
 * JWT 私钥加解密。
 * <p>
 * AES-GCM（256 位密钥，SHA-256 派生），密文格式 {@code v1:base64(iv || ciphertext)}。
 * 主密钥来自 {@code nway.jwt.crypto-key}（环境变量 {@code JWT_CRYPTO_KEY}）。
 * 非开发环境未配置主密钥时拒绝写入/读取私钥。
 *
 * @author nway
 */
@Slf4j
@Component
public class JwtKeyCrypto {

    private static final String PREFIX = "v1:";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_LENGTH_BITS = 128;
    private static final Set<String> DEV_PROFILES = Set.of("local", "dev", "test");

    private final SecretKeySpec key;
    private final boolean strict;
    private final SecureRandom random = new SecureRandom();

    public JwtKeyCrypto(@Value("${nway.jwt.crypto-key:}") String configuredKey, Environment environment) {
        this.strict = !Arrays.stream(environment.getActiveProfiles()).anyMatch(DEV_PROFILES::contains);
        if (configuredKey == null || configuredKey.isBlank()) {
            this.key = null;
            if (strict) {
                log.error("JWT 私钥加密主密钥（JWT_CRYPTO_KEY）未配置：非开发环境无法解密已有私钥、也无法生成新私钥，将导致启动失败或无法签发 Token（密钥轮换不可用）");
            } else {
                log.warn("JWT 私钥加密主密钥（JWT_CRYPTO_KEY）未配置，开发环境私钥将以明文存储");
            }
        } else {
            this.key = new SecretKeySpec(sha256(configuredKey), "AES");
        }
    }

    public boolean isEnabled() {
        return key != null;
    }

    /**
     * 加密私钥（PKCS#8 的 Base64 文本）。
     */
    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isEmpty() || isEncrypted(plaintext)) {
            return plaintext;
        }
        if (key == null) {
            if (strict) {
                throw new NwaySystemException("未配置 JWT 私钥加密主密钥（JWT_CRYPTO_KEY），禁止写入私钥");
            }
            return plaintext;
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] payload = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, payload, 0, iv.length);
            System.arraycopy(ciphertext, 0, payload, iv.length, ciphertext.length);
            return PREFIX + Base64.getEncoder().encodeToString(payload);
        } catch (Exception e) {
            throw new IllegalStateException("JWT 私钥加密失败", e);
        }
    }

    /**
     * 解密私钥；非 {@code v1:} 前缀视为明文（仅开发环境手工写入）。
     */
    public String decrypt(String stored) {
        if (stored == null || stored.isEmpty() || !isEncrypted(stored)) {
            return stored;
        }
        if (key == null) {
            throw new NwaySystemException("存在加密私钥但未配置主密钥（JWT_CRYPTO_KEY），无法解密");
        }
        try {
            byte[] payload = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            if (payload.length <= IV_LENGTH) {
                throw new IllegalStateException("密文长度非法");
            }
            byte[] iv = new byte[IV_LENGTH];
            System.arraycopy(payload, 0, iv, 0, IV_LENGTH);
            byte[] ciphertext = new byte[payload.length - IV_LENGTH];
            System.arraycopy(payload, IV_LENGTH, ciphertext, 0, ciphertext.length);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("JWT 私钥解密失败", e);
        }
    }

    public boolean isEncrypted(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("JWT 私钥主密钥派生失败", e);
        }
    }
}
