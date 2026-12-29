package com.nway.system.identity.service;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.config.properties.WebAuthnProperties;
import com.nway.system.identity.dao.UserBioCredentialDao;
import com.nway.system.identity.domain.enums.ClientTypeEnum;
import com.nway.system.identity.entity.UserBioCredential;
import com.nway.system.identity.web.model.BioAssertionDto;
import com.nway.system.identity.web.model.BioLoginChallengeVo;
import com.nway.system.identity.web.model.BioRegisterChallengeVo;
import com.nway.system.identity.web.model.BioRegistrationDto;
import com.nway.system.identity.web.model.LoginDto;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.net.URI;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 生物识别（WebAuthn）服务：服务端 challenge 签发、注册校验、断言验签与解绑。
 * <p>
 * challenge 一次性使用（Redis GETDEL），绑定终端类型（注册时同时绑定工号）；
 * 凭证保存公钥与签名计数器，登录时校验签名、origin、rpIdHash、UV 标记与计数器。
 *
 * @author nway
 */
@Slf4j
@Service
public class WebAuthnService {

    private static final String LOGIN_CHALLENGE_PREFIX = "nway:webauthn:login:";
    private static final String REGISTER_CHALLENGE_PREFIX = "nway:webauthn:register:";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final String SEPARATOR = "|";
    private static final long DEFAULT_TTL_SECONDS = 300L;
    /** credentialId 字符串上限：W3C 允许 1023 字节，base64url 编码最长 1364 字符 */
    private static final int MAX_CREDENTIAL_ID_CHARS = 1364;
    private static final int MAX_CLIENT_DATA_LENGTH = 4096;
    private static final int MAX_AUTHENTICATOR_DATA_LENGTH = 8192;
    private static final int MAX_SIGNATURE_LENGTH = 2048;
    private static final int MAX_PUBLIC_KEY_LENGTH = 4096;

    @Autowired
    private RedisTemplate<String, Object> redisTemplate;

    @Autowired
    private UserBioCredentialDao credentialDao;

    @Autowired
    private WebAuthnProperties properties;

    /**
     * 签发登录 challenge（匿名接口）。
     */
    public BioLoginChallengeVo createLoginChallenge(String clientType, String credentialId) {
        String normalizedClientType = normalizeClientType(clientType);
        String credentialHash = "";
        if (StringUtils.isNotBlank(credentialId)) {
            try {
                credentialHash = WebAuthnVerifier.hashCredentialId(credentialId);
            } catch (WebAuthnVerifier.VerificationException e) {
                // 本地损坏的凭证提示不阻断 challenge 签发，登录验签阶段会按凭证不存在拒绝
                credentialHash = "";
            }
        }
        // 24 字节为 3 的倍数，base64url 编码无填充（与官方文档 randomChallenge 做法一致），编码熵 192 位
        String challenge = randomToken(24);
        String challengeId = randomToken(16);
        String value = normalizedClientType + SEPARATOR + credentialHash + SEPARATOR + challenge;
        redisTemplate.opsForValue().set(LOGIN_CHALLENGE_PREFIX + challengeId, value,
                java.time.Duration.ofSeconds(challengeTtlSeconds()));
        return new BioLoginChallengeVo(challenge, challengeId, resolveRpId());
    }

    /**
     * 签发注册 challenge（需登录）。
     */
    public BioRegisterChallengeVo createRegisterChallenge(String employeeId, String realName, String clientType) {
        String normalizedClientType = normalizeClientType(clientType);
        String challenge = randomToken(24);
        String challengeId = randomToken(16);
        // WebAuthn user.id 必须是不透明标识且不得包含工号等个人信息；同一用户同一终端复用，重注册可覆盖旧凭证
        String userHandle = resolveRegisterUserHandle(employeeId, normalizedClientType);
        String value = employeeId + SEPARATOR + normalizedClientType + SEPARATOR + challenge
                + SEPARATOR + userHandle;
        redisTemplate.opsForValue().set(REGISTER_CHALLENGE_PREFIX + challengeId, value,
                java.time.Duration.ofSeconds(challengeTtlSeconds()));
        String displayName = StringUtils.isNotBlank(realName) ? realName : employeeId;
        return new BioRegisterChallengeVo(challenge, challengeId, resolveRpId(),
                userHandle, employeeId, displayName);
    }

    private String resolveRegisterUserHandle(String employeeId, String clientType) {
        UserBioCredential existing = credentialDao.getByEmployeeAndClientType(employeeId, clientType);
        if (existing != null && StringUtils.isNotBlank(existing.getUserHandle())) {
            return existing.getUserHandle();
        }
        return randomToken(16);
    }

