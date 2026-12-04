package com.nway.system.jwt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * JWK 生成/解析与签名往返测试。
 */
class JwkUtilsTest {

    @Test
    @DisplayName("RS256：生成 2048 位 RSA，JWK 可反解且能验签")
    void generatesAndParsesRsaKey() {
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");

        assertThat(generated.kid()).isNotBlank();
        assertThat(generated.publicJwk()).contains("\"kty\":\"RSA\"").contains("\"alg\":\"RS256\"");
        assertThat(JwkUtils.parsePublicKey(generated.publicJwk())).isEqualTo(generated.publicKey());

        String token = Jwts.builder().subject("E1001")
                .signWith(generated.privateKey(), Jwts.SIG.RS256).compact();
        String subject = Jwts.parser().verifyWith(generated.publicKey()).build()
                .parseSignedClaims(token).getPayload().getSubject();
        assertThat(subject).isEqualTo("E1001");
    }

    @Test
    @DisplayName("ES256：生成 P-256，JWK 可反解且能验签")
    void generatesAndParsesEcKey() {
        JwkUtils.GeneratedKey generated = JwkUtils.generate("ES256");

        assertThat(generated.publicJwk()).contains("\"kty\":\"EC\"").contains("\"crv\":\"P-256\"");
        String token = Jwts.builder().subject("E1002")
                .signWith(generated.privateKey(), Jwts.SIG.ES256).compact();
        String subject = Jwts.parser().verifyWith(JwkUtils.parsePublicKey(generated.publicJwk())).build()
                .parseSignedClaims(token).getPayload().getSubject();
        assertThat(subject).isEqualTo("E1002");
    }

    @Test
    @DisplayName("kid 由 RFC 7638 规范化 JSON 计算，同公钥稳定")
    void kidIsStableForSameKey() {
        JwkUtils.GeneratedKey first = JwkUtils.generate("RS256");
        java.security.interfaces.RSAPublicKey publicKey =
                (java.security.interfaces.RSAPublicKey) first.publicKey();
        String canonical = "{\"e\":\"" + base64(publicKey.getPublicExponent())
                + "\",\"kty\":\"RSA\",\"n\":\"" + base64(publicKey.getModulus()) + "\"}";
        assertThat(first.kid()).isEqualTo(JwkUtils.thumbprint(canonical));
    }

    @Test
    @DisplayName("ES256 坐标按 32 字节定长编码（高位为 0 时左补零）")
    void encodesEcCoordinatesWithFixedLength() throws Exception {
        String encoded = JwkUtils.base64UrlFixed(BigInteger.ONE, 32);
        assertThat(encoded).hasSize(43);
        assertThat(Base64.getUrlDecoder().decode(encoded)).hasSize(32);

        JwkUtils.GeneratedKey generated = JwkUtils.generate("ES256");
        JsonNode jwk = new ObjectMapper().readTree(generated.publicJwk());
        assertThat(Base64.getUrlDecoder().decode(jwk.path("x").asText())).hasSize(32);
        assertThat(Base64.getUrlDecoder().decode(jwk.path("y").asText())).hasSize(32);
    }

    private static String base64(java.math.BigInteger value) {
        byte[] bytes = value.toByteArray();
        int offset = bytes.length > 1 && bytes[0] == 0 ? 1 : 0;
        return java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(java.util.Arrays.copyOfRange(bytes, offset, bytes.length));
    }
}
