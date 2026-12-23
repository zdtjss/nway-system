package com.nway.system.message.application;

import com.alibaba.fastjson2.JSON;
import com.nway.system.audit.dao.AuditLogDao;
import com.nway.system.audit.entity.AuditLog;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.common.util.ClientIpResolver;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 消息业务审计：覆盖发送、编辑、重发、撤回、删除草稿、模板变更。
 * <p>
 * 只记录 messageId、租户、渠道、目标类型与数量、解析人数、结果等元数据；
 * 不记录正文、模板变量值、完整手机号/邮箱。审计失败不影响业务。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MessageAuditService {

    private static final int MAX_PARAM_LENGTH = 2000;

    private final AuditLogDao auditLogDao;
    private final ClientIpResolver clientIpResolver;

    /**
     * @param operation 操作类型（如 MSG_SEND/MSG_RESEND/MSG_REVOKE，最长 20 字符）
     * @param apiPath   逻辑接口路径
     * @param detail    脱敏后的业务元数据（不得包含敏感内容）
     */
    public void record(String operation, String apiPath, Map<String, Object> detail) {
        try {
            LoginUser user = LoginUserContext.current();
            HttpServletRequest request = currentRequest();
            AuditLog entry = new AuditLog();
            entry.setOperatorId(truncate(user == null ? "system" : user.getEmployeeId(), 20));
            entry.setOperatorName(truncate(user == null ? null : user.getRealName(), 50));
            entry.setOperationType(truncate(operation, 20));
            entry.setApiPath(truncate(apiPath, 256));
            entry.setHttpMethod(truncate(request == null ? "POST" : request.getMethod(), 10));
            entry.setRequestParams(truncate(JSON.toJSONString(detail), MAX_PARAM_LENGTH));
            entry.setResponseStatus(200);
            entry.setDurationMs(0);
            entry.setIp(truncate(resolveIp(request), 64));
            entry.setUserAgent(truncate(request == null ? null : request.getHeader("User-Agent"), 200));
            Object tenant = detail == null ? null : detail.get("tenantCode");
            entry.setTenantCode(truncate(tenant == null ? null : String.valueOf(tenant), 20));
            entry.setCreateTime(LocalDateTime.now());
            auditLogDao.insert(entry);
        } catch (Exception e) {
            log.warn("消息业务审计写入失败（已忽略）：{}", e.getMessage());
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
