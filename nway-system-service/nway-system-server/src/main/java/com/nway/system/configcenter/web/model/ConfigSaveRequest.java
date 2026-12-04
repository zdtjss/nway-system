package com.nway.system.configcenter.web.model;

/**
 * 保存配置覆盖值。
 *
 * @param configKey   配置键（必须在注册表内）
 * @param configValue 新值；敏感项留空或 {@code __UNCHANGED__} 表示不修改
 * @param version     列表返回的乐观锁版本
 * @author nway
 */
public record ConfigSaveRequest(String configKey, String configValue, Long version) {
}
