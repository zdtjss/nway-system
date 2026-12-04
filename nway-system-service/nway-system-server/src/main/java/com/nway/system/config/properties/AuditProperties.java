package com.nway.system.config.properties;

import com.nway.system.configcenter.NwayConfigService;
import lombok.Data;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 审计日志配置属性。
 * <p>
 * 排除路径支持运行期热更；字段值仅作为启动默认值。
 *
 * @author nway
 */
@Data
@Component
@ConfigurationProperties(prefix = "nway.audit")
public class AuditProperties {

    private static final String KEY_EXCLUDE_PATHS = "nway.audit.exclude-paths";

    /** 排除审计记录的路径（如高频轮询接口） */
    private Set<String> excludePaths = Set.of("/message/polling", "/login/refresh", "/open/token", "/configCenter");

    @Autowired(required = false)
    private NwayConfigService configService;

    public Set<String> getExcludePaths() {
        return configService == null ? excludePaths
                : configService.getSet(KEY_EXCLUDE_PATHS, excludePaths);
    }
}
