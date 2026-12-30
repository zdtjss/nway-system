package com.nway.system.configcenter;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 运行期配置读取入口。
 * <p>
 * 配置只有两类：
 * <ul>
 *   <li>启动配置：只从配置文件（Environment）读取，缺失时取注册表默认值；</li>
 *   <li>运行期配置：只从活跃配置源快照（DB / Nacos / Apollo）读取，缺失时取注册表默认值。</li>
 * </ul>
 * 运行期配置不再回退配置文件 / 环境变量，注册表默认值是唯一内置默认值，保证管理页展示值与业务实际使用值一致。
 *
 * @author nway
 */
@Slf4j
@Service
public class NwayConfigService {

    /** 管理页对敏感项“不修改”的占位值 */
    public static final String UNCHANGED = "__UNCHANGED__";

    public static final String SOURCE_CONFIG = "config";
    public static final String SOURCE_DEFAULT = "default";

    private final ConfigSourceManager configSourceManager;
    private final Environment environment;

    public NwayConfigService(ConfigSourceManager configSourceManager, Environment environment) {
        this.configSourceManager = configSourceManager;
        this.environment = environment;
    }

    /**
     * 首次加载必须在 Web 端口开放前完成，故放在 {@code @PostConstruct}，不得使用 ApplicationRunner。
     */
    @PostConstruct
    public void initialize() {
        configSourceManager.initialize();
    }

    public String getString(String key) {
        return getString(key, null);
    }

    public String getString(String key, String defaultValue) {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get(key);
        if (definition == null) {
            String env = environment.getProperty(key);
            return env != null ? env : defaultValue;
        }
        if (definition.startup()) {
            String env = EnvConfigSource.read(environment, definition);
            if (env != null) {
                return env;
            }
        } else {
            String value = configSourceManager.snapshot().get(key);
            if (value != null) {
                return value;
            }
        }
        return definition.defaultValue() != null ? definition.defaultValue() : defaultValue;
    }

    public int getInt(String key) {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get(key);
        int fallback = 0;
        if (definition != null && definition.defaultValue() != null && !definition.defaultValue().isBlank()) {
            try {
                fallback = Integer.parseInt(definition.defaultValue().trim());
            } catch (NumberFormatException ignored) {
                // 注册表默认值非法时回退 0
            }
        }
        return getInt(key, fallback);
    }

    public int getInt(String key, int defaultValue) {
        String value = getString(key, null);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            log.warn("配置项 {} 不是合法整数（{}），使用默认值 {}", key, value, defaultValue);
            return defaultValue;
        }
    }

    public long getLong(String key) {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get(key);
        long fallback = 0L;
        if (definition != null && definition.defaultValue() != null && !definition.defaultValue().isBlank()) {
            try {
                fallback = Long.parseLong(definition.defaultValue().trim());
            } catch (NumberFormatException ignored) {
                // 注册表默认值非法时回退 0
            }
        }
        return getLong(key, fallback);
    }

    public long getLong(String key, long defaultValue) {
        String value = getString(key, null);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            log.warn("配置项 {} 不是合法长整数（{}），使用默认值 {}", key, value, defaultValue);
            return defaultValue;
        }
    }

    public boolean getBoolean(String key) {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get(key);
        boolean fallback = definition != null && "true".equalsIgnoreCase(definition.defaultValue());
        return getBoolean(key, fallback);
    }

    public boolean getBoolean(String key, boolean defaultValue) {
        String value = getString(key, null);
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "true", "1", "yes", "on" -> true;
            case "false", "0", "no", "off" -> false;
            default -> {
                log.warn("配置项 {} 不是合法布尔值（{}），使用默认值 {}", key, value, defaultValue);
                yield defaultValue;
            }
        };
    }

    public List<String> getList(String key) {
        return getList(key, List.of());
    }

    public List<String> getList(String key, List<String> defaultValue) {
        String value = getString(key, null);
        if (value != null) {
            return parseList(value);
        }
        return defaultValue == null ? List.of() : defaultValue;
    }

    public Set<String> getSet(String key) {
        return new LinkedHashSet<>(getList(key));
    }

    public Set<String> getSet(String key, Set<String> defaultValue) {
        return new LinkedHashSet<>(getList(key, defaultValue == null ? List.of() : new ArrayList<>(defaultValue)));
    }

    /**
     * 配置项当前生效来源：启动配置为 config / default，运行期配置为 db / apollo / nacos / default。
     */
    public String effectiveSource(String key) {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get(key);
        if (definition == null) {
            return environment.containsProperty(key) ? SOURCE_CONFIG : SOURCE_DEFAULT;
        }
        if (definition.startup()) {
            return EnvConfigSource.read(environment, definition) != null ? SOURCE_CONFIG : SOURCE_DEFAULT;
        }
        ConfigSnapshot snapshot = configSourceManager.snapshot();
        return snapshot.contains(key) ? snapshot.source() : SOURCE_DEFAULT;
    }

    private static List<String> parseList(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        List<String> items = new ArrayList<>();
        for (String item : value.split("[,，\\n]")) {
            String trimmed = item.trim();
            if (!trimmed.isEmpty()) {
                items.add(trimmed);
            }
        }
        return List.copyOf(items);
    }
}
