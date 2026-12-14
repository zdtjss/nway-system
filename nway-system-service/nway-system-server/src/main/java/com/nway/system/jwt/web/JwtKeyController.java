package com.nway.system.jwt.web;

import com.nway.system.authorization.annotation.RequiresPermission;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.common.web.Result;
import com.nway.system.jwt.JwtKeyScope;
import com.nway.system.jwt.JwtKeyService;
import com.nway.system.jwt.web.model.JwtKeyActionRequest;
import com.nway.system.jwt.web.model.JwtKeyStatusVo;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * JWT 密钥管理接口。
 * <p>
 * 仅超管 + {@code sys_jwt_key} 资源；只写不读密钥，审计只记录 kid/version/动作。
 * DB 源可写，ENV 源只读。
 *
 * @author nway
 */
@RequiresPermission(resource = "sys_jwt_key")
@RestController
@RequestMapping("security/jwt/keys")
public class JwtKeyController {

    private final JwtKeyService keyService;

    public JwtKeyController(JwtKeyService keyService) {
        this.keyService = keyService;
    }

    @RequiresPermission(action = "prepare")
    @PostMapping("prepare")
    public Result<JwtKeyStatusVo> prepare(@RequestBody(required = false) JwtKeyActionRequest request) {
        assertSuperAdmin();
        return Result.ok(keyService.prepare(scope(request), alg(request)));
    }

    @RequiresPermission(action = "activate")
    @PostMapping("activate")
    public Result<JwtKeyStatusVo> activate(@RequestBody JwtKeyActionRequest request) {
        assertSuperAdmin();
        return Result.ok(keyService.activate(scope(request), request == null ? null : request.kid(),
                request != null && Boolean.TRUE.equals(request.force())));
    }

    @RequiresPermission(action = "retire")
    @PostMapping("retire")
    public Result<JwtKeyStatusVo> retire(@RequestBody JwtKeyActionRequest request) {
        assertSuperAdmin();
        return Result.ok(keyService.retire(scope(request), request == null ? null : request.kid()));
    }

    @RequiresPermission(action = "emergency_rotate")
    @PostMapping("emergency-rotate")
    public Result<JwtKeyStatusVo> emergencyRotate(@RequestBody(required = false) JwtKeyActionRequest request) {
        assertSuperAdmin();
        return Result.ok(keyService.emergencyRotate(scope(request), alg(request)));
    }

    @RequiresPermission(action = "rollback")
    @PostMapping("rollback")
    public Result<JwtKeyStatusVo> rollback(@RequestBody JwtKeyActionRequest request) {
        assertSuperAdmin();
        return Result.ok(keyService.rollback(scope(request), request == null ? null : request.kid()));
    }

    @RequiresPermission(action = "view")
    @GetMapping("status")
    public Result<JwtKeyStatusVo> status(@RequestParam(required = false) String scope) {
        // 状态包含 kid/版本等敏感运维信息，与写操作一致仅超管可读
        assertSuperAdmin();
        return Result.ok(keyService.status(JwtKeyScope.parse(scope)));
    }

    private static String scope(JwtKeyActionRequest request) {
        return request == null ? "USER" : request.scope();
    }

    private static String alg(JwtKeyActionRequest request) {
        return request == null ? "RS256" : request.alg();
    }

    /**
     * 轮换仅超级管理员可操作。
     */
    private static void assertSuperAdmin() {
        if (!TenantUtil.isSuperAdmin()) {
            throw new NwaySystemException(403, "仅超级管理员可管理 JWT 密钥");
        }
    }
}
