package com.nway.system.identity.domain.auth.impl;

import com.nway.system.identity.service.UserService;
import com.nway.system.identity.service.WebAuthnService;
import com.nway.system.identity.domain.auth.AuthorizationService;
import com.nway.system.identity.web.model.LoginDto;
import com.nway.system.common.security.LoginUser;
import com.nway.system.identity.domain.enums.ClientTypeEnum;
import com.nway.system.identity.domain.enums.LoginTypeEnum;
import com.nway.system.identity.domain.enums.UserStatusEnum;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.enums.ErrorCodeEnum;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.identity.entity.UserBioCredential;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 指纹/面容登录：校验平台本地的 WebAuthn 凭证（服务端验签），与账号密码身份源配置无关。
 */
@Component("bioAuthorization")
public class BioAuthorization implements AuthorizationService {

    @Autowired
    private WebAuthnService webAuthnService;
    @Autowired
    private UserService userService;

    @Override
    public LoginTypeEnum loginType() {
        return LoginTypeEnum.BIO;
    }

    /**
     * 指纹/面容登录
     *
     * @param loginDTO 登录信息
     */
    @Override
    public LoginUser authenticate(LoginDto loginDTO) {
        String clientType = loginDTO.getClientType();
        if (!ClientTypeEnum.PC.getValue().equals(clientType) && !ClientTypeEnum.MOBILE.getValue().equals(clientType)) {
            throw new NwaySystemException("无效客户端类型");
        }
        // 校验 WebAuthn 断言签名（含 challenge、origin、rpIdHash、UV、signCount）
        UserBioCredential credential = webAuthnService.verifyLogin(loginDTO);
        // 登录为匿名路径，生物凭证/用户为全局查询：显式声明系统上下文（fail-closed 下无上下文读不到，
        // 否则租户隔离策略会追加恒假条件，导致面容登录报『无法获取用户信息』）。
        final String employeeId = credential.getEmployeeId();
        LoginUser loginUser = TenantUtil.callAsSystem(() -> userService.getByEmployeeId(employeeId));
        if (loginUser == null) {
            throw new NwaySystemException("无法获取用户信息");
        }
        // bio 登录不传用户名，LoginService 的禁用前置检查会被跳过，此处按实际用户补一次禁用校验
        if (UserStatusEnum.DISABLED.getValue().equalsIgnoreCase(loginUser.getStatus())) {
            throw new NwaySystemException(ErrorCodeEnum.ACCOUNT_LOCKED);
        }
        return loginUser;
    }
}
