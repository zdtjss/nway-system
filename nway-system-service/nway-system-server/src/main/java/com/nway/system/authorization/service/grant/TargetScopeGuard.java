package com.nway.system.authorization.service.grant;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.identity.dao.RoleDao;
import com.nway.system.identity.dao.SysPositionDao;
import com.nway.system.identity.dao.UserDao;
import com.nway.system.identity.entity.Role;
import com.nway.system.identity.entity.SysPosition;
import com.nway.system.identity.entity.User;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * 目标主体租户范围守卫。
 * <p>
 * 任何按主体 ID（角色/用户/岗位/应用/资源）读取授权、变更记录的入口，必须先解析目标租户
 * 并校验调用方读取范围，再查数据。不存在与无权限统一返回 404，避免通过错误码差异枚举目标。
 * <p>
 * {@code RESOURCE} 目标（资源级变更留痕）不承载租户归属，仅超级管理员可读。
 *
 * @author nway
 */
@Component
public class TargetScopeGuard {

    private final RoleDao roleDao;
    private final UserDao userDao;
    private final SysPositionDao positionDao;

    public TargetScopeGuard(RoleDao roleDao, UserDao userDao, SysPositionDao positionDao) {
        this.roleDao = roleDao;
        this.userDao = userDao;
        this.positionDao = positionDao;
    }

    /**
     * 校验调用方可读取目标主体；返回目标租户编码（RESOURCE 返回 null）。
     *
     * @throws NwaySystemException 目标不存在或无权读取（统一 404，避免存在性泄露）
     */
    public String assertCanReadSubject(String subjectType, String subjectId) {
        String type = normalize(subjectType);
        if ("RESOURCE".equals(type)) {
            if (!TenantUtil.isSuperAdmin()) {
                throw new NwaySystemException(404, "目标不存在");
            }
            return null;
        }
        String tenant = resolveSubjectTenant(type, subjectId);
        if (TenantUtil.isSuperAdmin()) {
            return tenant;
        }
        if (StringUtils.isBlank(tenant)) {
            throw new NwaySystemException(404, "目标不存在");
        }
        // public 为全租户只读共享：读授权/诊断不要求 public 写管理授权
        if (TenantUtil.PUBLIC_TENANT_CODE.equals(tenant)) {
            return tenant;
        }
        List<String> readable = TenantUtil.currentTenantCodesForIsolation();
        if (readable != null && !readable.contains(tenant)) {
            throw new NwaySystemException(404, "目标不存在");
        }
        return tenant;
    }

    /**
     * 解析主体归属租户（跨租户查询，避免被调用方租户过滤影响）。
     *
     * @return 租户编码；主体不存在/类型不支持返回 null
     */
    public String resolveSubjectTenant(String subjectType, String subjectId) {
        String type = normalize(subjectType);
        if (StringUtils.isBlank(subjectId)) {
            return null;
        }
        return TenantUtil.callAsSystem(() -> switch (type) {
            case "ROLE" -> {
                Role role = roleDao.queryById(subjectId);
                yield role == null ? null : role.getTenantCode();
            }
            case "USER" -> {
                User user = userDao.getByEmployeeId(subjectId);
                yield user == null ? null : user.getTenantCode();
            }
            case "POSITION" -> {
                SysPosition position = positionDao.queryById(subjectId);
                yield position == null ? null : position.getTenantCode();
            }
            case "APP" -> TenantUtil.PUBLIC_TENANT_CODE;
            default -> null;
        });
    }

    private static String normalize(String subjectType) {
        return StringUtils.upperCase(StringUtils.trimToEmpty(subjectType), Locale.ROOT);
    }
}
