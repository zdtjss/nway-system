package com.nway.system.message.application.send;

import com.nway.system.common.security.LoginUser;
import com.nway.system.message.domain.MessageChannel;
import com.nway.system.message.domain.SenderType;
import com.nway.system.openplatform.web.context.OpenAppContext;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 发送者上下文：发送者身份只由服务端认证上下文派生，不接受客户端传入。
 *
 * @param senderType      发送主体类型
 * @param senderId        发送者标识（管理端为工号、开放平台为 appCode、内部服务为令牌主体）
 * @param senderName      发送者名称
 * @param tenantCode      有效发送租户（一消息一租户）
 * @param allowedChannels 允许使用的渠道（null 表示不做渠道白名单限制，仅受渠道开关限制）
 * @param grantedScopes   开放平台应用已授权 scope（仅开放平台使用）
 */
public record SenderContext(
        SenderType senderType,
        String senderId,
        String senderName,
        String tenantCode,
        Set<MessageChannel> allowedChannels,
        Set<String> grantedScopes) {

    public static SenderContext user(LoginUser user, String tenantCode) {
        return new SenderContext(SenderType.USER, user.getEmployeeId(),
                user.getRealName() == null ? user.getEmployeeId() : user.getRealName(),
                tenantCode, null, null);
    }

    public static SenderContext open(OpenAppContext.OpenAppInfo appInfo) {
        String appCode = appInfo.getAppCode();
        String appName = appInfo.getAppName() == null || appInfo.getAppName().isBlank()
                ? appCode : appInfo.getAppName();
        Set<String> scopes = appInfo.getGrantedScopes() == null
                ? Set.of() : new LinkedHashSet<>(appInfo.getGrantedScopes());
        return new SenderContext(SenderType.OPEN, appCode, appName, appInfo.getTenantCode(), null, scopes);
    }

    public static SenderContext internal(LoginUser user, Set<MessageChannel> allowedChannels) {
        String senderId = user.getEmployeeId();
        String senderName = user.getRealName() == null || user.getRealName().isBlank()
                ? senderId : user.getRealName();
        return new SenderContext(SenderType.INTERNAL, senderId, senderName, user.getTenantCode(),
                allowedChannels, null);
    }
}
