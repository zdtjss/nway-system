package com.nway.system.jwt.web;

import com.nway.system.common.util.ClientIpResolver;
import com.nway.system.config.properties.JwtProperties;
import com.nway.system.jwt.JwkUtils;
import com.nway.system.jwt.JwtKeyMaterial;
import com.nway.system.jwt.JwtKeyProvider;
import com.nway.system.jwt.JwtKeyScope;
import com.nway.system.jwt.JwtKeySet;
import com.nway.system.jwt.JwtKeySource;
import com.nway.system.jwt.JwtKeyStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * JWKS：只下发 PREPARED/ACTIVE/PREVIOUS、ETag/304、Cache-Control 与 IP 限流。
 */
class JwksControllerTest {

    private JwtProperties properties;
    private JwksController controller;
    private String activeKid;
    private String retiredKid;

    @BeforeEach
    void setUp() {
        properties = new JwtProperties();
        properties.getJwks().setRateLimitPerMinute(600);

        List<JwtKeyMaterial> keys = new ArrayList<>();
        activeKid = addKey(keys, JwtKeyStatus.ACTIVE);
        addKey(keys, JwtKeyStatus.PREPARED);
        addKey(keys, JwtKeyStatus.PREVIOUS);
        retiredKid = addKey(keys, JwtKeyStatus.RETIRED);
        JwtKeyProvider provider = new JwtKeyProvider(List.of(source(new JwtKeySet(7, keys, List.of()))),
                properties);
        provider.initialize();

        Environment environment = mock(Environment.class);
        when(environment.getActiveProfiles()).thenReturn(new String[]{"test"});
        controller = new JwksController(provider, properties, new ClientIpResolver("", environment));
    }

    @Test
    @DisplayName("只返回 PREPARED/ACTIVE/PREVIOUS 公钥并带缓存头")
    void exposesOnlyVerificationKeys() {
        ResponseEntity<String> response = controller.userJwks(request("10.0.0.1"));

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).contains(activeKid).doesNotContain(retiredKid);
        assertThat(response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL))
                .contains("max-age=300").contains("public");
        assertThat(response.getHeaders().getETag()).isNotBlank();
    }

    @Test
    @DisplayName("If-None-Match 命中返回 304")
    void returnsNotModifiedForMatchingEtag() {
        ResponseEntity<String> first = controller.userJwks(request("10.0.0.2"));
        MockHttpServletRequest second = request("10.0.0.2");
        second.addHeader(HttpHeaders.IF_NONE_MATCH, first.getHeaders().getETag());

        ResponseEntity<String> response = controller.userJwks(second);

        assertThat(response.getStatusCode().value()).isEqualTo(304);
        assertThat(response.getBody()).isNull();
    }

    @Test
    @DisplayName("同一 IP 超过每分钟上限返回 429")
    void rateLimitsByIp() {
        properties.getJwks().setRateLimitPerMinute(1);

        assertThat(controller.userJwks(request("10.0.0.3")).getStatusCode().value()).isEqualTo(200);
        ResponseEntity<String> limited = controller.userJwks(request("10.0.0.3"));

        assertThat(limited.getStatusCode().value()).isEqualTo(429);
        assertThat(limited.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("60");
    }

    private static MockHttpServletRequest request(String ip) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", JwksController.USER_PATH);
        request.setRemoteAddr(ip);
        return request;
    }

    private static String addKey(List<JwtKeyMaterial> keys, JwtKeyStatus status) {
        JwkUtils.GeneratedKey generated = JwkUtils.generate("RS256");
        keys.add(new JwtKeyMaterial(generated.kid(), "RS256", status, generated.privateKey(),
                generated.publicKey(), generated.publicJwk(), Instant.now(), null, Instant.now()));
        return generated.kid();
    }

    private static JwtKeySource source(JwtKeySet keySet) {
        return new JwtKeySource() {
            @Override
            public String type() {
                return "db";
            }

            @Override
            public JwtKeySet load(JwtKeyScope scope) {
                return keySet;
            }

            @Override
            public boolean writable() {
                return true;
            }
        };
    }
}
