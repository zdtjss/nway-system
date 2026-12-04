package com.nway.system.jwt;

import com.nway.system.audit.dao.AuditLogDao;
import com.nway.system.audit.entity.AuditLog;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.common.util.ClientIpResolver;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;

/**
 * JWT 密钥操作审计。
 * <p>
 * 只记录动作、scope、kid、版本、操作人与 IP，绝不记录私钥或 HMAC 密钥。
 *
 * @author nway
 */
@Slf4j
@Component
public class JwtKeyAudit {

    private static final int MAX_PARAM_LENGTH = 500;

    private final AuditLogDao auditLogDao;
    private final ClientIpResolver clientIpResolver;

    public JwtKeyAudit(AuditLogDao auditLogDao, ClientIpResolver clientIpResolver) {
        this.auditLogDao = auditLogDao;
        this.clientIpResolver = clientIpResolver;
    }

    /**
     * 记录一次密钥操作。
     *
     * @param action  prepare / activate / retire / emergency_rotate / rollback / auto_retire
     * @param scope   密钥作用域
     * @param kid     操作对象（自动退役可为空）
     * @param version 操作后的密钥集版本
     */
    public void record(String action, JwtKeyScope scope, String kid, long version) {
        try {
            LoginUser user = LoginUserContext.current();
            // 定时任务（自动退役）没有登录上下文，以 system 身份记录
            String operatorId = user == null || user.getEmployeeId() == null ? "system" : user.getEmployeeId();
            String operatorName = user == null || user.getRealName() == null ? "系统" : user.getRealName();
            HttpServletRequest request = currentRequest();
            AuditLog entry = new AuditLog();
            entry.setOperatorId(truncate(operatorId, 64));
            entry.setOperatorName(truncate(operatorName, 50));
            entry.setOperationType(truncate("JwtKey." + action, 100));
            entry.setHttpMethod(request == null ? "POST" : request.getMethod());
            entry.setApiPath(truncate(request == null ? "/security/jwt/keys/" + action : request.getRequestURI(), 256));
            entry.setRequestParams(truncate("scope=" + scope + ";kid=" + (kid == null ? "-" : kid)
                    + ";version=" + version, MAX_PARAM_LENGTH));
            entry.setResponseStatus(200);
            entry.setDurationMs(0);
            entry.setIp(truncate(resolveIp(request), 64));
            entry.setUserAgent(truncate(request == null ? null : request.getHeader("User-Agent"), 200));
            entry.setTenantCode(truncate(TenantUtil.currentTenantCode(), 20));
            entry.setCreateTime(LocalDateTime.now());
            auditLogDao.insert(entry);
        } catch (Exception e) {
            // 审计失败不得影响业务
            log.warn("JWT 密钥审计写入失败（已忽略）：{}", e.getMessage());
        }
    }

    private String resolveIp(HttpServletRequest request) {
        if (request == null) {
            return null;
        }
        try {
            return clientIpResolver.resolve(request);
        } catch (Exception e) {
            return request.getRemoteAddr();
        }
    }

    private static HttpServletRequest currentRequest() {
        var attrs = RequestContextHolder.getRequestAttributes();
        return attrs instanceof ServletRequestAttributes servletAttrs ? servletAttrs.getRequest() : null;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
