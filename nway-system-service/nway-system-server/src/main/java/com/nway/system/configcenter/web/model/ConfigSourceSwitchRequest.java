package com.nway.system.configcenter.web.model;

/**
 * 切换配置源。
 *
 * @param source db / apollo / nacos
 * @author nway
 */
public record ConfigSourceSwitchRequest(String source) {
}
