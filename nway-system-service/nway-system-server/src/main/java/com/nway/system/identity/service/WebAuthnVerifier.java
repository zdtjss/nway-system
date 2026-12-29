package com.nway.system.identity.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECPoint;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * WebAuthn 纯校验逻辑（无 Spring 依赖，便于单元测试）。
 * <p>
 * 注册校验：clientDataJSON（type/challenge/origin）+ authenticatorData（rpIdHash/UP/UV/AT/凭证 ID）
 * + 公钥（SPKI）；登录校验：clientDataJSON + authenticatorData + 使用已保存公钥验签。
 * 说明：不校验证书链（等同 attestation=none 的信任模型），但断言签名必须由已保存公钥验证通过。
 */
public final class WebAuthnVerifier {

    /** COSE 算法：ECDSA w/ SHA-256（P-256） */
    public static final int ALG_ES256 = -7;
    /** COSE 算法：RSASSA-PKCS1-v1_5 w/ SHA-256 */
    public static final int ALG_RS256 = -257;

    private static final int FLAG_UP = 0x01;
    private static final int FLAG_UV = 0x04;
    private static final int FLAG_BE = 0x08;
    private static final int FLAG_BS = 0x10;
    private static final int FLAG_AT = 0x40;
    private static final int AUTH_DATA_FLAG_OFFSET = 32;
    private static final int AUTH_DATA_SIGN_COUNT_OFFSET = 33;
    private static final int AUTH_DATA_CREDENTIAL_ID_LEN_OFFSET = 53;
    private static final int AUTH_DATA_CREDENTIAL_ID_OFFSET = 55;
    private static final int MAX_CREDENTIAL_ID_LENGTH = 1023;

    private WebAuthnVerifier() {
    }

    /**
     * 注册校验结果。
     */
    public record RegistrationResult(String credentialId, String publicKey, String algorithm, long signCount) {
    }

    /**
     * 校验失败异常（内部使用，由上层转换为用户可见业务异常）。
     */
    public static class VerificationException extends RuntimeException {
        public VerificationException(String message) {
            super(message);
        }
    }

    /**
     * 仅提取 clientDataJSON 中的 origin（供上层先做站点来源校验）。
     */
    public static String extractOrigin(String clientDataJSON) {
        return parseClientData(clientDataJSON).origin();
    }

