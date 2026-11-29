package com.nway.system.openplatform.web.open;

import com.nway.system.authorization.service.decision.AuthzBundleService;
import com.nway.system.common.web.Result;
import com.nway.system.openplatform.service.OpenBundleScopeGuard;
import com.nway.system.openplatform.web.context.OpenAppContext;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 开放平台：权限策略查询 API。
 * <p>
 * 供子应用通过应用 Token 鉴权后调用，获取用户在本应用的权限策略。
 * <p>
 * 应用身份取自开放平台 Token（appCode），只能查询自身应用的策略，
 * 不信任任何请求头或请求参数中的应用标识。
 */
@RestController
@RequestMapping("open/permission")
public class OpenPermissionController {

    @Autowired
    private AuthzBundleService authzBundleService;

    @Autowired
    private OpenBundleScopeGuard bundleScopeGuard;

    /**
     * 拉取用户在本应用（Token appCode）下的策略包：版本 + 资源动作 + 数据谓词。
     * <p>
     * 外部 SDK 按版本缓存；ETag 等于版本，{@code If-None-Match} 命中同版本时返回 304，
     * 避免每次 TTL 过期都重新传输并解析整包。
     */
    @GetMapping("bundle")
    public org.springframework.http.ResponseEntity<Result<AuthzBundleService.Bundle>> bundle(
            @RequestParam String employeeId,
            @RequestHeader(value = "If-None-Match", required = false) String ifNoneMatch) {
        String appCode = currentAppCode();
        if (StringUtils.isBlank(appCode)) {
            return org.springframework.http.ResponseEntity.ok(
                    Result.ok(new AuthzBundleService.Bundle(0, null, List.of())));
        }
        // 目标工号必须落在应用的查询范围内；不通过时返回空包，不泄露目标是否存在
        OpenBundleScopeGuard.ScopeDecision decision =
                bundleScopeGuard.check(OpenAppContext.get(), employeeId);
        if (!decision.allowed()) {
            return org.springframework.http.ResponseEntity.ok(
                    Result.ok(new AuthzBundleService.Bundle(0, appCode, List.of())));
        }
        AuthzBundleService.Bundle bundle = authzBundleService.bundle(
                employeeId, appCode, decision.allowSuperAdminWildcard());
        String etag = String.valueOf(bundle.version());
        var builder = org.springframework.http.ResponseEntity.ok()
                .eTag(etag);
        if (matchesEtag(ifNoneMatch, etag)) {
            return org.springframework.http.ResponseEntity.status(304).eTag(etag).build();
        }
        return builder.body(Result.ok(bundle));
    }

    /** 比较 If-None-Match 与当前版本（兼容强/弱验证器与引号差异）。 */
    private static boolean matchesEtag(String ifNoneMatch, String etag) {
        if (StringUtils.isBlank(ifNoneMatch)) {
            return false;
        }
        for (String candidate : ifNoneMatch.split(",")) {
            String normalized = candidate.trim();
            if (normalized.startsWith("W/")) {
                normalized = normalized.substring(2);
            }
            normalized = StringUtils.strip(normalized, "\"");
            if ("*".equals(normalized) || etag.equals(normalized)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 从开放平台 Token 上下文获取当前应用编码。
     */
    private String currentAppCode() {
        OpenAppContext.OpenAppInfo appInfo = OpenAppContext.get();
        if (appInfo == null || StringUtils.isBlank(appInfo.getAppCode())) {
            return null;
        }
        return appInfo.getAppCode();
    }
}
