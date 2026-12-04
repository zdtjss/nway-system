package com.nway.system.jwt.web;

import com.nway.system.common.security.PublicApi;
import com.nway.system.common.util.ClientIpResolver;
import com.nway.system.config.properties.JwtProperties;
import com.nway.system.jwt.JwtKeyMaterial;
import com.nway.system.jwt.JwtKeyProvider;
import com.nway.system.jwt.JwtKeyScope;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * JWKS 公钥分发端点。
 * <p>
 * 只返回 PREPARED / ACTIVE / PREVIOUS 公钥，不含私钥；匿名访问，带 Cache-Control 与 ETag。
 *
 * @author nway
 */
@PublicApi
@RestController
public class JwksController {

    public static final String USER_PATH = "/.well-known/jwks.json";
    public static final String OPEN_PATH = "/.well-known/jwks-open.json";

    private final JwtKeyProvider keyProvider;
    private final JwtProperties jwtProperties;
    private final ClientIpResolver clientIpResolver;

    /** 按 IP 的分钟级固定窗口计数，防止公钥枚举与滥用 */
    private final Map<String, long[]> windows = new ConcurrentHashMap<>();

    public JwksController(JwtKeyProvider keyProvider, JwtProperties jwtProperties,
                          ClientIpResolver clientIpResolver) {
        this.keyProvider = keyProvider;
        this.jwtProperties = jwtProperties;
        this.clientIpResolver = clientIpResolver;
    }

    @GetMapping(USER_PATH)
    public ResponseEntity<String> userJwks(HttpServletRequest request) {
        return jwks(JwtKeyScope.USER, request);
    }

    @GetMapping(OPEN_PATH)
    public ResponseEntity<String> openJwks(HttpServletRequest request) {
        return jwks(JwtKeyScope.OPEN, request);
    }

    private ResponseEntity<String> jwks(JwtKeyScope scope, HttpServletRequest request) {
        if (!allow(request)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, "60")
                    .build();
        }
        List<JwtKeyMaterial> keys = keyProvider.keySet(scope).jwksKeys();
        String body = "{\"keys\":[" + keys.stream()
                .map(JwtKeyMaterial::publicJwk)
                .filter(jwk -> jwk != null && !jwk.isBlank())
                .collect(Collectors.joining(",")) + "]}";
        String etag = "\"" + sha256Hex(body) + "\"";
        if (etag.equals(request.getHeader(HttpHeaders.IF_NONE_MATCH))) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                    .eTag(etag)
                    .cacheControl(cacheControl())
                    .build();
        }
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .eTag(etag)
                .cacheControl(cacheControl())
                .body(body);
    }

    private CacheControl cacheControl() {
        return CacheControl.maxAge(Duration.ofSeconds(jwtProperties.getJwksCacheSeconds())).cachePublic();
    }

    /**
     * IP 级分钟窗口限流；{@code rate-limit-per-minute<=0} 表示不限。
     */
    private boolean allow(HttpServletRequest request) {
        int limit = jwtProperties.getJwksRateLimitPerMinute();
        if (limit <= 0) {
            return true;
        }
        String ip = resolveIp(request);
        long minute = System.currentTimeMillis() / 60_000L;
        long[] window = windows.compute(ip, (key, value) ->
                value == null || value[0] != minute ? new long[]{minute, 1} : new long[]{minute, value[1] + 1});
        if (windows.size() > 10_000) {
            windows.entrySet().removeIf(entry -> entry.getValue()[0] != minute);
        }
        return window[1] <= limit;
    }

    private String resolveIp(HttpServletRequest request) {
        try {
            String ip = clientIpResolver.resolve(request);
            return ip == null || ip.isBlank() ? request.getRemoteAddr() : ip;
        } catch (Exception e) {
            return request.getRemoteAddr();
        }
    }

    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("JWKS ETag 计算失败", e);
        }
    }
}
