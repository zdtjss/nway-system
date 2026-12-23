package com.nway.system.message.application;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.common.tenant.TenantUtil;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 消息模块租户与身份辅助：
 * <ul>
 *   <li>有效发送租户：普通用户/普通管理员为当前租户或工作租户；平台管理员限于授权租户；超管可显式指定目标租户；</li>
 *   <li>管理端查看/操作校验：按可管理租户/工作租户判定。</li>
 * </ul>
 */
@Component
public class MessageTenantSupport {

    /**
     * 解析管理端用户的有效发送租户。
     */
    public String effectiveTenant(String requestedTenantCode) {
        LoginUser user = requireLogin();
        String requested = StringUtils.trimToNull(requestedTenantCode);
        if (user.isSuperAdmin()) {
            String tenant = requested;
            if (tenant == null && StringUtils.isNotBlank(user.getCurrentWorkTenantCode())) {
                tenant = user.getCurrentWorkTenantCode();
            }
            tenant = StringUtils.defaultIfBlank(tenant, user.getTenantCode());
            if (StringUtils.isBlank(tenant)) {
                throw new NwaySystemException("缺少有效发送租户");
            }
            return tenant;
        }
        if (user.isAdmin()) {
            if (requested != null) {
                boolean own = requested.equals(user.getTenantCode());
                boolean granted = TenantUtil.currentAdminTenantCodes().contains(requested);
                if (!own && !granted) {
                    throw new NwaySystemException(403, "无权限管理该租户：" + requested);
                }
                return requested;
            }
            if (StringUtils.isNotBlank(user.getCurrentWorkTenantCode())) {
                return user.getCurrentWorkTenantCode();
            }
            return user.getTenantCode();
        }
        if (requested != null && !requested.equals(user.getTenantCode())) {
            throw new NwaySystemException(403, "无权限管理该租户：" + requested);
        }
        if (StringUtils.isBlank(user.getTenantCode())) {
            throw new NwaySystemException("缺少有效发送租户");
        }
        return user.getTenantCode();
    }

    /**
     * 校验当前用户能否查看/操作指定租户的消息。
     */
    public void assertCanAccessTenant(String tenantCode) {
        if (TenantUtil.isSuperAdmin()) {
            return;
        }
        List<String> manageable = TenantUtil.currentManageableTenantCodes();
        if (manageable == null || manageable.contains(tenantCode)) {
            return;
        }
        throw new NwaySystemException(403, "无权限访问该租户数据");
    }

    public LoginUser requireLogin() {
        LoginUser user = LoginUserContext.current();
        if (user == null || StringUtils.isBlank(user.getEmployeeId())) {
            throw new NwaySystemException(401, "未登录");
        }
        return user;
    }

    public String currentEmployeeId() {
        return requireLogin().getEmployeeId();
    }
}
