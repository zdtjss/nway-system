package com.nway.system.authorization.service.grant;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.identity.entity.Role;
import com.nway.system.portal.dao.AppDao;
import com.nway.system.portal.entity.App;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

/**
 * 角色可授权应用范围守卫。
 * <p>
 * 非平台级角色只能持有「角色所属租户可见」的应用资源授权，判定以<b>租户</b>为边界：
 * <ul>
 *   <li>平台级角色（{@code appCode='*'}）：不限制；</li>
 *   <li>其他角色：目标应用归属租户必须是「角色租户 / {@code default} / {@code public}」之一；</li>
 *   <li>其他租户私有应用：拒绝，避免写入"永远不可达"的授权。</li>
 * </ul>
 * 该规则同时供新授权弹窗与旧策略入口使用，保证两条写路径口径一致。
 *
 * @author nway
 */
@Component
public class RoleAppScopeGuard {

    /** 平台级跨应用角色标识 */
    private static final String WILDCARD_APP_CODE = "*";

    private final AppDao appDao;

    public RoleAppScopeGuard(AppDao appDao) {
        this.appDao = appDao;
    }

    /**
     * 校验角色能否在目标应用上持有授权。
     *
     * @param role    目标角色
     * @param appCode 目标应用
     * @throws NwaySystemException 超出角色可授权范围
     */
    public void assertAllowed(Role role, String appCode) {
        if (role == null) {
            throw new NwaySystemException("角色不存在");
        }
        assertAllowed(role.getTenantCode(), role.getAppCode(), appCode);
    }

    /**
     * @param roleTenantCode 角色归属租户
     * @param roleAppCode    角色所属应用；{@code null} 或 {@code *} 表示平台级角色，不限制
     * @param appCode        目标应用
     */
    public void assertAllowed(String roleTenantCode, String roleAppCode, String appCode) {
        if (StringUtils.isBlank(roleAppCode) || WILDCARD_APP_CODE.equals(roleAppCode)) {
            return;
        }
        if (StringUtils.equals(roleAppCode, appCode)) {
            return;
        }
        // 跨租户查询：应用本体可能记在 default（平台）或 public（共享），不能受调用方租户过滤影响
        App app = TenantUtil.callAsSystem(() -> appDao.getByCode(appCode));
        if (app == null) {
            throw new NwaySystemException("应用不存在：" + appCode);
        }
        boolean visibleToRoleTenant = StringUtils.isNotBlank(roleTenantCode)
                && (roleTenantCode.equals(app.getTenantCode())
                || TenantUtil.PUBLIC_TENANT_CODE.equals(app.getTenantCode())
                || TenantUtil.DEFAULT_TENANT_CODE.equals(app.getTenantCode()));
        if (!visibleToRoleTenant) {
            throw new NwaySystemException("应用 " + appCode + " 归属租户 " + app.getTenantCode()
                    + "，不在角色租户 " + roleTenantCode + " 的可授权范围内（本租户 / default / public）");
        }
    }
}
