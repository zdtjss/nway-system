package com.nway.system.openplatform.service;

import com.alibaba.fastjson2.JSON;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.openplatform.entity.SysOpenApp;
import com.nway.system.tenant.support.TenantStatusCache;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * SSO 授权码服务。
 * <p>
 * 授权码存储在 Redis 中，5 分钟有效，一次性消费。
 * 读写统一使用 {@link StringRedisTemplate}（值为 JSON 字符串），并用 Lua 脚本原子
 * {@code GET + DEL}，避免并发请求同时读到同一授权码后各自签发 Token。
 *
 * @author nway
 */
@Slf4j
@Service
public class OpenSsoService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int CODE_LENGTH = 16; // 16 bytes = 32 hex chars
    private static final String CODE_KEY_PREFIX = "sso:code:";
    private static final long CODE_TTL_SECONDS = 300; // 5 分钟

    /** 原子消费：读取后立即删除，保证同一授权码全局只成功一次。 */
    private static final DefaultRedisScript<String> CONSUME_SCRIPT = new DefaultRedisScript<>("""
            local v = redis.call('GET', KEYS[1])
            if v == false then return nil end
            redis.call('DEL', KEYS[1])
            return v
            """, String.class);

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private OpenAppService openAppService;

    @Autowired
    private TenantStatusCache tenantStatusCache;

    /**
     * 生成 SSO 授权码。
     * <p>
     * 生成前必须通过：应用存在且启用、未过期、所属租户可用、回调地址命中白名单；
     * 白名单为空表示该应用禁止 SSO，不做「先放行」例外。
     *
     * @param appCode      应用编码
     * @param employeeId   用户工号
     * @param redirectUri  回调地址
     * @return 授权码
     */
    public String generateAuthCode(String appCode, String employeeId, String redirectUri) {
        SysOpenApp app = TenantUtil.callAsSystem(() -> openAppService.getByCode(appCode));
        if (app == null || !"using".equalsIgnoreCase(app.getStatus())) {
            throw new NwaySystemException(400, "应用不存在或已禁用");
        }
        if (app.getExpireTime() != null && app.getExpireTime().isBefore(LocalDateTime.now())) {
            throw new NwaySystemException(400, "应用已过期");
        }
        if (!StringUtils.hasText(app.getTenantCode()) || !tenantStatusCache.isUsable(app.getTenantCode())) {
            throw new NwaySystemException(400, "应用所属租户不可用");
        }
        assertRedirectAllowed(app, redirectUri);
        String code = generateCode();
        AuthCodeInfo info = new AuthCodeInfo(appCode, employeeId, redirectUri);
        stringRedisTemplate.opsForValue().set(CODE_KEY_PREFIX + code, JSON.toJSONString(info),
                CODE_TTL_SECONDS, TimeUnit.SECONDS);
        log.info("SSO 授权码生成: appCode={}, employeeId={}", appCode, employeeId);
        return code;
    }

    /**
     * 消费授权码（原子 GET + DEL，一次性）。
     *
     * @param code 授权码
     * @return 授权码信息；无效或已消费返回 null
     */
    public AuthCodeInfo consumeAuthCode(String code) {
        if (!StringUtils.hasText(code)) {
            return null;
        }
        String json = stringRedisTemplate.execute(CONSUME_SCRIPT, List.of(CODE_KEY_PREFIX + code));
        if (json == null) {
            return null;
        }
        try {
            return JSON.parseObject(json, AuthCodeInfo.class);
        } catch (Exception e) {
            // 已消费，解析失败不重试
            log.warn("SSO 授权码内容解析失败（已消费，不重试）");
            return null;
        }
    }

    /**
     * 回调地址白名单校验：空白名单直接拒绝；非空时精确匹配或结尾 * 前缀匹配。
     * 失败只返回统一提示，不返回具体匹配细节（避免探测白名单内容）。
     */
    private void assertRedirectAllowed(SysOpenApp app, String redirectUri) {
        List<String> whitelist;
        try {
            whitelist = StringUtils.hasText(app.getSsoRedirectUris())
                    ? JSON.parseArray(app.getSsoRedirectUris(), String.class) : List.of();
        } catch (RuntimeException e) {
            throw new NwaySystemException(400, "应用 SSO 回调配置无效");
        }
        if (CollectionUtils.isEmpty(whitelist)) {
            throw new NwaySystemException(400, "应用未配置 SSO 回调地址，禁止发起 SSO");
        }
        if (!StringUtils.hasText(redirectUri)) {
            throw new NwaySystemException(400, "回调地址不在白名单内");
        }
        for (String allowed : whitelist) {
            if (!StringUtils.hasText(allowed)) {
                continue;
            }
            if (allowed.endsWith("*")) {
                if (redirectUri.startsWith(allowed.substring(0, allowed.length() - 1))) {
                    return;
                }
            } else if (allowed.equals(redirectUri)) {
                return;
            }
        }
        throw new NwaySystemException(400, "回调地址不在白名单内");
    }

    private String generateCode() {
        byte[] bytes = new byte[CODE_LENGTH];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /**
     * 授权码信息。
     */
    @Data
    public static class AuthCodeInfo {
        private String appCode;
        private String employeeId;
        private String redirectUri;

        public AuthCodeInfo() {
        }

        public AuthCodeInfo(String appCode, String employeeId, String redirectUri) {
            this.appCode = appCode;
            this.employeeId = employeeId;
            this.redirectUri = redirectUri;
        }
    }
}
