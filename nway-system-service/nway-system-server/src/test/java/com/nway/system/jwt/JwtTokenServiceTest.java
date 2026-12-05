package com.nway.system.jwt;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.JwtUtil;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Token 签发/验签：RS256、ES256、未知 kid 与 HMAC 拒绝。
 */
class JwtTokenServiceTest {

    private JwtKeyProvider keyProvider;
    private JwtTokenService service;
    private JwkUtils.GeneratedKey userKey;
    private JwkUtils.GeneratedKey openKey;

    @BeforeEach
    void setUp() {
        userKey = JwkUtils.generate("RS256");
        openKey = JwkUtils.generate("RS256");
        keyProvider = mock(JwtKeyProvider.class);
        when(keyProvider.signingKey(JwtKeyScope.USER)).thenReturn(material(userKey, "RS256"));
        when(keyProvider.signingKey(JwtKeyScope.OPEN)).thenReturn(material(openKey, "RS256"));
        when(keyProvider.verificationKeys(JwtKeyScope.USER))
                .thenReturn(Map.of(userKey.kid(), userKey.publicKey()));
        when(keyProvider.verificationKeys(JwtKeyScope.OPEN))
                .thenReturn(Map.of(openKey.kid(), openKey.publicKey()));
        service = new JwtTokenService(keyProvider);
    }

    @Test
    @DisplayName("RS256 签发与验签：claims 契约不变且 header 带 kid")
    void signsAndParsesRs256UserToken() {
        String token = service.generateUserToken("E1001", "OA", "张三", "D01", false,
                List.of("r_user"), 60_000L, 2, 1, "sid-1", false);

        String header = new String(Base64.getUrlDecoder().decode(token.split("\\.")[0]),
                StandardCharsets.UTF_8);
        assertThat(header).contains("\"alg\":\"RS256\"").contains(userKey.kid());

        Claims claims = service.parseUserToken(token);
        assertThat(claims).isNotNull();
        assertThat(claims.getIssuer()).isEqualTo(JwtUtil.ISSUER);
        assertThat(claims.getSubject()).isEqualTo("E1001");
        assertThat(JwtUtil.getTenantCode(claims)).isEqualTo("OA");
        assertThat(JwtUtil.getName(claims)).isEqualTo("张三");
        assertThat(JwtUtil.getDeptCode(claims)).isEqualTo("D01");
        assertThat(JwtUtil.getTokenVersion(claims)).isEqualTo(2);
        assertThat(JwtUtil.getRefreshCount(claims)).isEqualTo(1);
        assertThat(JwtUtil.getSessionId(claims)).isEqualTo("sid-1");
        assertThat(JwtUtil.getRoles(claims)).containsExactly("r_user");
        assertThat(JwtUtil.isOpenToken(claims)).isFalse();
    }

    @Test
    @DisplayName("ES256 签发与验签")
    void signsAndParsesEs256UserToken() {
        JwkUtils.GeneratedKey esKey = JwkUtils.generate("ES256");
        when(keyProvider.signingKey(JwtKeyScope.USER)).thenReturn(material(esKey, "ES256"));
        when(keyProvider.verificationKeys(JwtKeyScope.USER))
                .thenReturn(Map.of(esKey.kid(), esKey.publicKey()));

        String token = service.generateUserToken("E1007", "OA", null, null, false,
                List.of(), 60_000L, 0, 0, "sid-5", false);

        Claims claims = service.parseUserToken(token);
        assertThat(claims).isNotNull();
        assertThat(claims.getSubject()).isEqualTo("E1007");
    }

    @Test
    @DisplayName("HMAC Token 一律拒绝")
    void rejectsHmacToken() {
        String hsToken = Jwts.builder()
                .subject("E1002")
                .signWith(Keys.hmacShaKeyFor(
                        "legacy-secret-key-with-enough-length-0123456789".getBytes(StandardCharsets.UTF_8)))
                .compact();

        assertThat(service.parseUserToken(hsToken)).isNull();
    }

    @Test
    @DisplayName("过期 Token：默认拒绝，allowExpired 可解析")
    void handlesExpiredToken() {
        String token = service.generateUserToken("E1003", "OA", null, null, false,
                List.of(), -120_000L, 0, 0, "sid-2", false);

        assertThat(service.parseUserToken(token)).isNull();
        Claims claims = service.parseUserTokenAllowExpired(token);
        assertThat(claims).isNotNull();
        assertThat(claims.getSubject()).isEqualTo("E1003");
    }

    @Test
    @DisplayName("未知 kid 拒绝")
    void rejectsUnknownKid() {
        String token = service.generateUserToken("E1004", "OA", null, null, false,
                List.of(), 60_000L, 0, 0, "sid-3", false);

        when(keyProvider.verificationKeys(JwtKeyScope.USER)).thenReturn(Map.of());
        assertThat(service.parseUserToken(token)).isNull();
    }

    @Test
    @DisplayName("ACTIVE 私钥缺失时签发返回明确业务错误而非 NPE")
    void rejectsSigningWhenActivePrivateKeyMissing() {
        JwtKeyMaterial activeWithoutPrivate = new JwtKeyMaterial(userKey.kid(), "RS256",
                JwtKeyStatus.ACTIVE, null, userKey.publicKey(), userKey.publicJwk(),
                Instant.now(), null, Instant.now());
        when(keyProvider.signingKey(JwtKeyScope.USER)).thenReturn(activeWithoutPrivate);

        assertThatThrownBy(() -> service.generateUserToken("E1006", "OA", null, null, false,
                List.of(), 60_000L, 0, 0, "sid-4", false))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("没有可用的 ACTIVE 签名密钥");
    }

    @Test
    @DisplayName("开放平台 Token 使用 OPEN 密钥并能识别 type=open")
    void signsAndParsesOpenToken() {
        String token = service.generateOpenAppToken("app-1", "OA", List.of("menu:read"), "ALL",
                List.of(), "E1005", 1, 0);

        Claims claims = service.parseOpenToken(token);
        assertThat(claims).isNotNull();
        assertThat(JwtUtil.isOpenToken(claims)).isTrue();
        assertThat(JwtUtil.getAppCode(claims)).isEqualTo("app-1");
        assertThat(service.parseUserToken(token)).isNull();
    }

    private static JwtKeyMaterial material(JwkUtils.GeneratedKey generated, String alg) {
        return new JwtKeyMaterial(generated.kid(), alg, JwtKeyStatus.ACTIVE,
                generated.privateKey(), generated.publicKey(), generated.publicJwk(),
                Instant.now(), null, Instant.now());
    }
}
