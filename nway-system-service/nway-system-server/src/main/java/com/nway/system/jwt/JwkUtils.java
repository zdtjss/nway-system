package com.nway.system.jwt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * JWK 生成、解析与 RFC 7638 thumbprint 工具。
 * <p>
 * 仅处理签名公钥（RSA / EC P-256）；私钥只做 PKCS#8 编解码，不进入 JWK。
 *
 * @author nway
 */
public final class JwkUtils {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String KTY_RSA = "RSA";
    private static final String KTY_EC = "EC";
    private static final String CURVE_P256 = "P-256";
    /** P-256 坐标定长 32 字节（RFC 7518 §6.2.1.2） */
    private static final int P256_COORDINATE_BYTES = 32;

    private JwkUtils() {
    }

    /**
     * 生成的密钥对与公钥 JWK。
     */
    public record GeneratedKey(String kid, String alg, PrivateKey privateKey, PublicKey publicKey,
                               String publicJwk) {
    }

    /**
     * 生成非对称签名密钥对。
     *
     * @param alg RS256（RSA 2048）或 ES256（P-256）
     */
    public static GeneratedKey generate(String alg) {
        try {
            if ("RS256".equals(alg)) {
                KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
                generator.initialize(2048);
                KeyPair pair = generator.generateKeyPair();
                RSAPublicKey publicKey = (RSAPublicKey) pair.getPublic();
                String kid = thumbprint(canonicalRsa(publicKey));
                return new GeneratedKey(kid, alg, pair.getPrivate(), publicKey,
                        toJson(rsaJwk(kid, alg, publicKey)));
            }
            if ("ES256".equals(alg)) {
                KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
                generator.initialize(new ECGenParameterSpec("secp256r1"));
                KeyPair pair = generator.generateKeyPair();
                ECPublicKey publicKey = (ECPublicKey) pair.getPublic();
                String kid = thumbprint(canonicalEc(publicKey));
                return new GeneratedKey(kid, alg, pair.getPrivate(), publicKey,
                        toJson(ecJwk(kid, alg, publicKey)));
            }
            throw new IllegalArgumentException("不支持的非对称签名算法：" + alg);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("生成 JWT 密钥对失败：" + e.getMessage(), e);
        }
    }

    /**
     * 解析公钥 JWK JSON。
     */
    public static PublicKey parsePublicKey(String publicJwk) {
        try {
            JsonNode node = MAPPER.readTree(publicJwk);
            String kty = node.path("kty").asText();
            if (KTY_RSA.equals(kty)) {
                RSAPublicKeySpec spec = new RSAPublicKeySpec(
                        decodeBigInt(node.path("n").asText()), decodeBigInt(node.path("e").asText()));
                return KeyFactory.getInstance("RSA").generatePublic(spec);
            }
            if (KTY_EC.equals(kty)) {
                String curve = node.path("crv").asText();
                if (!CURVE_P256.equals(curve)) {
                    throw new IllegalArgumentException("仅支持 P-256 曲线：" + curve);
                }
                ECPoint point = new ECPoint(
                        decodeBigInt(node.path("x").asText()), decodeBigInt(node.path("y").asText()));
                return KeyFactory.getInstance("EC")
                        .generatePublic(new ECPublicKeySpec(point, p256Parameters()));
            }
            throw new IllegalArgumentException("不支持的 JWK kty：" + kty);
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("解析 JWT 公钥失败：" + e.getMessage(), e);
        } catch (Exception e) {
            throw new IllegalArgumentException("解析 JWT 公钥失败：" + e.getMessage(), e);
        }
    }

    /**
     * 解析 PKCS#8 私钥。
     */
    public static PrivateKey parsePrivateKey(String alg, byte[] pkcs8) {
        try {
            String algorithm = alg != null && alg.startsWith("RS") ? "RSA" : "EC";
            return KeyFactory.getInstance(algorithm).generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("解析 JWT 私钥失败：" + e.getMessage(), e);
        }
    }