    /**
     * 校验注册响应并保存（或替换）当前用户在当前终端的生物识别凭证。
     */
    public void register(String employeeId, BioRegistrationDto dto) {
        String clientType = normalizeClientType(dto.getClientType());
        Object raw = redisTemplate.opsForValue().getAndDelete(REGISTER_CHALLENGE_PREFIX + dto.getChallengeId());
        if (raw == null) {
            throw new NwaySystemException("生物识别注册已过期，请重试");
        }
        String[] parts = splitChallenge(raw.toString());
        if (parts.length != 4 || !employeeId.equals(parts[0]) || !clientType.equals(parts[1])
                || StringUtils.isBlank(parts[2]) || StringUtils.isBlank(parts[3])) {
            throw new NwaySystemException("生物识别注册校验失败，请重试");
        }
        String expectedChallenge = parts[2];
        String userHandle = parts[3];
        checkMaxLength(userHandle, 64, "用户标识非法");
        checkMaxLength(dto.getCredentialId(), MAX_CREDENTIAL_ID_CHARS, "凭证 ID 过长");
        checkMaxLength(dto.getRawId(), MAX_CREDENTIAL_ID_CHARS, "rawId 过长");
        checkMaxLength(dto.getClientDataJSON(), MAX_CLIENT_DATA_LENGTH, "clientDataJSON 过长");
        checkMaxLength(dto.getAuthenticatorData(), MAX_AUTHENTICATOR_DATA_LENGTH, "authenticatorData 过长");
        checkMaxLength(dto.getPublicKey(), MAX_PUBLIC_KEY_LENGTH, "公钥过长");

        WebAuthnVerifier.RegistrationResult result;
        try {
            String origin = WebAuthnVerifier.extractOrigin(dto.getClientDataJSON());
            OriginContext originContext = resolveOriginContext(origin);
            result = WebAuthnVerifier.verifyRegistration(expectedChallenge, originContext.rpId(), origin,
                    dto.getCredentialId(), dto.getRawId(), dto.getClientDataJSON(),
                    dto.getAuthenticatorData(), dto.getPublicKey(), dto.getPublicKeyAlgorithm());
        } catch (WebAuthnVerifier.VerificationException e) {
            log.warn("WebAuthn 注册校验失败 employeeId={}, reason={}", employeeId, e.getMessage());
            throw new NwaySystemException("生物识别注册校验失败，请重试");
        }

        String credentialId = result.credentialId();
        String credentialHash = WebAuthnVerifier.hashCanonicalCredentialId(credentialId);
        UserBioCredential bound = TenantUtil.callAsSystem(() -> credentialDao.getByCredentialIdHash(credentialHash));
        if (bound != null && !employeeId.equals(bound.getEmployeeId())) {
            throw new NwaySystemException("该生物识别凭证已绑定其他账号");
        }
        if (bound != null && !clientType.equals(bound.getClientType())) {
            throw new NwaySystemException("该生物识别凭证已绑定其他终端");
        }

        String transports = joinTransports(dto.getTransports());
        UserBioCredential existing = credentialDao.getByEmployeeAndClientType(employeeId, clientType);
        if (existing == null) {
            UserBioCredential credential = new UserBioCredential();
            credential.setEmployeeId(employeeId);
            credential.setClientType(clientType);
            credential.setUserHandle(userHandle);
            credential.setCredentialId(credentialId);
            credential.setCredentialIdHash(credentialHash);
            credential.setPublicKey(result.publicKey());
            credential.setAlgorithm(result.algorithm());
            credential.setSignCount(result.signCount());
            credential.setTransports(transports);
            credential.setIsValid(Boolean.TRUE);
            try {
                credentialDao.insert(credential);
            } catch (DataAccessException e) {
                log.warn("保存生物识别凭证失败 employeeId={}", employeeId, e);
                throw new NwaySystemException("该生物识别凭证已绑定其他账号或终端");
            }
        } else {
            existing.setUserHandle(userHandle);
            existing.setCredentialId(credentialId);
            existing.setCredentialIdHash(credentialHash);
            existing.setPublicKey(result.publicKey());
            existing.setAlgorithm(result.algorithm());
            existing.setSignCount(result.signCount());
            existing.setTransports(transports);
            existing.setIsValid(Boolean.TRUE);
            try {
                int effect = credentialDao.updateCredential(existing);
                if (effect != 1) {
                    throw new NwaySystemException("生物识别绑定失败，请重试");
                }
            } catch (DataAccessException e) {
                log.warn("更新生物识别凭证失败 employeeId={}", employeeId, e);
                throw new NwaySystemException("该生物识别凭证已绑定其他账号或终端");
            }
        }
    }

