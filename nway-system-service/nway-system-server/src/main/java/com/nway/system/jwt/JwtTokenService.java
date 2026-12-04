package com.nway.system.jwt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.JwtUtil;
import com.nway.system.config.properties.JwtProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 用户/开放平台 Token 签发与验签。
 * <p>
 * 迁移期 {@code signing-alg=HS*} 使用 legacy HMAC 签发（不带 kid）；
 * 切换 {@code RS256/ES256} 后使用 ACTIVE 私钥签发并在 header 写入 kid。
 * 验签同时支持 legacy HMAC（HS256/384/512）与 JWKS 公钥（RS256/ES256）。
 * <p>
 * {@link JwtUtil} 保留给内部服务令牌与历史调用，新调用点统一走本服务。
 *
 * @author nway
 */
@Slf4j
@Service
public class JwtTokenService {

    private static final long CLOCK_SKEW_SECONDS = 60L;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final JwtProperties jwtProperties;
    private final JwtKeyProvider keyProvider;
    private final JwtKeyVersionPublisher versionPublisher;

    public JwtTokenService(JwtProperties jwtProperties, JwtKeyProvider keyProvider) {
        this(jwtProperties, keyProvider, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public JwtTokenService(JwtProperties jwtProperties, JwtKeyProvider keyProvider,
                           JwtKeyVersionPublisher versionPublisher) {
        this.jwtProperties = jwtProperties;
        this.keyProvider = keyProvider;
        this.versionPublisher = versionPublisher;
    }

    /**
     * 签发用户 JWT（参数与 {@link JwtUtil#generateToken} 完整版一致）。
     */
    public String generateUserToken(String employeeId, String tenantCode, String realName, String deptCode,
                                    boolean superAdmin, List<String> roles, long expireMillis,
                                    int tokenVersion, int refreshCount, String sessionId,
                                    boolean pwdResetRequired) {
        SigningMaterial signing = signingMaterial(JwtKeyScope.USER);
        Date now = new Date();
        Date expiration = new Date(now.getTime() + expireMillis);
        JwtBuilder builder = Jwts.builder()
                .issuer(JwtUtil.ISSUER)
                .audience().add(JwtUtil.AUDIENCE).and()
                .id(UUID.randomUUID().toString())
                .subject(employeeId)
                .claim("tenantCode", tenantCode)
                .claim("superAdmin", superAdmin)
                .claim("roles", roles)
                .claim("ver", tokenVersion)
                .claim("rc", refreshCount)
                .claim("sid", sessionId)
                .claim("pr", pwdResetRequired)
                .issuedAt(now)
                .expiration(expiration);
        if (StringUtils.isNotBlank(realName)) {
            builder.claim("name", realName);
        }
        if (StringUtils.isNotBlank(deptCode)) {
            builder.claim("deptCode", deptCode);
        }
        sign(builder, signing);
        return builder.compact();
    }

    /**
     * 签发开放平台应用 Token（参数与 {@link JwtUtil#generateOpenAppToken} 完整版一致）。
     */
    public String generateOpenAppToken(String appCode, String tenantCode, List<String> grantedScopes,
                                       String dataScopeType, List<String> dataScopeDeptIds,
                                       String employeeId, int secretVersion, int userTokenVersion) {
        SigningMaterial signing = signingMaterial(JwtKeyScope.OPEN);
        Date now = new Date();
        Date expiration = new Date(now.getTime() + JwtUtil.OPEN_APP_EXPIRE_MILLIS);
        JwtBuilder builder = Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(appCode)
                .claim("type", "open")
                .claim("tenantCode", tenantCode)
                .claim("grantedScopes", grantedScopes)
                .claim("dataScopeType", dataScopeType)
                .claim("sv", secretVersion)
                .claim("uv", userTokenVersion)
                .issuedAt(now)
                .expiration(expiration);
        if (dataScopeDeptIds != null && !dataScopeDeptIds.isEmpty()) {
            builder.claim("dataScopeDeptIds", dataScopeDeptIds);
        }
        if (StringUtils.isNotBlank(employeeId)) {
            builder.claim("employeeId", employeeId);
        }
        sign(builder, signing);
        return builder.compact();
    }

    /**
     * 解析用户 Token：验签 + 过期/时钟偏移校验；失败返回 null。
     */
    public Claims parseUserToken(String token) {
        return parse(token, JwtKeyScope.USER, false);
    }

    /**
     * 解析用户 Token（允许过期，用于续期场景）。
     */
    public Claims parseUserTokenAllowExpired(String token) {
        return parse(token, JwtKeyScope.USER, true);
    }

    /**
     * 解析开放平台 Token。
     */
    public Claims parseOpenToken(String token) {
        return parse(token, JwtKeyScope.OPEN, false);
    }

    private Claims parse(String token, JwtKeyScope scope, boolean allowExpired) {
        if (StringUtils.isBlank(token)) {
            return null;
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return null;
        }
        JsonNode header = readHeader(parts[0]);
        if (header == null) {
            return null;
        }
        String alg = header.path("alg").asText();
        String kid = header.path("kid").asText(null);
        if (alg.startsWith("HS")) {
            if (!jwtProperties.isLegacyHs256Enabled() && !jwtProperties.getSigningAlg().startsWith("HS")) {
                log.debug("legacy HMAC 已关闭，拒绝 {} Token", alg);
                return null;
            }
            java.util.List<String> legacySecrets = keyProvider.legacyHmacSecrets(scope);
            for (String secret : legacySecrets == null ? java.util.List.<String>of() : legacySecrets) {
                Claims claims = tryParseWithSecret(token, hmacKey(secret, alg), allowExpired);
                if (claims != null) {
                    return claims;
                }
            }            return null;
        }
        if ("RS256".equals(alg) || "ES256".equals(alg)) {
            if (StringUtils.isBlank(kid)) {
                log.warn("非对称 Token 缺少 kid，已拒绝");
                return null;
            }
            Map<String, PublicKey> keys = keyProvider.verificationKeys(scope);
            PublicKey publicKey = keys.get(kid);
            if (publicKey == null) {
                keyProvider.reloadForUnknownKid();
                publicKey = keyProvider.verificationKeys(scope).get(kid);
            }
            if (publicKey == null) {
                log.warn("未知 kid，验签失败 scope={} kid={}", scope, kid);
                return null;
            }
            return tryParseWithKey(token, publicKey, allowExpired);
        }
        log.debug("不支持的 JWT 算法：{}", alg);
        return null;
    }

    private Claims tryParseWithSecret(String token, SecretKey key, boolean allowExpired) {
        try {
            return Jwts.parser()
                    .verifyWith(key)
                    .clockSkewSeconds(CLOCK_SKEW_SECONDS)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
        } catch (ExpiredJwtException e) {
            return allowExpired ? e.getClaims() : null;
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }

    private Claims tryParseWithKey(String token, PublicKey key, boolean allowExpired) {
        try {
            return Jwts.parser()
                    .verifyWith(key)
                    .clockSkewSeconds(CLOCK_SKEW_SECONDS)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
        } catch (ExpiredJwtException e) {
            return allowExpired ? e.getClaims() : null;
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }

    private SigningMaterial signingMaterial(JwtKeyScope scope) {
        String alg = jwtProperties.getSigningAlg();
        if (alg.startsWith("HS")) {
            String secret = scope == JwtKeyScope.OPEN
                    ? jwtProperties.getEffectiveOpenSecret() : jwtProperties.getSecret();
            if (StringUtils.isBlank(secret) || secret.length() < 32) {
                throw new NwaySystemException("JWT HMAC 密钥未配置或长度不足 32 字符，禁止签发");
            }
            return new SigningMaterial(null, alg, null, hmacKey(secret, alg));
        }
        // 签发前比对 Redis 版本键：其它实例已轮换时先有限等待重载，缩短旧密钥签发窗口
        ensureKeyFresh(scope);
        JwtKeyMaterial active = keyProvider.signingKey(scope);
        if (active == null || active.privateKey() == null) {
            throw new NwaySystemException("JWT 没有可用的 ACTIVE 签名密钥，禁止签发 scope=" + scope);
        }
        return new SigningMaterial(active.kid(), active.alg(), active.privateKey(), null);
    }

    private static void sign(JwtBuilder builder, SigningMaterial material) {
        if (material.kid() != null) {
            builder.header().keyId(material.kid()).and();
        }
        switch (material.alg()) {
            case "HS256" -> builder.signWith(material.secretKey(), Jwts.SIG.HS256);
            case "HS384" -> builder.signWith(material.secretKey(), Jwts.SIG.HS384);
            case "HS512" -> builder.signWith(material.secretKey(), Jwts.SIG.HS512);
            case "RS256" -> builder.signWith(material.privateKey(), Jwts.SIG.RS256);
            case "ES256" -> builder.signWith(material.privateKey(), Jwts.SIG.ES256);
            default -> throw new NwaySystemException("不支持的 JWT 签名算法：" + material.alg());
        }
    }

    /**
     * 签发前比对 Redis 版本键；本地落后时最多等待约 300ms 触发重载。
     * Redis 不可用或本地已最新时不做额外操作。
     */
    private void ensureKeyFresh(JwtKeyScope scope) {
        if (versionPublisher == null) {
            return;
        }
        Long remote = versionPublisher.currentVersion(scope);
        if (remote == null || remote <= keyProvider.version(scope)) {
            return;
        }
        for (int attempt = 0; attempt < 3 && keyProvider.version(scope) < remote; attempt++) {
            try {
                Thread.sleep(50L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            keyProvider.reload();
        }
        if (keyProvider.version(scope) < remote) {
            log.warn("JWT 密钥版本仍落后于 Redis scope={} local={} remote={}，本次使用本地快照签发",
                    scope, keyProvider.version(scope), remote);
        }
    }

    private static SecretKey hmacKey(String secret, String alg) {
        String macAlg = "HmacSHA" + alg.substring(2);
        return new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), macAlg);
    }

    private static JsonNode readHeader(String encoded) {
        try {
            byte[] json = Base64.getUrlDecoder().decode(encoded);
            return MAPPER.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 签发密钥材料：HMAC 时 kid 为空，非对称时 kid 非空。
     */
    private record SigningMaterial(String kid, String alg, PrivateKey privateKey, SecretKey secretKey) {
    }
}
