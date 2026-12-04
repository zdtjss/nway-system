package com.nway.system.configcenter;

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ENV 配置源：按注册表 key 读取 Spring Environment。
 * <p>
 * 只读源。列表类型的 YAML 列表通过 Binder 绑定，环境变量中的逗号分隔值同样兼容。
 *
 * @author nway
 */
@Component
public class EnvConfigSource implements ConfigSource {

    private final Environment environment;

    public EnvConfigSource(Environment environment) {
        this.environment = environment;
    }

    @Override
    public String type() {
        return "env";
    }

    @Override
    public String displayName() {
        return "环境变量";
    }

    @Override
    public Map<String, String> load() {
        Map<String, String> values = new LinkedHashMap<>();
        for (ConfigKeyDefinition definition : ConfigKeyRegistry.all()) {
            String value = read(environment, definition);
            if (value != null) {
                values.put(definition.key(), value);
            }
        }
        return values;
    }

    @Override
    public boolean writable() {
        return false;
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