    /** RFC 7638：对公钥必需成员的规范化 JSON 做 SHA-256 后 Base64URL。 */
    public static String thumbprint(String canonicalJson) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonicalJson.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("计算 JWK thumbprint 失败", e);
        }
    }

    /**
     * 按公钥类型计算 RFC 7638 thumbprint（kid 缺省时使用）。
     */
    public static String thumbprint(PublicKey publicKey) {
        if (publicKey instanceof RSAPublicKey rsa) {
            return thumbprint(canonicalRsa(rsa));
        }
        if (publicKey instanceof ECPublicKey ec) {
            return thumbprint(canonicalEc(ec));
        }
        throw new IllegalArgumentException("不支持的公钥类型：" + publicKey.getAlgorithm());
    }

    private static String canonicalRsa(RSAPublicKey publicKey) {
        return "{\"e\":\"" + base64Url(publicKey.getPublicExponent())
                + "\",\"kty\":\"RSA\",\"n\":\"" + base64Url(publicKey.getModulus()) + "\"}";
    }

    private static String canonicalEc(ECPublicKey publicKey) {
        return "{\"crv\":\"" + CURVE_P256 + "\",\"kty\":\"EC\",\"x\":\""
                + ecBase64Url(publicKey.getW().getAffineX()) + "\",\"y\":\""
                + ecBase64Url(publicKey.getW().getAffineY()) + "\"}";
    }

    private static Map<String, Object> rsaJwk(String kid, String alg, RSAPublicKey publicKey) {
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("kty", KTY_RSA);
        jwk.put("use", "sig");
        jwk.put("alg", alg);
        jwk.put("kid", kid);
        jwk.put("n", base64Url(publicKey.getModulus()));
        jwk.put("e", base64Url(publicKey.getPublicExponent()));
        return jwk;
    }

    private static Map<String, Object> ecJwk(String kid, String alg, ECPublicKey publicKey) {
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("kty", KTY_EC);
        jwk.put("use", "sig");
        jwk.put("alg", alg);
        jwk.put("kid", kid);
        jwk.put("crv", CURVE_P256);
        jwk.put("x", ecBase64Url(publicKey.getW().getAffineX()));
        jwk.put("y", ecBase64Url(publicKey.getW().getAffineY()));
        return jwk;
    }

    /**
     * 最短无符号大端编码；用于 RSA 的 {@code n/e}。
     */
    private static String base64Url(BigInteger value) {
        byte[] bytes = value.toByteArray();
        int offset = bytes.length > 1 && bytes[0] == 0 ? 1 : 0;
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(Arrays.copyOfRange(bytes, offset, bytes.length));
    }

    /**
     * 定长左补零编码；EC P-256 坐标必须为 32 字节，符合 RFC 7518。
     */
    static String base64UrlFixed(BigInteger value, int length) {
        byte[] bytes = value.toByteArray();
        int offset = bytes.length > 1 && bytes[0] == 0 ? 1 : 0;
        byte[] raw = Arrays.copyOfRange(bytes, offset, bytes.length);
        if (raw.length > length) {
            throw new IllegalArgumentException("JWK 坐标超出曲线长度：" + raw.length + " > " + length);
        }
        byte[] fixed = new byte[length];
        System.arraycopy(raw, 0, fixed, length - raw.length, raw.length);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(fixed);
    }

    private static String ecBase64Url(BigInteger coordinate) {
        return base64UrlFixed(coordinate, P256_COORDINATE_BYTES);
    }

    private static BigInteger decodeBigInt(String value) {
        return new BigInteger(1, Base64.getUrlDecoder().decode(value));
    }

    private static String toJson(Map<String, Object> value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("序列化 JWK 失败", e);
        }
    }

    private static ECParameterSpec p256Parameters() throws GeneralSecurityException {
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        return parameters.getParameterSpec(ECParameterSpec.class);
    }
}