    /**
     * 校验登录断言，返回对应凭证（调用方据此加载用户并检查账号状态）。
     */
    public UserBioCredential verifyLogin(LoginDto loginDTO) {
        String clientType = normalizeClientType(loginDTO.getClientType());
        String credentialId = loginDTO.getKey();
        String challengeId = loginDTO.getChallengeId();
        BioAssertionDto assertion = loginDTO.getBioAssertion();
        if (StringUtils.isBlank(credentialId) || StringUtils.isBlank(challengeId) || assertion == null
                || StringUtils.isAnyBlank(assertion.getClientDataJSON(),
                assertion.getAuthenticatorData(), assertion.getSignature())) {
            throw new NwaySystemException("生物识别验证信息不完整，请重试");
        }
        checkMaxLength(credentialId, MAX_CREDENTIAL_ID_CHARS, "凭证 ID 过长");
        checkMaxLength(challengeId, 128, "challengeId 过长");
        checkMaxLength(assertion.getClientDataJSON(), MAX_CLIENT_DATA_LENGTH, "clientDataJSON 过长");
        checkMaxLength(assertion.getAuthenticatorData(), MAX_AUTHENTICATOR_DATA_LENGTH, "authenticatorData 过长");
        checkMaxLength(assertion.getSignature(), MAX_SIGNATURE_LENGTH, "签名过长");

        String credentialHash;
        try {
            credentialHash = WebAuthnVerifier.hashCredentialId(credentialId);
        } catch (WebAuthnVerifier.VerificationException e) {
            throw new NwaySystemException("无法获取用户信息");
        }
        UserBioCredential credential = TenantUtil.callAsSystem(() -> credentialDao.getByCredentialIdHash(credentialHash));
        if (credential == null || !clientType.equals(credential.getClientType())) {
            throw new NwaySystemException("无法获取用户信息");
        }

        Object raw = redisTemplate.opsForValue().getAndDelete(LOGIN_CHALLENGE_PREFIX + challengeId);
        if (raw == null) {
            throw new NwaySystemException("生物识别验证已过期，请重试");
        }
        String[] parts = splitChallenge(raw.toString());
        if (parts.length != 3 || !clientType.equals(parts[0])
                || (StringUtils.isNotBlank(parts[1]) && !credentialHash.equals(parts[1]))) {
            throw new NwaySystemException("生物识别验证失败，请重试");
        }
        String expectedChallenge = parts[2];
        boolean userIdentifiedByHint = StringUtils.isNotBlank(parts[1]);

        try {
            String origin = WebAuthnVerifier.extractOrigin(assertion.getClientDataJSON());
            OriginContext originContext = resolveOriginContext(origin);
            long newSignCount = WebAuthnVerifier.verifyAssertion(expectedChallenge, originContext.rpId(), origin,
                    credential.getPublicKey(), credential.getAlgorithm(),
                    assertion.getClientDataJSON(), assertion.getAuthenticatorData(), assertion.getSignature());
            // W3C 7.2 step 6：未预先识别用户（discoverable）时必须携带 userHandle；携带时须与注册保存值一致
            WebAuthnVerifier.verifyUserHandle(assertion.getUserHandle(), credential.getUserHandle(),
                    !userIdentifiedByHint);
            long storedSignCount = credential.getSignCount() == null ? 0L : credential.getSignCount();
            if ((storedSignCount > 0 || newSignCount > 0) && newSignCount <= storedSignCount) {
                throw new WebAuthnVerifier.VerificationException("签名计数器未递增");
            }
            if (newSignCount != storedSignCount) {
                TenantUtil.callAsSystem(() -> {
                    credentialDao.updateSignCount(credential.getId(), newSignCount);
                    return null;
                });
            }
        } catch (WebAuthnVerifier.VerificationException e) {
            log.warn("WebAuthn 登录验签失败 employeeId={}, reason={}", credential.getEmployeeId(), e.getMessage());
            throw new NwaySystemException("生物识别验证失败，请重试");
        }
        return credential;
    }

    /**
     * 解绑当前用户指定终端的生物识别凭证（幂等）。
     */
    public void unbind(String employeeId, String clientType) {
        String normalizedClientType = normalizeClientType(clientType);
        credentialDao.disableByEmployeeAndClientType(employeeId, normalizedClientType);
    }

    /**
     * 查询当前用户指定终端是否已绑定有效生物识别凭证。
     */
    public boolean isBound(String employeeId, String clientType) {
        String normalizedClientType = normalizeClientType(clientType);
        UserBioCredential credential = credentialDao.getByEmployeeAndClientType(employeeId, normalizedClientType);
        return credential != null && Boolean.TRUE.equals(credential.getIsValid());
    }

