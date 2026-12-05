package com.nway.system.configcenter;

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

import java.util.Arrays;
import java.util.List;

/**
 * 环境变量读取工具：按注册表 key 读取 Spring Environment。
 * <p>
 * 仅用于默认值展示与“从环境导入”，不作为可切换的配置源。
 *
 * @author nway
 */
public final class EnvConfigSource {

    private EnvConfigSource() {
    }

    /**
     * 读取 Environment 中的配置值；列表类型统一转为逗号分隔字符串。
     *
     * @return null 表示 Environment 未提供该 key
     */
    public static String read(Environment environment, ConfigKeyDefinition definition) {
        String key = definition.key();
        if (definition.type() == ConfigValueType.LIST) {
            List<String> bound = null;
            try {
                bound = Binder.get(environment)
                        .bind(key, Bindable.listOf(String.class))
                        .orElse(null);
            } catch (Exception e) {
                // 非常规写法（如带空格的折叠字符串）绑定失败时回退按逗号拆分
                bound = null;
            }
            if (bound == null) {
                String raw = environment.getProperty(key);
                if (raw == null) {
                    return null;
                }
                bound = Arrays.asList(raw.split(ConfigKeyRegistry.LIST_SEPARATOR));
            }
            return String.join(ConfigKeyRegistry.LIST_SEPARATOR,
                    bound.stream().map(String::trim).filter(item -> !item.isEmpty()).toList());
        }
        return environment.getProperty(key);
    }
}
