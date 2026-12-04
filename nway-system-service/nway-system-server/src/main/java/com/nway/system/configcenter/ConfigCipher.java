package com.nway.system.configcenter;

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
 * 敏感配置值加解密。
 * <p>
 * AES-GCM（256 位密钥，SHA-256 派生），密文格式 {@code v1:base64(iv || ciphertext)}。
 * <ul>
 *   <li>开发/测试（local/dev/test）未配置主密钥：明文存储并告警；</li>
 *   <li>非开发环境未配置主密钥：拒绝保存敏感配置（fail-closed），避免明文落库。</li>
 * </ul>
 *
 * @author nway
 */
@Slf4j
@Component
public class ConfigCipher {

    private static final String PREFIX = "v1:";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;
    private static final int TAG_LENGTH_BITS = 128;
    private static final int TAG_LENGTH_BYTES = TAG_LENGTH_BITS / 8;
    /** 合法密文最短长度：IV + GCM tag + 至少 1 字节明文 */
    private static final int MIN_PAYLOAD_LENGTH = IV_LENGTH + TAG_LENGTH_BYTES + 1;
    private static final int MAX_PAYLOAD_LENGTH = 10 * 1024 * 1024;
    private static final Set<String> DEV_PROFILES = Set.of("local", "dev", "test");

    private final SecretKeySpec key;
    private final boolean strict;
    private final SecureRandom random = new SecureRandom();

    public ConfigCipher(@Value("${nway.config.crypto-key:}") String configuredKey,
                        Environment environment) {
        this.strict = !Arrays.stream(environment.getActiveProfiles()).anyMatch(DEV_PROFILES::contains);
        if (configuredKey == null || configuredKey.isBlank()) {
            this.key = null;
            if (strict) {
                log.error("配置中心未配置加密主密钥（NWAY_CONFIG_CRYPTO_KEY），非开发环境将拒绝保存敏感配置");
            } else {
                log.warn("配置中心未配置加密主密钥（NWAY_CONFIG_CRYPTO_KEY），敏感配置将以明文存储");
            }
        } else {
            this.key = new SecretKeySpec(sha256(configuredKey), "AES");
        }
    }

    public boolean isEnabled() {
        return key != null;
    }

    /**
     * 加密敏感值。
     * <p>
     * 非开发环境未配置主密钥时抛出业务异常，阻止敏感配置明文落库。
     */
    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isEmpty() || isEncrypted(plaintext)) {
            return plaintext;
        }
        if (key == null) {
            if (strict) {
                throw new NwaySystemException(
                        "未配置配置中心加密主密钥（NWAY_CONFIG_CRYPTO_KEY），禁止保存敏感配置");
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
            throw new IllegalStateException("敏感配置加密失败", e);
        }
    }

    /**
     * 解密敏感值；非 {@code v1:} 前缀视为历史明文（兼容手工写入）。
     */
    public String decrypt(String stored) {
        if (stored == null || stored.isEmpty() || !isEncrypted(stored)) {
            return stored;
        }
        if (key == null) {
            throw new NwaySystemException("存在加密配置但未配置主密钥（NWAY_CONFIG_CRYPTO_KEY），无法解密");
        }
        try {
            byte[] payload = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            if (payload.length < MIN_PAYLOAD_LENGTH || payload.length > MAX_PAYLOAD_LENGTH) {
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
            throw new IllegalStateException("敏感配置解密失败", e);
        }
    }

    /**
     * 是否为合法密文：仅看 {@code v1:} 前缀会把历史明文误判为密文。
     * <p>
     * 这里同时校验 Base64 可解码、长度覆盖 IV + GCM tag + 至少 1 字节明文，
     * 避免 {@code v1:} 开头且恰好是合法 Base64 的明文被原样落库后无法解密。
     */
    public boolean isEncrypted(String value) {
        if (value == null || !value.startsWith(PREFIX)) {
            return false;
        }
        try {
            int length = Base64.getDecoder().decode(value.substring(PREFIX.length())).length;
            return length >= MIN_PAYLOAD_LENGTH && length <= MAX_PAYLOAD_LENGTH;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("配置加密主密钥派生失败", e);
        }
    }
}
