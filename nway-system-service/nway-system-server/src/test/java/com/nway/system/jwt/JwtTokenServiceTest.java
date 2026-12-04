package com.nway.system.jwt;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.JwtUtil;
import com.nway.system.config.properties.JwtProperties;
import io.jsonwebtoken.Claims;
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
 * Token 签发/验签：HS 迁移期、legacy HS384、RS256 与未知 kid。
 */
class JwtTokenServiceTest {

    private static final String SECRET = "nway-system-jwt-secret-key-2026-please-change-in-production";
    private static final String OPEN_SECRET = "nway-system-open-secret-key-2026-please-change-in-production";

    private JwtProperties properties;
    private JwtKeyProvider keyProvider;
    private JwtTokenService service;

    @BeforeEach
    void setUp() {
        properties = new JwtProperties();
        properties.setSecret(SECRET);
        properties.setOpenSecret(OPEN_SECRET);
        properties.setSigningAlg("HS256");
        properties.setLegacyHs256Enabled(true);
        properties.setLegacyHs256Secrets(List.of());
        keyProvider = mock(JwtKeyProvider.class);
        when(keyProvider.legacyHmacSecrets(JwtKeyScope.USER)).thenReturn(List.of(SECRET));
        when(keyProvider.legacyHmacSecrets(JwtKeyScope.OPEN)).thenReturn(List.of(OPEN_SECRET));
        service = new JwtTokenService(properties, keyProvider);
    }

    @Test
    @DisplayName("HS256 签发与验签：claims 契约不变")
    void signsAndParsesHs256UserToken() {
        String token = service.generateUserToken("E1001", "OA", "张三", "D01", false,
                List.of("r_user"), 60_000L, 2, 1, "sid-1", false);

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
    @DisplayName("legacy HS384 旧 Token 可验签；错误密钥拒绝")
    void verifiesLegacyHs384Token() {
        String legacy = JwtUtil.generateToken("E1002", "OA", false, List.of(), SECRET);
        assertThat(service.parseUserToken(legacy)).isNotNull();

        properties.setSecret("another-secret-key-with-enough-length-0123456789");
        when(keyProvider.legacyHmacSecrets(JwtKeyScope.USER))
                .thenReturn(List.of(properties.getSecret()));
        assertThat(service.parseUserToken(legacy)).isNull();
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
    @DisplayName("RS256：header 带 kid，按 kid 公钥验签；未知 kid 拒绝")
    void signsAndParsesRs256Token() {
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");
        JwtKeyMaterial material = new JwtKeyMaterial(generated.kid(), "RS256", JwtKeyStatus.ACTIVE,
                generated.privateKey(), generated.publicKey(), generated.publicJwk(),
                Instant.now(), null, Instant.now());
        properties.setSigningAlg("RS256");
        when(keyProvider.signingKey(JwtKeyScope.USER)).thenReturn(material);
        when(keyProvider.verificationKeys(JwtKeyScope.USER))
                .thenReturn(Map.of(generated.kid(), generated.publicKey()));

        String token = service.generateUserToken("E1004", "OA", null, null, false,
                List.of(), 60_000L, 0, 0, "sid-3", false);

        String header = new String(Base64.getUrlDecoder().decode(token.split("\\.")[0]),
                StandardCharsets.UTF_8);
        assertThat(header).contains("\"alg\":\"RS256\"").contains(generated.kid());
        Claims claims = service.parseUserToken(token);
        assertThat(claims).isNotNull();
        assertThat(claims.getSubject()).isEqualTo("E1004");

        when(keyProvider.verificationKeys(JwtKeyScope.USER)).thenReturn(Map.of());
        assertThat(service.parseUserToken(token)).isNull();
    }

    @Test
    @DisplayName("ACTIVE 私钥缺失时签发返回明确业务错误而非 NPE")
    void rejectsSigningWhenActivePrivateKeyMissing() {
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");
        JwtKeyMaterial activeWithoutPrivate = new JwtKeyMaterial(generated.kid(), "RS256",
                JwtKeyStatus.ACTIVE, null, generated.publicKey(), generated.publicJwk(),
                Instant.now(), null, Instant.now());
        properties.setSigningAlg("RS256");
        when(keyProvider.signingKey(JwtKeyScope.USER)).thenReturn(activeWithoutPrivate);

        assertThatThrownBy(() -> service.generateUserToken("E1006", "OA", null, null, false,
                List.of(), 60_000L, 0, 0, "sid-4", false))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("没有可用的 ACTIVE 签名密钥");
    }

    @Test
    @DisplayName("开放平台 Token 使用独立密钥并能识别 type=open")
    void signsAndParsesOpenToken() {
        String token = service.generateOpenAppToken("app-1", "OA", List.of("menu:read"), "ALL",
                List.of(), "E1005", 1, 0);

        Claims claims = service.parseOpenToken(token);
        assertThat(claims).isNotNull();
        assertThat(JwtUtil.isOpenToken(claims)).isTrue();
        assertThat(JwtUtil.getAppCode(claims)).isEqualTo("app-1");
        assertThat(service.parseUserToken(token)).isNull();
    }
}
