package com.nway.system.common.web;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Map;

/**
 * 安全类响应（401/403/429）的唯一写出实现。
 * <p>
 * 拦截器不再调用 {@code sendError}（容器默认错误体不可控），统一输出 {@link Result} 结构，
 * 并设置真实的 HTTP 状态码，使前端、监控与接口调用方看到同一种响应形态。
 */
@Component
public class SecurityResponses {

    private final ObjectMapper objectMapper;

    public SecurityResponses(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 写出统一响应：HTTP 状态码 + {@code Result{code,msg,data}}。 */
    public void write(HttpServletResponse response, int status, String msg, Object data) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        Result<Object> result = Result.error(status, msg);
        result.setData(data);
        objectMapper.writeValue(response.getWriter(), result);
    }

    public void unauthorized(HttpServletResponse response, String msg) throws IOException {
        write(response, HttpServletResponse.SC_UNAUTHORIZED, msg, null);
    }

    public void forbidden(HttpServletResponse response, String msg) throws IOException {
        write(response, HttpServletResponse.SC_FORBIDDEN, msg, null);
    }

    /**
     * 403：带上缺失的权限点与决策号，便于用户反馈与排查。
     */
    public void forbidden(HttpServletResponse response, String msg, String appCode,
                          String resourceCode, java.util.List<String> actions, String decisionId)
            throws IOException {
        Map<String, Object> detail = new java.util.LinkedHashMap<>();
        detail.put("appCode", appCode);
        detail.put("resource", resourceCode);
        detail.put("actions", actions == null ? java.util.List.of() : actions);
        detail.put("decisionId", decisionId);
        write(response, HttpServletResponse.SC_FORBIDDEN, msg, detail);
    }

    public void tooManyRequests(HttpServletResponse response, String msg) throws IOException {
        write(response, 429, msg, null);
    }
}
