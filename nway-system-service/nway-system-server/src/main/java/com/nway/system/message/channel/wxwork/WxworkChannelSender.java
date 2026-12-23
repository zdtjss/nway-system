package com.nway.system.message.channel.wxwork;

import com.nway.system.configcenter.ConfigChangedEvent;
import com.nway.system.message.channel.MessageChannelSender;
import com.nway.system.message.channel.MessageDeliveryException;
import com.nway.system.message.config.MessageConfigService;
import com.nway.system.message.domain.ChannelRecipientAccounts;
import com.nway.system.message.domain.DeliveryRequest;
import com.nway.system.message.domain.DeliveryResult;
import com.nway.system.message.domain.MessageChannel;
import com.nway.system.message.domain.MessageErrorCodes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.Map;
import java.util.Set;

/**
 * 企业微信渠道：通过企业微信「应用消息推送」接口发送。
 * <p>
 * 校验响应体 {@code errcode == 0} 才视为成功；区分可重试（网络/超时/限流/token 失效）
 * 与不可重试（无效用户、参数错误、凭据错误）。配置变更后清空 accessToken 缓存。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WxworkChannelSender implements MessageChannelSender {

    /** 可重试的企微错误码：系统繁忙、频率限制、token 过期/无效 */
    private static final Set<Integer> RETRYABLE_ERRCODES = Set.of(-1, 45009, 45011, 42001, 40014);

    private final RestClient restClient = RestClient.builder()
            .baseUrl("https://qyapi.weixin.qq.com")
            .build();

    private final MessageConfigService configService;

    private volatile String accessToken;
    private volatile long tokenExpireAt;
    private volatile String tokenCorpId;
    private volatile String tokenCorpSecret;

    @Override
    public MessageChannel channel() {
        return MessageChannel.WXWORK;
    }

    @Override
    public String provider() {
        return "wxwork";
    }

    @Override
    public void validateRecipient(DeliveryRequest request) {
        if (ChannelRecipientAccounts.wxworkAccount(request.recipient()) == null) {
            throw new MessageDeliveryException(MessageErrorCodes.ERR_RECIPIENT_MISSING,
                    "未配置有效企业微信账号", false);
        }
    }

    @Override
    public DeliveryResult send(DeliveryRequest request) {
        String corpId = configService.wxworkCorpId();
        String corpSecret = configService.wxworkCorpSecret();
        int agentId = configService.wxworkAgentId();
        if (StringUtils.isAnyBlank(corpId, corpSecret)) {
            return DeliveryResult.permanentFailure(provider(), MessageErrorCodes.ERR_CHANNEL_DISABLED,
                    "企业微信渠道未配置 corpid/corpsecret");
        }
        String toUser = ChannelRecipientAccounts.wxworkAccount(request.recipient());
        if (toUser == null) {
            return DeliveryResult.permanentFailure(provider(), MessageErrorCodes.ERR_RECIPIENT_MISSING,
                    "未配置有效企业微信账号");
        }
        String token;
        try {
            token = getAccessToken(corpId, corpSecret);
        } catch (MessageDeliveryException e) {
            return e.toResult(provider());
        }
        String content = buildContent(request);
        Map<String, Object> body = Map.of(
                "touser", toUser,
                "msgtype", "text",
                "agentid", agentId,
                "text", Map.of("content", content)
        );
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> resp = restClient.post()
                    .uri(uri -> uri.path("/cgi-bin/message/send")
                            .queryParam("access_token", token)
                            .build())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(Map.class);
            if (resp == null) {
                return DeliveryResult.permanentFailure(provider(), MessageErrorCodes.ERR_PROVIDER_BUSINESS,
                        "企业微信返回为空");
            }
            int errcode = intValue(resp.get("errcode"), -1);
            if (errcode != 0) {
                String errmsg = StringUtils.left(StringUtils.defaultString(String.valueOf(resp.get("errmsg"))), 500);
                boolean retryable = RETRYABLE_ERRCODES.contains(errcode);
                log.warn("企业微信投递失败 messageId={} receiverId={} provider=wxwork errcode={} errmsg={} retryable={}",
                        request.messageId(), request.receiverId(), errcode, errmsg, retryable);
                return new DeliveryResult(false, provider(), null,
                        String.valueOf(errcode), "企业微信返回错误(" + errcode + "): " + errmsg, retryable);
            }
            String msgId = resp.get("msgid") == null ? null : String.valueOf(resp.get("msgid"));
            log.info("企业微信投递成功 messageId={} receiverId={} provider=wxwork",
                    request.messageId(), request.receiverId());
            return DeliveryResult.success(provider(), msgId);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            boolean retryable = status == 429 || status >= 500;
            return new DeliveryResult(false, provider(), null, "http_" + status,
                    "企业微信接口异常(HTTP " + status + ")", retryable);
        } catch (Exception e) {
            // 网络/超时等瞬时异常可重试
            return DeliveryResult.retryableFailure(provider(), MessageErrorCodes.ERR_PROVIDER_NETWORK,
                    "企业微信发送异常: " + StringUtils.left(StringUtils.defaultString(e.getMessage()), 300));
        }
    }

    /**
     * 配置变更后清空 accessToken，下一次发送按新凭据重新获取。
     */
    @EventListener
    public void onConfigChanged(ConfigChangedEvent event) {
        clearToken();
    }

    private synchronized void clearToken() {
        accessToken = null;
        tokenExpireAt = 0;
        tokenCorpId = null;
        tokenCorpSecret = null;
    }

    private synchronized String getAccessToken(String corpId, String corpSecret) {
        if (accessToken != null && System.currentTimeMillis() < tokenExpireAt
                && java.util.Objects.equals(tokenCorpId, corpId)
                && java.util.Objects.equals(tokenCorpSecret, corpSecret)) {
            return accessToken;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> resp = restClient.get()
                    .uri(uri -> uri.path("/cgi-bin/gettoken")
                            .queryParam("corpid", corpId)
                            .queryParam("corpsecret", corpSecret)
                            .build())
                    .retrieve()
                    .body(Map.class);
            if (resp == null) {
                throw new MessageDeliveryException(MessageErrorCodes.ERR_PROVIDER_BUSINESS,
                        "获取企业微信 access_token 返回为空", true);
            }
            int errcode = intValue(resp.get("errcode"), -1);
            if (errcode != 0) {
                boolean retryable = RETRYABLE_ERRCODES.contains(errcode) && errcode != 40014;
                throw new MessageDeliveryException("wxwork_" + errcode,
                        "获取企业微信 access_token 失败(" + errcode + "): " + resp.get("errmsg"), retryable);
            }
            accessToken = (String) resp.get("access_token");
            int expiresIn = intValue(resp.get("expires_in"), 7200);
            // 提前 200 秒过期，避免边界失效
            tokenExpireAt = System.currentTimeMillis() + Math.max(60, expiresIn - 200) * 1000L;
            tokenCorpId = corpId;
            tokenCorpSecret = corpSecret;
            return accessToken;
        } catch (MessageDeliveryException e) {
            throw e;
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            throw new MessageDeliveryException("http_" + status, "获取企业微信 access_token 失败(HTTP " + status + ")",
                    status == 429 || status >= 500);
        } catch (Exception e) {
            throw new MessageDeliveryException(MessageErrorCodes.ERR_PROVIDER_NETWORK,
                    "获取企业微信 access_token 异常: "
                            + StringUtils.left(StringUtils.defaultString(e.getMessage()), 300), true);
        }
    }

    private String buildContent(DeliveryRequest request) {
        String title = StringUtils.defaultIfBlank(request.title(), "");
        String content = StringUtils.defaultString(request.content());
        if (StringUtils.isBlank(title)) {
            return content;
        }
        return title + "\n" + content;
    }

    private static int intValue(Object value, int defaultValue) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value != null) {
            try {
                return Integer.parseInt(String.valueOf(value).trim());
            } catch (NumberFormatException ignored) {
                return defaultValue;
            }
        }
        return defaultValue;
    }
}