    /**
     * 校验注册响应。
     *
     * @param expectedChallenge 服务端签发的一次性 challenge
     * @param rpId              期望的 RP ID
     * @param expectedOrigin    期望的站点 Origin
     * @param credentialId      前端回传的凭证 ID（id）
     * @param rawId             前端回传的 rawId
     * @param clientDataJSON    base64url 编码的 clientDataJSON
     * @param authenticatorData base64url 编码的 authenticatorData
     * @param publicKey         base64url 编码的 SPKI 公钥
     * @param publicKeyAlgorithm COSE 算法编号（-7 / -257）
     * @return 规范化后的注册结果
     */
    public static RegistrationResult verifyRegistration(String expectedChallenge, String rpId, String expectedOrigin,
                                                        String credentialId, String rawId, String clientDataJSON,
                                                        String authenticatorData, String publicKey,
                                                        Integer publicKeyAlgorithm) {
        requireText(credentialId, "credentialId 为空");
        requireText(rawId, "rawId 为空");
        requireText(publicKey, "publicKey 为空");
        if (publicKeyAlgorithm == null) {
            throw fail("缺少公钥算法");
        }
        ClientData clientData = parseClientData(clientDataJSON);
        if (!"webauthn.create".equals(clientData.type())) {
            throw fail("clientData.type 不是 webauthn.create");
        }
        verifyClientData(clientData, expectedChallenge, expectedOrigin);

        byte[] authData = decodeBase64Url(authenticatorData, "authenticatorData 解码失败");
        if (authData.length < AUTH_DATA_CREDENTIAL_ID_OFFSET) {
            throw fail("authenticatorData 长度不足");
        }
        verifyRpIdHash(authData, rpId);
        int flags = authData[AUTH_DATA_FLAG_OFFSET] & 0xFF;
        if ((flags & FLAG_UP) == 0 || (flags & FLAG_UV) == 0) {
            throw fail("未完成用户验证（UP/UV 标记缺失）");
        }
        verifyBackupFlags(flags);
        if ((flags & FLAG_AT) == 0) {
            throw fail("缺少已认证凭证数据（AT 标记缺失）");
        }
        int credIdLen = ((authData[AUTH_DATA_CREDENTIAL_ID_LEN_OFFSET] & 0xFF) << 8)
                | (authData[AUTH_DATA_CREDENTIAL_ID_LEN_OFFSET + 1] & 0xFF);
        if (credIdLen <= 0 || credIdLen > MAX_CREDENTIAL_ID_LENGTH) {
            throw fail("凭证 ID 长度非法");
        }
        int credEnd = AUTH_DATA_CREDENTIAL_ID_OFFSET + credIdLen;
        if (authData.length < credEnd) {
            throw fail("authenticatorData 凭证 ID 截断");
        }
        byte[] authCredentialId = Arrays.copyOfRange(authData, AUTH_DATA_CREDENTIAL_ID_OFFSET, credEnd);
        byte[] submittedId = decodeBase64Url(credentialId, "credentialId 解码失败");
        byte[] submittedRawId = decodeBase64Url(rawId, "rawId 解码失败");
        if (!MessageDigest.isEqual(authCredentialId, submittedId)
                || !MessageDigest.isEqual(authCredentialId, submittedRawId)) {
            throw fail("凭证 ID 与认证器数据不一致");
        }

        Map<Object, Object> cosePublicKey = parseCosePublicKey(authData, credEnd);
        verifyPublicKeyBinding(cosePublicKey, publicKey, publicKeyAlgorithm);
        long signCount = readUInt32(authData, AUTH_DATA_SIGN_COUNT_OFFSET);
        return new RegistrationResult(base64UrlEncode(authCredentialId), publicKey,
                algorithmName(publicKeyAlgorithm), signCount);
    }

    /**
     * 校验登录断言签名。
     *
     * @param expectedChallenge 服务端签发的一次性 challenge
     * @param rpId              期望的 RP ID
     * @param expectedOrigin    期望的站点 Origin
     * @param publicKey         已保存的公钥（base64url SPKI）
     * @param algorithm         已保存的算法名（ES256 / RS256）
     * @param clientDataJSON    base64url 编码的 clientDataJSON
     * @param authenticatorData base64url 编码的 authenticatorData
     * @param signature         base64url 编码的签名
     * @return 断言中的签名计数器
     */
    public static long verifyAssertion(String expectedChallenge, String rpId, String expectedOrigin,
                                       String publicKey, String algorithm, String clientDataJSON,
                                       String authenticatorData, String signature) {
        requireText(signature, "signature 为空");
        ClientData clientData = parseClientData(clientDataJSON);
        if (!"webauthn.get".equals(clientData.type())) {
            throw fail("clientData.type 不是 webauthn.get");
        }
        verifyClientData(clientData, expectedChallenge, expectedOrigin);

        byte[] authData = decodeBase64Url(authenticatorData, "authenticatorData 解码失败");
        if (authData.length < AUTH_DATA_SIGN_COUNT_OFFSET + 4) {
            throw fail("authenticatorData 长度不足");
        }
        verifyRpIdHash(authData, rpId);
        int flags = authData[AUTH_DATA_FLAG_OFFSET] & 0xFF;
        if ((flags & FLAG_UP) == 0 || (flags & FLAG_UV) == 0) {
            throw fail("未完成用户验证（UP/UV 标记缺失）");
        }
        verifyBackupFlags(flags);
        if ((flags & FLAG_AT) != 0) {
            throw fail("断言数据不应包含已认证凭证数据（AT 标记非法）");
        }
        PublicKey key = parseStoredPublicKey(publicKey, algorithm);
        byte[] signatureBytes = decodeBase64Url(signature, "signature 解码失败");
        try {
            Signature verifier = Signature.getInstance(signatureAlgorithm(algorithm));
            verifier.initVerify(key);
            verifier.update(authData);
            verifier.update(sha256(clientData.jsonBytes()));
            if (!verifier.verify(signatureBytes)) {
                throw fail("签名验证未通过");
            }
        } catch (VerificationException e) {
            throw e;
        } catch (Exception e) {
            throw fail("签名验证异常：" + e.getMessage());
        }
        return readUInt32(authData, AUTH_DATA_SIGN_COUNT_OFFSET);
    }

