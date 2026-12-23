package com.nway.system.message.channel.sms;

import com.nway.system.configcenter.ConfigChangedEvent;
import com.nway.system.message.config.MessageConfigService;
import com.nway.system.message.domain.MessageErrorCodes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 通用 HTTP 短信供应商实现（generic-http）。
 * <p>
 * 请求：{@code POST <endpoint>}，JSON 体 {@code {"phone","signName","templateId","params"}}，
 * 鉴权头 {@code X-Access-Key-Id} / {@code X-Access-Key-Secret}（配置存在时携带）。
 * 响应：JSON {@code {"success":true,"messageId":"...","code":"","message":"","retryable":false}}；
 * 也兼容 {@code code} 为 {@code 0/200/OK} 视为成功。
 * 配置变更时清理缓存的 HTTP 客户端。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GenericHttpSmsProvider implements SmsProvider {

    private final MessageConfigService configService;

    private volatile CachedClient cachedClient;

    @Override
    public String providerCode() {
        return "generic-http";
    }

    @Override
    public SmsSendResult send(SmsSendRequest request) {
        String endpoint = StringUtils.trimToEmpty(configService.smsEndpoint());
        if (StringUtils.isBlank(endpoint)) {
            return SmsSendResult.failure(MessageErrorCodes.ERR_PROVIDER_UNCONFIGURED,
                    "短信供应商接口地址未配置(nway.message.sms.endpoint)", false);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("phone", request.phone());
        body.put("signName", request.signName());
        body.put("templateId", request.templateId());
        body.put("params", request.variables() == null ? Map.of() : request.variables());
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> resp = client(endpoint).post()
                    .uri(endpoint)
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(headers -> {
                        String keyId = configService.smsAccessKeyId();
                        String keySecret = configService.smsAccessKeySecret();
                        if (StringUtils.isNotBlank(keyId)) {
                            headers.set("X-Access-Key-Id", keyId);
                        }
                        if (StringUtils.isNotBlank(keySecret)) {
                            headers.set("X-Access-Key-Secret", keySecret);
                        }
                    })
                    .body(body)
                    .retrieve()
                    .body(Map.class);
            return parseResponse(resp);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            boolean retryable = status == 429 || status >= 500;
            return SmsSendResult.failure("http_" + status,
                    "短信供应商接口异常(HTTP " + status + ")", retryable);
        } catch (Exception e) {
            return SmsSendResult.failure(MessageErrorCodes.ERR_PROVIDER_NETWORK,
                    "短信供应商调用异常: " + StringUtils.left(StringUtils.defaultString(e.getMessage()), 300), true);
        }
    }

    /**
     * 配置变更后清理缓存的客户端，确保 endpoint 变更立即生效。
     */
    @EventListener
    public void onConfigChanged(ConfigChangedEvent event) {
        cachedClient = null;
    }

    private RestClient client(String endpoint) {
        CachedClient current = cachedClient;
        if (current != null && endpoint.equals(current.endpoint)) {
            return current.client;
        }
        synchronized (this) {
            if (cachedClient == null || !endpoint.equals(cachedClient.endpoint)) {
                cachedClient = new CachedClient(endpoint, RestClient.builder().build());
            }
            return cachedClient.client;
        }
    }

    private SmsSendResult parseResponse(Map<String, Object> resp) {
        if (resp == null) {
            return SmsSendResult.failure(MessageErrorCodes.ERR_PROVIDER_BUSINESS, "短信供应商返回为空", false);
        }
        Object successFlag = resp.get("success");
        Object codeValue = resp.get("code");
        boolean success;
        if (successFlag instanceof Boolean bool) {
            success = bool;
        } else {
            String code = codeValue == null ? "" : String.valueOf(codeValue).trim();
            success = "0".equals(code) || "200".equals(code)
                    || "OK".equalsIgnoreCase(code) || "SUCCESS".equalsIgnoreCase(code);
        }
        if (success) {
            Object messageId = resp.get("messageId");
            if (messageId == null) {
                messageId = resp.get("providerMessageId");
            }
            if (messageId == null) {
                messageId = resp.get("id");
            }
            return SmsSendResult.success(messageId == null ? null : String.valueOf(messageId));
        }
        String errorMessage = firstNonBlank(resp.get("message"), resp.get("msg"),
                resp.get("errorMessage"), resp.get("error"));
        if (StringUtils.isBlank(errorMessage)) {
            errorMessage = "短信供应商返回失败";
        }
        boolean retryable = Boolean.TRUE.equals(resp.get("retryable"));
        String errorCode = codeValue == null ? MessageErrorCodes.ERR_PROVIDER_BUSINESS : String.valueOf(codeValue);
        return SmsSendResult.failure(errorCode, StringUtils.left(errorMessage, 500), retryable);
    }

    private static String firstNonBlank(Object... values) {
        for (Object value : values) {
            if (value != null && StringUtils.isNotBlank(String.valueOf(value))) {
                return String.valueOf(value);
            }
        }
        return null;
    }

    private record CachedClient(String endpoint, RestClient client) {
    }
}
