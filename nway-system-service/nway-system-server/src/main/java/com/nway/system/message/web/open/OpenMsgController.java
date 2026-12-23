package com.nway.system.message.web.open;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.PublicApi;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.common.web.Result;
import com.nway.system.message.api.MessageChannels;
import com.nway.system.message.api.SendMessageDto;
import com.nway.system.message.api.SendMessageResult;
import com.nway.system.message.application.send.MessageSendService;
import com.nway.system.message.application.send.SenderContext;
import com.nway.system.message.config.MessageConfigService;
import com.nway.system.message.dao.MessageInfoDao;
import com.nway.system.message.dao.MessageSendLogDao;
import com.nway.system.message.domain.DeliveryStatus;
import com.nway.system.message.domain.MessageChannel;
import com.nway.system.message.domain.SenderType;
import com.nway.system.message.entity.MessageInfo;
import com.nway.system.message.entity.MessageSendLog;
import com.nway.system.message.web.model.ChannelStatVO;
import com.nway.system.message.web.model.OpenChannelVO;
import com.nway.system.message.web.model.OpenMessageStatusVO;
import com.nway.system.openplatform.web.context.OpenAppContext;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 开放平台消息接口（由 OpenApiInterceptor 负责 Token 与 scope 鉴权）。
 * <ul>
 *   <li>POST /open/msg/send：按渠道 scope 发送（inbox=msg:send，sms/email/wxwork 各自 scope），发送者为应用身份；</li>
 *   <li>GET /open/msg/status：查询本应用发送的消息状态与各渠道统计（msg:read）；</li>
 *   <li>GET /open/msg/channels：查询当前应用可用渠道与能力（msg:read）。</li>
 * </ul>
 */
@PublicApi(reason = "开放平台消息接口，由 OpenApiInterceptor 独立鉴权")
@RestController
@RequestMapping("/open/msg")
@RequiredArgsConstructor
public class OpenMsgController {

    private final MessageSendService sendService;
    private final MessageInfoDao messageInfoDao;
    private final MessageSendLogDao messageSendLogDao;
    private final MessageConfigService configService;

    @PostMapping("send")
    public Result<SendMessageResult> send(@RequestBody SendMessageDto request) {
        OpenAppContext.OpenAppInfo appInfo = requireApp();
        SenderContext sender = SenderContext.open(appInfo);
        return Result.ok(sendService.send(sender, request));
    }

    @GetMapping("status")
    public Result<OpenMessageStatusVO> status(@RequestParam String messageId) {
        OpenAppContext.OpenAppInfo appInfo = requireApp();
        MessageInfo message = TenantUtil.callAsSystem(() -> messageInfoDao.selectById(messageId));
        if (message == null
                || !SenderType.OPEN.code().equals(message.getSenderType())
                || !appInfo.getAppCode().equals(message.getSenderId())
                || !appInfo.getTenantCode().equals(message.getTenantCode())) {
            throw new NwaySystemException("消息不存在或无权查看");
        }
        List<MessageSendLog> logs = TenantUtil.callAsSystem(() -> messageSendLogDao.queryByMessage(messageId));
        OpenMessageStatusVO vo = new OpenMessageStatusVO();
        vo.setMessageId(messageId);
        vo.setStatus(message.getStatus());
        vo.setChannels(groupChannelStats(logs));
        return Result.ok(vo);
    }

    @GetMapping("channels")
    public Result<List<OpenChannelVO>> channels() {
        OpenAppContext.OpenAppInfo appInfo = requireApp();
        Set<String> scopes = appInfo.getGrantedScopes() == null
                ? Set.of() : new LinkedHashSet<>(appInfo.getGrantedScopes());
        List<OpenChannelVO> result = new ArrayList<>();
        for (MessageChannel channel : MessageChannel.values()) {
            String requiredScope = MessageChannels.sendScopeOf(channel.getCode());
            boolean scopeGranted = scopes.contains("*") || (requiredScope != null && scopes.contains(requiredScope));
            boolean enabled = configService.isChannelEnabled(channel);
            OpenChannelVO vo = new OpenChannelVO();
            vo.setChannel(channel.getCode());
            vo.setName(channel.getDesc());
            vo.setEnabled(enabled);
            vo.setAvailable(scopeGranted && enabled);
            vo.setRequiredScope(requiredScope);
            vo.setTemplateRequired(channel.capabilities().templateRequired());
            vo.setSupportsTitle(channel.capabilities().supportsTitle());
            vo.setSupportsHtml(channel.capabilities().supportsHtml());
            vo.setSupportsBatch(channel.capabilities().supportsBatch());
            vo.setSupportsReceipt(channel.capabilities().supportsReceipt());
            vo.setMaxContentLength(channel.capabilities().maxContentLength());
            result.add(vo);
        }
        return Result.ok(result);
    }

    private OpenAppContext.OpenAppInfo requireApp() {
        OpenAppContext.OpenAppInfo appInfo = OpenAppContext.get();
        if (appInfo == null || appInfo.getAppCode() == null) {
            throw new NwaySystemException(401, "缺少开放平台应用上下文");
        }
        return appInfo;
    }

    private List<ChannelStatVO> groupChannelStats(List<MessageSendLog> logs) {
        Map<String, ChannelStatVO> grouped = new LinkedHashMap<>();
        for (MessageSendLog logEntry : logs) {
            ChannelStatVO stat = grouped.computeIfAbsent(logEntry.getChannel(),
                    channel -> new ChannelStatVO(channel, 0, 0, 0, 0, 0));
            stat.setTotal(stat.getTotal() + 1);
            String status = logEntry.getStatus();
            if (DeliveryStatus.PENDING.code().equals(status)) {
                stat.setPending(stat.getPending() + 1);
            } else if (DeliveryStatus.SENDING.code().equals(status)) {
                stat.setSending(stat.getSending() + 1);
            } else if (DeliveryStatus.SUCCESS.code().equals(status)) {
                stat.setSuccess(stat.getSuccess() + 1);
            } else if (DeliveryStatus.FAILED.code().equals(status)) {
                stat.setFailed(stat.getFailed() + 1);
            }
        }
        return new ArrayList<>(grouped.values());
    }
}
