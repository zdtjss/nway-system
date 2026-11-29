package com.nway.system.common.util;

import jakarta.servlet.http.HttpServletRequest;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;

/**
 * 客户端真实 IP 解析（可信代理白名单）。
 * <p>
 * 仅当请求的直连来源（remoteAddr）命中可信代理列表时，才采信 {@code X-Forwarded-For} /
 * {@code X-Real-IP}；否则一律使用 {@code remoteAddr}，避免客户端伪造请求头绕过
 * IP 白名单与登录风控的 IP 统计。
 * <p>
 * 默认可信代理只包含回环（{@code 127.0.0.0/8}、{@code ::1}）。K8s Ingress / nginx 场景必须通过
 * {@code nway.security.trusted-proxies} 配置真实入口地址或精确网段，<b>禁止直接填整个私网段</b>。
 * XFF 从右向左解析：跳过可信代理，返回第一个不可信地址（最左侧的值可能是客户端预置的伪造 IP）。
 *
 * @author nway
 */
@Component
public class ClientIpResolver {

    private static final Logger log = LoggerFactory.getLogger(ClientIpResolver.class);

    /** 默认可信代理：仅回环 */
    private static final List<String> DEFAULT_TRUSTED_PROXIES = List.of("127.0.0.0/8", "::1");

    /** 允许使用宽网段可信代理的开发/测试 profile */
    private static final Set<String> DEV_PROFILES = Set.of("local", "dev", "test");

    private final List<String> trustedProxies;

    public ClientIpResolver(@Value("${nway.security.trusted-proxies:}") String configured,
                            Environment environment) {
        this.trustedProxies = StringUtils.isBlank(configured)
                ? DEFAULT_TRUSTED_PROXIES
                : Arrays.stream(configured.split(","))
                        .map(String::trim)
                        .filter(StringUtils::isNotBlank)
                        .toList();
        boolean devProfile = Arrays.stream(environment.getActiveProfiles()).anyMatch(DEV_PROFILES::contains);
        List<String> tooWide = trustedProxies.stream().filter(ClientIpResolver::isTooWide).toList();
        if (!tooWide.isEmpty()) {
            String message = "可信代理配置过宽（" + tooWide + "）：请填写真实入口代理的地址或精确网段，"
                    + "禁止填整个私网段/0 段，否则客户端可伪造 X-Forwarded-For";
            if (devProfile) {
                log.warn("【安全提醒】{}（开发/测试环境放行）", message);
            } else {
                throw new IllegalStateException(message);
            }
        }
    }

    /**
     * 解析客户端 IP。
     *
     * @param request 当前请求
     * @return 客户端 IP；无法解析时返回 "unknown"
     */
    public String resolve(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String remoteAddr = request.getRemoteAddr();
        if (!isTrustedProxy(remoteAddr)) {
            // 直连方不可信：忽略可伪造的代理头
            return StringUtils.isNotBlank(remoteAddr) ? remoteAddr : "unknown";
        }
        LinkedList<String> chain = new LinkedList<>();
        String xff = request.getHeader("X-Forwarded-For");
        if (StringUtils.isNotBlank(xff)) {
            for (String part : xff.split(",")) {
                String ip = part.trim();
                if (StringUtils.isNotBlank(ip) && !"unknown".equalsIgnoreCase(ip)) {
                    chain.add(ip);
                }
            }
        } else {
            String realIp = request.getHeader("X-Real-IP");
            if (StringUtils.isNotBlank(realIp) && !"unknown".equalsIgnoreCase(realIp)) {
                chain.add(realIp.trim());
            }
        }
        if (StringUtils.isNotBlank(remoteAddr)) {
            chain.add(remoteAddr);
        }
        if (chain.isEmpty()) {
            return "unknown";
        }
        // 从右向左：跳过可信代理，第一个不可信地址即真实客户端
        for (int i = chain.size() - 1; i >= 0; i--) {
            if (!isTrustedProxy(chain.get(i))) {
                return chain.get(i);
            }
        }
        return chain.getFirst();
    }

    private boolean isTrustedProxy(String ip) {
        if (StringUtils.isBlank(ip)) {
            return false;
        }
        for (String pattern : trustedProxies) {
            if (matches(pattern, ip)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 是否过宽：IPv4 前缀 ≤ 8（127.0.0.0/8 回环除外）或 /0。
     */
    private static boolean isTooWide(String pattern) {
        int slash = pattern.indexOf('/');
        if (slash < 0) {
            return false;
        }
        try {
            int bits = Integer.parseInt(pattern.substring(slash + 1));
            if (bits > 8) {
                return false;
            }
            return !pattern.startsWith("127.");
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private boolean matches(String pattern, String ip) {
        if (pattern.contains("/")) {
            return matchesCidr(pattern, ip);
        }
        if (pattern.endsWith("*")) {
            return ip.startsWith(pattern.substring(0, pattern.length() - 1));
        }
        return pattern.equalsIgnoreCase(ip);
    }

    private boolean matchesCidr(String cidr, String ip) {
        String[] parts = cidr.split("/");
        if (parts.length != 2) {
            return false;
        }
        Long network = ipv4ToLong(parts[0]);
        Long address = ipv4ToLong(ip);
        if (network == null || address == null) {
            return false;
        }
        int bits;
        try {
            bits = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return false;
        }
        if (bits < 0 || bits > 32) {
            return false;
        }
        long mask = bits == 0 ? 0L : (0xFFFFFFFFL << (32 - bits)) & 0xFFFFFFFFL;
        return (network & mask) == (address & mask);
    }

    private Long ipv4ToLong(String ip) {
        if (StringUtils.isBlank(ip) || ip.contains(":")) {
            return null;
        }
        String[] segments = ip.split("\\.");
        if (segments.length != 4) {
            return null;
        }
        long result = 0L;
        for (String segment : segments) {
            int value;
            try {
                value = Integer.parseInt(segment);
            } catch (NumberFormatException e) {
                return null;
            }
            if (value < 0 || value > 255) {
                return null;
            }
            result = (result << 8) | value;
        }
        return result;
    }
}
