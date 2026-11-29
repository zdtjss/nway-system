package com.nway.system.file.service;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.file.entity.SysFile;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 文件对象级 ACL（P1-09）。
 * <p>
 * {@code sys_file.acl_scope}：
 * <ul>
 *   <li>{@code PRIVATE}：仅创建者（默认，新上传）；</li>
 *   <li>{@code TENANT}：同租户可读/下载；</li>
 *   <li>{@code PUBLIC}：任意登录用户可读/下载。</li>
 * </ul>
 * 删除仅创建者或超管；带 bizType/bizId 的文件在业务 ACL 未实现前仅创建者/超管可访问（fail-closed）。
 *
 * @author nway
 */
@Component
public class FileAclService {

    public static final String ACL_PRIVATE = "PRIVATE";
    public static final String ACL_TENANT = "TENANT";
    public static final String ACL_PUBLIC = "PUBLIC";

    /**
     * 读/下载/预览/签票校验。
     */
    public void assertCanRead(SysFile file) {
        LoginUser user = LoginUserContext.current();
        if (user == null) {
            throw new NwaySystemException(401, "未登录");
        }
        if (user.isSuperAdmin() || isCreator(file, user)
                || TenantUtil.SYSTEM_EMPLOYEE_ID.equals(user.getEmployeeId())) {
            // 系统任务（runAsTenant）为可信内部上下文，不按用户对象 ACL 限制
            return;
        }
        if (hasBusinessAcl(file)) {
            // 业务对象 ACL 尚未接入：fail-closed，避免业务单据附件被同租户任意用户读取
            throw new NwaySystemException(403, "文件不存在或无权访问");
        }
        String scope = StringUtils.upperCase(
                StringUtils.defaultIfBlank(file.getAclScope(), ACL_PRIVATE), Locale.ROOT);
        switch (scope) {
            case ACL_PUBLIC -> {
                return;
            }
            case ACL_TENANT -> {
                if (StringUtils.isNotBlank(user.getTenantCode())
                        && user.getTenantCode().equals(file.getTenantCode())) {
                    return;
                }
            }
            default -> {
                // PRIVATE / 未知范围：拒绝
            }
        }
        throw new NwaySystemException(403, "文件不存在或无权访问");
    }

    /**
     * 删除校验：仅创建者或超管。
     */
    public void assertCanDelete(SysFile file) {
        LoginUser user = LoginUserContext.current();
        if (user == null) {
            throw new NwaySystemException(401, "未登录");
        }
        if (user.isSuperAdmin() || isCreator(file, user)
                || TenantUtil.SYSTEM_EMPLOYEE_ID.equals(user.getEmployeeId())) {
            return;
        }
        throw new NwaySystemException(403, "无权删除该文件");
    }

    private static boolean isCreator(SysFile file, LoginUser user) {
        return file != null && StringUtils.isNotBlank(user.getEmployeeId())
                && user.getEmployeeId().equals(file.getCreatorId());
    }

    private static boolean hasBusinessAcl(SysFile file) {
        return file != null && (StringUtils.isNotBlank(file.getBizType())
                || StringUtils.isNotBlank(file.getBizId()));
    }
}
