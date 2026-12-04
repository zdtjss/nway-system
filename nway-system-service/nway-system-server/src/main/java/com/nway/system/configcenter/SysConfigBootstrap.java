package com.nway.system.configcenter;

import com.nway.spring.jdbc.annotation.Table;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 配置中心引导配置（当前配置源选择）。
 * <p>
 * 独立于 {@code sys_config_item}：配置源本身属于启动/引导配置，不能由运行期覆盖值决定，
 * 否则切换源后重启会回到 yml 默认值。
 *
 * @author nway
 */
@Data
@Table("sys_config_bootstrap")
public class SysConfigBootstrap {

    private String configKey;

    private String configValue;

    private LocalDateTime updatedTime;
}