    /**
     * 计算 credentialId 的规范形式 SHA-256 摘要（十六进制）。
     */
    public static String hashCredentialId(String credentialId) {
        String canonical = base64UrlEncode(decodeBase64Url(credentialId, "credentialId 解码失败"));
        return hashCanonicalCredentialId(canonical);
    }

    /**
     * 计算已是规范 base64url 形式的 credentialId 摘要。
     */
    public static String hashCanonicalCredentialId(String canonicalCredentialId) {
        byte[] digest = sha256(canonicalCredentialId.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    public static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    public static String base64UrlEncode(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    public static byte[] decodeBase64Url(String value, String errorMessage) {
        if (value == null || value.isBlank()) {
            throw fail(errorMessage);
        }
        try {
            String normalized = value.trim();
            int remainder = normalized.length() % 4;
            if (remainder == 1) {
                throw fail(errorMessage);
            }
            if (remainder > 0) {
                normalized = normalized + "=".repeat(4 - remainder);
            }
            return Base64.getUrlDecoder().decode(normalized);
        } catch (VerificationException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw fail(errorMessage);
        }
    }

    /**
     * 校验断言中的 userHandle 是否与注册时保存的不透明 userHandle 一致。
     * <p>
     * WebAuthn 规范要求：若认证流程开始前未识别用户（discoverable credential），userHandle 必须存在；
     * 若已通过 credentialId 提示识别用户，userHandle 存在时仍需校验一致。
     *
     * @param assertionUserHandle base64url 编码的 userHandle（可空）
     * @param storedUserHandle    注册时保存的 userHandle 字符串
     * @param required            是否必须提供 userHandle
     */
    public static void verifyUserHandle(String assertionUserHandle, String storedUserHandle, boolean required) {
        if (storedUserHandle == null || storedUserHandle.isBlank()) {
            throw fail("用户标识缺失");
        }
        if (assertionUserHandle == null || assertionUserHandle.isBlank()) {
            if (required) {
                throw fail("缺少 userHandle");
            }
            return;
        }
        byte[] actual = decodeBase64Url(assertionUserHandle, "userHandle 解码失败");
        byte[] expected = storedUserHandle.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(actual, expected)) {
            throw fail("userHandle 不匹配");
        }
    }

    private static void verifyClientData(ClientData clientData, String expectedChallenge, String expectedOrigin) {
        byte[] expectedChallengeBytes = decodeBase64Url(expectedChallenge, "服务端 challenge 非法");
        byte[] actualChallengeBytes = decodeBase64Url(clientData.challenge(), "clientData.challenge 非法");
        if (!MessageDigest.isEqual(expectedChallengeBytes, actualChallengeBytes)) {
            throw fail("challenge 不匹配");
        }
        if (!expectedOrigin.equals(clientData.origin())) {
            throw fail("origin 不匹配");
        }
        if (clientData.crossOrigin()) {
            throw fail("不允许跨站验证");
        }
        // 本系统登录/注册入口均为顶层页面，不接受 iframe 场景的 topOrigin
        if (clientData.topOrigin() != null && !clientData.topOrigin().isBlank()) {
            throw fail("不允许在 iframe 中验证");
        }
    }

    private static void verifyBackupFlags(int flags) {
        // W3C WebAuthn 7.1 step 17 / 7.2 step 18：BE 未置位时 BS 不得置位
        if ((flags & FLAG_BE) == 0 && (flags & FLAG_BS) != 0) {
            throw fail("备份状态标记非法（BS 置位但 BE 未置位）");
        }
    }

    private static void verifyRpIdHash(byte[] authData, String rpId) {
        byte[] expected = sha256(rpId.getBytes(StandardCharsets.UTF_8));
        if (authData.length < expected.length || !MessageDigest.isEqual(expected, Arrays.copyOf(authData, 32))) {
            throw fail("rpIdHash 不匹配");
        }
    }

    /**
     * 解析 authenticatorData 中 attestedCredentialData 的 COSE credentialPublicKey。
     */
    private static Map<Object, Object> parseCosePublicKey(byte[] authData, int offset) {
        if (offset >= authData.length) {
            throw fail("缺少凭证公钥（COSE credentialPublicKey）");
        }
        Object decoded = new CborReader(authData, offset).readItem();
        if (!(decoded instanceof Map<?, ?> rawMap)) {
            throw fail("凭证公钥不是 COSE_Key 格式");
        }
        Map<Object, Object> coseKey = new HashMap<>();
        for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
            if (!(entry.getKey() instanceof Long)) {
                throw fail("COSE_Key 标签格式非法");
            }
            coseKey.put(entry.getKey(), entry.getValue());
        }
        return coseKey;
    }

    /**
     * 校验客户端提交的 SPKI 公钥与 authenticatorData 内 COSE credentialPublicKey 一致。
     * <p>
     * W3C WebAuthn 7.1 step 20/27：credentialPublicKey 的 alg 必须属于请求的算法参数，
     * 且服务端应保存认证器数据中的公钥，而不是单独采信请求字段。
     */
    private static void verifyPublicKeyBinding(Map<Object, Object> coseKey, String publicKey, int algorithm) {
        long kty = requireCoseLong(coseKey, 1L);
        long coseAlg = requireCoseLong(coseKey, 3L);
        if (coseAlg != (long) algorithm) {
            throw fail("公钥算法与认证器数据不一致");
        }
        PublicKey parsedKey = parsePublicKey(publicKey, algorithm);
        if (algorithm == ALG_ES256) {
            if (kty != 2L) {
                throw fail("COSE 公钥类型与 ES256 不匹配");
            }
            long crv = requireCoseLong(coseKey, -1L);
            if (crv != 1L) {
                throw fail("COSE EC 公钥不是 P-256");
            }
            byte[] x = requireCoseBytes(coseKey, -2L, 32);
            byte[] y = requireCoseBytes(coseKey, -3L, 32);
            if (!(parsedKey instanceof ECPublicKey ecKey)) {
                throw fail("公钥类型与 ES256 不匹配");
            }
            ECPoint point = ecKey.getW();
            if (point == null || point.getAffineX() == null || point.getAffineY() == null
                    || !point.getAffineX().equals(new BigInteger(1, x))
                    || !point.getAffineY().equals(new BigInteger(1, y))) {
                throw fail("公钥与认证器数据中的 credentialPublicKey 不一致");
            }
        } else if (algorithm == ALG_RS256) {
            if (kty != 3L) {
                throw fail("COSE 公钥类型与 RS256 不匹配");
            }
            byte[] modulus = requireCoseBytes(coseKey, -1L, 512);
            byte[] exponent = requireCoseBytes(coseKey, -2L, 16);
            if (!(parsedKey instanceof RSAPublicKey rsaKey)) {
                throw fail("公钥类型与 RS256 不匹配");
            }
            if (!rsaKey.getModulus().equals(new BigInteger(1, modulus))
                    || !rsaKey.getPublicExponent().equals(new BigInteger(1, exponent))) {
                throw fail("公钥与认证器数据中的 credentialPublicKey 不一致");
            }
        } else {
            throw fail("不支持的公钥算法：" + algorithm);
        }
    }

    private static long requireCoseLong(Map<Object, Object> coseKey, long label) {
        Object value = coseKey.get(label);
        if (!(value instanceof Long longValue)) {
            throw fail("COSE 公钥缺少字段：" + label);
        }
        return longValue;
    }

    private static byte[] requireCoseBytes(Map<Object, Object> coseKey, long label, int maxLength) {
        Object value = coseKey.get(label);
        if (!(value instanceof byte[] bytes) || bytes.length == 0 || bytes.length > maxLength) {
            throw fail("COSE 公钥字段非法：" + label);
        }
        return bytes;
    }

    private static PublicKey parsePublicKey(String publicKey, int algorithm) {
        String keyAlgorithm = keyAlgorithmName(algorithm);
        byte[] spki = decodeBase64Url(publicKey, "publicKey 解码失败");
        try {
            PublicKey key = KeyFactory.getInstance(keyAlgorithm)
                    .generatePublic(new X509EncodedKeySpec(spki));
            if (algorithm == ALG_ES256) {
                if (!(key instanceof ECPublicKey ecKey)) {
                    throw fail("公钥类型与 ES256 不匹配");
                }
                if (ecKey.getParams() == null
                        || ecKey.getParams().getCurve().getField().getFieldSize() != 256
                        || ecKey.getParams().getOrder().bitLength() != 256) {
                    throw fail("EC 公钥不是 P-256");
                }
            } else if (key instanceof RSAPublicKey rsaKey) {
                if (rsaKey.getModulus().bitLength() < 2048) {
                    throw fail("RSA 公钥长度不足 2048 位");
                }
            } else {
                throw fail("公钥类型与 RS256 不匹配");
            }
            return key;
        } catch (VerificationException e) {
            throw e;
        } catch (Exception e) {
            throw fail("公钥解析失败");
        }
    }

    private static PublicKey parseStoredPublicKey(String publicKey, String algorithm) {
        if ("ES256".equals(algorithm)) {
            return parsePublicKey(publicKey, ALG_ES256);
        }
        if ("RS256".equals(algorithm)) {
            return parsePublicKey(publicKey, ALG_RS256);
        }
        throw fail("不支持的签名算法：" + algorithm);
    }

    private static String algorithmName(int algorithm) {
        return switch (algorithm) {
            case ALG_ES256 -> "ES256";
            case ALG_RS256 -> "RS256";
            default -> throw fail("不支持的公钥算法：" + algorithm);
        };
    }

    private static String keyAlgorithmName(int algorithm) {
        return switch (algorithm) {
            case ALG_ES256 -> "EC";
            case ALG_RS256 -> "RSA";
            default -> throw fail("不支持的公钥算法：" + algorithm);
        };
    }

    private static String signatureAlgorithm(String algorithm) {
        return switch (algorithm) {
            case "ES256" -> "SHA256withECDSA";
            case "RS256" -> "SHA256withRSA";
            default -> throw fail("不支持的签名算法：" + algorithm);
        };
    }

    private static long readUInt32(byte[] data, int offset) {
        return ((long) (data[offset] & 0xFF) << 24)
                | ((long) (data[offset + 1] & 0xFF) << 16)
                | ((long) (data[offset + 2] & 0xFF) << 8)
                | (data[offset + 3] & 0xFF);
    }

    /**
     * 解析 COSE_Key 所需的最小 CBOR 读取器（支持整数、字节串、文本串、数组、map、tag 与简单值）。
     * <p>
     * 不可信输入：所有长度/数量均检查边界，拒绝不定长编码、超深嵌套与超大数据。
     */
    private static final class CborReader {
        private final byte[] data;
        private int pos;

        private CborReader(byte[] data, int start) {
            this.data = data;
            this.pos = start;
        }

        private Object readItem() {
            return readItem(0);
        }

        private Object readItem(int depth) {
            if (depth > 16) {
                throw fail("CBOR 嵌套过深");
            }
            if (pos >= data.length) {
                throw fail("COSE 公钥数据截断");
            }
            int initial = data[pos++] & 0xFF;
            int major = initial >> 5;
            int additional = initial & 0x1F;
            if (major == 7) {
                return readSimple(additional);
            }
            long arg = readArgument(additional);
            return switch (major) {
                case 0 -> arg;
                case 1 -> -1L - arg;
                case 2 -> readBytes(arg);
                case 3 -> new String(readBytes(arg), StandardCharsets.UTF_8);
                case 4 -> readArray(arg, depth);
                case 5 -> readMap(arg, depth);
                case 6 -> readItem(depth + 1);
                default -> throw fail("CBOR 类型非法");
            };
        }

        private long readArgument(int additional) {
            if (additional < 24) {
                return additional;
            }
            return switch (additional) {
                case 24 -> readUnsigned(1);
                case 25 -> readUnsigned(2);
                case 26 -> readUnsigned(4);
                case 27 -> {
                    long value = readUnsigned(8);
                    if (value < 0) {
                        throw fail("CBOR 数值过大");
                    }
                    yield value;
                }
                default -> throw fail("不支持的 CBOR 编码");
            };
        }

        private long readUnsigned(int length) {
            if (pos + length > data.length) {
                throw fail("COSE 公钥数据截断");
            }
            long value = 0L;
            for (int i = 0; i < length; i++) {
                value = (value << 8) | (data[pos++] & 0xFFL);
            }
            return value;
        }

        private Object readSimple(int additional) {
            if (additional == 20) {
                return Boolean.FALSE;
            }
            if (additional == 21) {
                return Boolean.TRUE;
            }
            if (additional == 22 || additional == 23) {
                return null;
            }
            if (additional == 24) {
                if (pos + 1 > data.length) {
                    throw fail("COSE 公钥数据截断");
                }
                pos += 1;
                return null;
            }
            if (additional == 25 || additional == 26 || additional == 27) {
                int bytes = additional == 25 ? 2 : additional == 26 ? 4 : 8;
                if (pos + bytes > data.length) {
                    throw fail("COSE 公钥数据截断");
                }
                pos += bytes;
                return null;
            }
            if (additional < 20) {
                return null;
            }
            throw fail("不支持的 CBOR simple 值");
        }

        private byte[] readBytes(long length) {
            if (length < 0 || length > data.length - pos) {
                throw fail("COSE 公钥数据截断");
            }
            byte[] result = Arrays.copyOfRange(data, pos, pos + (int) length);
            pos += (int) length;
            return result;
        }

        private List<Object> readArray(long count, int depth) {
            if (count < 0 || count > 64) {
                throw fail("CBOR 数组过大");
            }
            List<Object> list = new ArrayList<>((int) count);
            for (long i = 0; i < count; i++) {
                list.add(readItem(depth + 1));
            }
            return list;
        }

        private Map<Object, Object> readMap(long count, int depth) {
            if (count < 0 || count > 64) {
                throw fail("CBOR map 过大");
            }
            Map<Object, Object> map = new HashMap<>();
            for (long i = 0; i < count; i++) {
                Object key = readItem(depth + 1);
                Object value = readItem(depth + 1);
                map.put(key, value);
            }
            return map;
        }
    }

    private static ClientData parseClientData(String clientDataJSON) {
        byte[] jsonBytes = decodeBase64Url(clientDataJSON, "clientDataJSON 解码失败");
        JSONObject obj;
        try {
            int offset = hasUtf8Bom(jsonBytes) ? 3 : 0;
            obj = JSON.parseObject(new String(jsonBytes, offset, jsonBytes.length - offset, StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw fail("clientDataJSON 解析失败");
        }
        if (obj == null) {
            throw fail("clientDataJSON 解析失败");
        }
        String type = obj.getString("type");
        String challenge = obj.getString("challenge");
        String origin = obj.getString("origin");
        String topOrigin = obj.getString("topOrigin");
        if (type == null || type.isBlank() || challenge == null || challenge.isBlank()
                || origin == null || origin.isBlank()) {
            throw fail("clientDataJSON 缺少必要字段");
        }
        Object crossOrigin = obj.get("crossOrigin");
        boolean cross = Boolean.TRUE.equals(crossOrigin) || "true".equalsIgnoreCase(String.valueOf(crossOrigin));
        return new ClientData(jsonBytes, type, challenge, origin, topOrigin, cross);
    }

    /**
     * W3C 7.1 step 5 note：UTF-8 解码需去除前导 BOM。
     */
    private static boolean hasUtf8Bom(byte[] bytes) {
        return bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xEF
                && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF;
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw fail(message);
        }
    }

    private static VerificationException fail(String message) {
        return new VerificationException(message);
    }

    private record ClientData(byte[] jsonBytes, String type, String challenge, String origin,
                              String topOrigin, boolean crossOrigin) {
    }
}
