package com.nway.system.configcenter.web.model;

/**
 * 恢复配置默认值（删除 DB 覆盖）。
 *
 * @param configKey 配置键
 * @author nway
 */
public record ConfigResetRequest(String configKey) {
}