    private String normalizeClientType(String clientType) {
        if (clientType == null) {
            throw new NwaySystemException("无效客户端类型");
        }
        return ClientTypeEnum.of(clientType.trim()).getValue();
    }

    private void checkMaxLength(String value, int maxLength, String message) {
        if (value == null || value.length() > maxLength) {
            throw new NwaySystemException(message);
        }
    }

    private long challengeTtlSeconds() {
        long ttl = properties.getChallengeTtlSeconds();
        return ttl > 0 ? ttl : DEFAULT_TTL_SECONDS;
    }

    private String randomToken(int byteLength) {
        byte[] bytes = new byte[byteLength];
        SECURE_RANDOM.nextBytes(bytes);
        return WebAuthnVerifier.base64UrlEncode(bytes);
    }

    private String[] splitChallenge(String value) {
        return value.split("\\" + SEPARATOR, -1);
    }

    private String joinTransports(java.util.List<String> transports) {
        if (transports == null || transports.isEmpty()) {
            return "";
        }
        String joined = String.join(",", transports.stream()
                .filter(StringUtils::isNotBlank)
                .map(t -> t.trim().toLowerCase(Locale.ROOT))
                .distinct()
                .toList());
        return joined.length() > 128 ? joined.substring(0, 128) : joined;
    }

    /**
     * 解析允许的站点来源（空表示按请求 Origin 同源校验）。
     */
    private Set<String> resolveAllowedOrigins() {
        Set<String> allowed = new HashSet<>();
        String configured = properties.getAllowedOrigins();
        if (StringUtils.isBlank(configured)) {
            return allowed;
        }
        for (String item : configured.split(",")) {
            String origin = normalizeOrigin(item);
            if (StringUtils.isNotBlank(origin)) {
                allowed.add(origin);
            }
        }
        return allowed;
    }

    private String normalizeOrigin(String origin) {
        if (origin == null) {
            return "";
        }
        String trimmed = origin.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private String resolveRpId() {
        String configuredRpId = properties.getRpId();
        if (StringUtils.isNotBlank(configuredRpId)) {
            return configuredRpId.trim();
        }
        String requestOrigin = requestHeader("Origin");
        if (StringUtils.isBlank(requestOrigin)) {
            throw new NwaySystemException("未获取到请求来源，无法发起生物识别验证");
        }
        return originHost(requestOrigin);
    }

    private OriginContext resolveOriginContext(String clientDataOrigin) {
        String normalizedOrigin = normalizeOrigin(clientDataOrigin);
        if (StringUtils.isBlank(normalizedOrigin)) {
            throw new NwaySystemException("生物识别站点来源无效");
        }
        String requestOrigin = normalizeOrigin(requestHeader("Origin"));
        Set<String> allowed = resolveAllowedOrigins();
        if (!allowed.isEmpty()) {
            if (!allowed.contains(normalizedOrigin)) {
                throw new NwaySystemException("生物识别站点来源不在允许范围内");
            }
            if (StringUtils.isNotBlank(requestOrigin) && !requestOrigin.equals(normalizedOrigin)) {
                throw new NwaySystemException("生物识别站点来源不一致");
            }
        } else if (StringUtils.isBlank(requestOrigin) || !requestOrigin.equals(normalizedOrigin)) {
            throw new NwaySystemException("生物识别站点来源校验失败");
        }
        String host = originHost(normalizedOrigin);
        String rpId = StringUtils.isNotBlank(properties.getRpId()) ? properties.getRpId().trim() : host;
        if (!host.equalsIgnoreCase(rpId) && !host.toLowerCase(Locale.ROOT).endsWith("." + rpId.toLowerCase(Locale.ROOT))) {
            throw new NwaySystemException("生物识别站点来源与 RP ID 不匹配");
        }
        return new OriginContext(normalizedOrigin, rpId);
    }

    private String originHost(String origin) {
        try {
            URI uri = URI.create(origin);
            String scheme = uri.getScheme();
            if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
                throw new NwaySystemException("生物识别站点来源协议无效");
            }
            String host = uri.getHost();
            if (StringUtils.isBlank(host)) {
                throw new NwaySystemException("生物识别站点来源无效");
            }
            return host;
        } catch (NwaySystemException e) {
            throw e;
        } catch (Exception e) {
            throw new NwaySystemException("生物识别站点来源无效");
        }
    }

    private String requestHeader(String name) {
        try {
            ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
            return attrs.getRequest().getHeader(name);
        } catch (Exception e) {
            return null;
        }
    }

    private record OriginContext(String origin, String rpId) {
    }
}
