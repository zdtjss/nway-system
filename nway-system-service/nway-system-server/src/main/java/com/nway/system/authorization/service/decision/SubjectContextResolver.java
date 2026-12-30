package com.nway.system.authorization.service.decision;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.identity.dao.SysDeptDao;
import com.nway.system.identity.dao.SysUserDeptDao;
import com.nway.system.identity.dao.UserDao;
import com.nway.system.identity.entity.SysDept;
import com.nway.system.identity.entity.SysUserDept;
import com.nway.system.identity.entity.User;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 由登录用户构建决策主体上下文。
 * <p>
 * 关键点：拦截器构造的 {@link LoginUser} 只有 JWT 载荷，没有部门信息；而 DEPT/DEPT_TREE
 * 数据范围必须拿到部门编码。此处按工号回源，合并主部门（sys_user.dept_id）与兼职部门
 * （sys_user_dept）得到并集（60 秒缓存），修掉"数据范围依赖未装载字段导致退化为不过滤"的缺陷。
 */
@Component
public class SubjectContextResolver {

    private final UserDao userDao;
    private final SysDeptDao deptDao;
    private final SysUserDeptDao userDeptDao;

    private final com.github.benmanes.caffeine.cache.Cache<String, List<String>> deptCache =
            Caffeine.newBuilder()
                    .maximumSize(5_000)
                    .expireAfterWrite(Duration.ofMinutes(1))
                    .build();

    public SubjectContextResolver(UserDao userDao, SysDeptDao deptDao, SysUserDeptDao userDeptDao) {
        this.userDao = userDao;
        this.deptDao = deptDao;
        this.userDeptDao = userDeptDao;
    }

    public SubjectContext from(LoginUser user) {
        if (user == null || StringUtils.isBlank(user.getEmployeeId())) {
            return null;
        }
        return new SubjectContext(user.getEmployeeId(), user.getTenantCode(),
                user.getCurrentWorkTenantCode(), user.isSuperAdmin(), deptCodes(user));
    }

    /** 按工号构建（授权诊断用，不依赖当前登录上下文）。 */
    public SubjectContext fromEmployeeId(String employeeId) {
        if (StringUtils.isBlank(employeeId)) {
            return null;
        }
        User user = TenantUtil.callAsSystem(() -> userDao.getByEmployeeId(employeeId));
        if (user == null) {
            return null;
        }
        LoginUser loginUser = new LoginUser();
        loginUser.setEmployeeId(user.getEmployeeId());
        loginUser.setTenantCode(user.getTenantCode());
        loginUser.setSuperAdmin(Boolean.TRUE.equals(user.getIsSuperAdmin()));
        return new SubjectContext(employeeId, user.getTenantCode(), null,
                Boolean.TRUE.equals(user.getIsSuperAdmin()), deptCodes(loginUser));
    }

    private List<String> deptCodes(LoginUser user) {
        // 登录/装配场景已携带全部任职部门编码（主 + 兼），直接取并集，避免多余回源
        if (user.getDeptCodeList() != null && !user.getDeptCodeList().isEmpty()) {
            Set<String> codes = new LinkedHashSet<>();
            if (StringUtils.isNotBlank(user.getMainDeptCode())) {
                codes.add(user.getMainDeptCode());
            }
            for (String code : user.getDeptCodeList()) {
                if (StringUtils.isNotBlank(code)) {
                    codes.add(code);
                }
            }
            if (!codes.isEmpty()) {
                return List.copyOf(codes);
            }
        }
        // JWT 解析出的 LoginUser 只有基础载荷，按工号回源加载主部门 + 兼职部门并集（60 秒缓存）
        return deptCache.get(user.getEmployeeId(), this::loadDeptCodes);
    }

    private List<String> loadDeptCodes(String employeeId) {
        return TenantUtil.callAsSystem(() -> {
            User user = userDao.getByEmployeeId(employeeId);
            Set<String> deptIds = new LinkedHashSet<>();
            if (user != null && StringUtils.isNotBlank(user.getDeptId())) {
                deptIds.add(user.getDeptId());
            }
            List<SysUserDept> userDepts = userDeptDao.queryByEmployee(employeeId);
            if (userDepts != null) {
                for (SysUserDept userDept : userDepts) {
                    if (userDept != null && StringUtils.isNotBlank(userDept.getDeptId())) {
                        deptIds.add(userDept.getDeptId());
                    }
                }
            }
            if (deptIds.isEmpty()) {
                return List.of();
            }
            List<SysDept> depts = deptDao.queryByIds(deptIds);
            if (depts == null || depts.isEmpty()) {
                return List.of();
            }
            Map<String, String> codeById = new LinkedHashMap<>();
            for (SysDept dept : depts) {
                if (dept != null && StringUtils.isNotBlank(dept.getId())
                        && StringUtils.isNotBlank(dept.getDeptCode())) {
                    codeById.putIfAbsent(dept.getId(), dept.getDeptCode());
                }
            }
            // 保持主部门在前，兼职部门按查询顺序在后，并去重
            return deptIds.stream()
                    .map(codeById::get)
                    .filter(StringUtils::isNotBlank)
                    .distinct()
                    .toList();
        });
    }
}
