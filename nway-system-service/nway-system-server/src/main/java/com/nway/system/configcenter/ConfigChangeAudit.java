package com.nway.system.configcenter;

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
 * 配置中心业务审计。
 * <p>
 * 记录变更 key、旧值、新值、操作人、IP 与 UA；敏感值只记录掩码。
 * 通用 {@code AuditLogAspect} 已排除 {@code /configCenter}，避免重复记录。
 *
 * @author nway
 */
@Slf4j
@Component
public class ConfigChangeAudit {

    private static final int MAX_PARAM_LENGTH = 2000;
    private static final int MAX_VALUE_LENGTH = 500;
    private static final String MASK = "******";

    private final AuditLogDao auditLogDao;
    private final ClientIpResolver clientIpResolver;

    public ConfigChangeAudit(AuditLogDao auditLogDao, ClientIpResolver clientIpResolver) {
        this.auditLogDao = auditLogDao;
        this.clientIpResolver = clientIpResolver;
    }

    /**
     * 记录一次配置变更。
     *
     * @param action    动作：save / reset / importEnv / switchSource
     * @param configKey 配置键（导入等批量操作用描述性 key）
     * @param oldValue  旧值
     * @param newValue  新值
     * @param sensitive 是否敏感（true 时新旧值都掩码）
     */
    public void record(String action, String configKey, String oldValue, String newValue, boolean sensitive) {
        try {
            LoginUser user = LoginUserContext.current();
            if (user == null || user.getEmployeeId() == null) {
                return;
            }
            HttpServletRequest request = currentRequest();
            AuditLog entry = new AuditLog();
            entry.setOperatorId(truncate(user.getEmployeeId(), 64));
            entry.setOperatorName(truncate(user.getRealName(), 50));
            entry.setOperationType(truncate("ConfigCenter." + action, 100));
            entry.setHttpMethod(request == null ? "POST" : request.getMethod());
            entry.setApiPath(truncate(request == null ? "/configCenter/" + action : request.getRequestURI(), 256));
            entry.setRequestParams(truncate(buildParams(configKey, oldValue, newValue, sensitive), MAX_PARAM_LENGTH));
            entry.setResponseStatus(200);
            entry.setDurationMs(0);
            entry.setIp(truncate(resolveIp(request), 64));
            entry.setUserAgent(truncate(request == null ? null : request.getHeader("User-Agent"), 200));
            entry.setTenantCode(truncate(TenantUtil.currentTenantCode(), 20));
            entry.setCreateTime(LocalDateTime.now());
            auditLogDao.insert(entry);
        } catch (Exception e) {
            // 审计失败不得影响业务
            log.warn("配置中心审计写入失败（已忽略）：{}", e.getMessage());
        }
    }

    private static String buildParams(String configKey, String oldValue, String newValue, boolean sensitive) {
        String oldText = sensitive ? mask(oldValue) : normalize(oldValue);
        String newText = sensitive ? mask(newValue) : normalize(newValue);
        return "key=" + normalize(configKey) + ";old=" + oldText + ";new=" + newText;
    }

    private static String mask(String value) {
        return value == null || value.isEmpty() ? "" : MASK;
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        String singleLine = value.replace('\r', ' ').replace('\n', ' ');
        return singleLine.length() <= MAX_VALUE_LENGTH ? singleLine : singleLine.substring(0, MAX_VALUE_LENGTH);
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
