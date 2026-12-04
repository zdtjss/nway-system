package com.nway.system.jwt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * {@code nway.jwt.key-set} JSON 解析（env / apollo / nacos 密钥源共用）。
 * <p>
 * 格式见 {@link EnvJwtKeySource}；这里只做解析，不做可用性判断。
 *
 * @author nway
 */
final class JwtKeySetJsonLoader {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JwtKeySetJsonLoader() {
    }

    static JwtKeySet load(String json, JwtKeyScope scope) {
        if (json == null || json.isBlank()) {
            return JwtKeySet.empty(List.of());
        }
        try {
            JsonNode root = MAPPER.readTree(json);
            long version = root.path("version").asLong(0);
            List<JwtKeyMaterial> keys = new ArrayList<>();
            for (JsonNode node : root.path("keys")) {
                String scopeValue = node.path("scope").asText(JwtKeyScope.USER.name());
                if (!scope.name().equalsIgnoreCase(scopeValue)) {
                    continue;
                }
                keys.add(toMaterial(node));
            }
            return new JwtKeySet(version, List.copyOf(keys), List.of());
        } catch (Exception e) {
            throw new IllegalStateException("nway.jwt.key-set 解析失败：" + e.getMessage(), e);
        }
    }

    private static JwtKeyMaterial toMaterial(JsonNode node) throws Exception {
        String alg = node.path("alg").asText("RS256").toUpperCase();
        if (!"RS256".equals(alg) && !"ES256".equals(alg)) {
            throw new IllegalArgumentException("key-set 仅支持 RS256/ES256：" + alg);
        }
        JsonNode jwkNode = node.path("publicKeyJwk");
        String jwk = jwkNode.isTextual() ? jwkNode.asText() : MAPPER.writeValueAsString(jwkNode);
        PublicKey publicKey = JwkUtils.parsePublicKey(jwk);
        String kid = node.path("kid").asText("");
        if (kid.isBlank()) {
            kid = JwkUtils.thumbprint(publicKey);
        }
        JwtKeyStatus status = JwtKeyStatus.valueOf(
                node.path("status").asText(JwtKeyStatus.ACTIVE.name()).toUpperCase());
        String privateKeyText = node.path("privateKey").asText("");
        java.security.PrivateKey privateKey = privateKeyText.isBlank() ? null
                : JwkUtils.parsePrivateKey(alg, Base64.getDecoder().decode(privateKeyText));
        return new JwtKeyMaterial(kid, alg, status, privateKey, publicKey, jwk,
                null, null, null);
    }
}
