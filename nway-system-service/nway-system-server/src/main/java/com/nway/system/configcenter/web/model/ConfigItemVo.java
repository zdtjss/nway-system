package com.nway.system.configcenter.web.model;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/**
 * 配置中心列表项。
 *
 * @param configKey       配置键
 * @param configName      配置名称
 * @param configGroup     分组
 * @param valueType       值类型
 * @param effectiveValue  生效值（敏感项掩码）
 * @param effectiveSource 生效来源：启动配置为 config / default；运行期配置为 db / apollo / nacos / default
 * @param valueConfigured 是否已配置生效值（敏感项用于展示“已配置/未配置”）
 * @param sensitive       是否敏感
 * @param editable        是否允许运行期修改
 * @param restartRequired 是否重启生效
 * @param remark          说明
 * @param version         覆盖项乐观锁版本
 * @param overridden      是否已有 DB 覆盖
 * @param modifiedTime    覆盖项修改时间
 * @author nway
 */
public record ConfigItemVo(
        String configKey,
        String configName,
        String configGroup,
        String valueType,
        String effectiveValue,
        String effectiveSource,
        boolean valueConfigured,
        boolean sensitive,
        boolean editable,
        boolean restartRequired,
        String remark,
        Long version,
        boolean overridden,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8") LocalDateTime modifiedTime) {
}
