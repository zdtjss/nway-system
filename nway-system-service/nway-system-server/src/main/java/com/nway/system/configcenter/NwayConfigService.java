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
 * 优先级：活跃配置源快照 &gt; Environment &gt; 注册表默认值。
 * 调用点每次读取，保证 DB 修改后无需重启即可生效；A 类启动配置不会进入 DB 快照，
 * 因此始终取 Environment。
 *
 * @author nway
 */
@Slf4j
@Service
public class NwayConfigService {

    /** 管理页对敏感项“不修改”的占位值 */
    public static final String UNCHANGED = "__UNCHANGED__";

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
        ConfigKeyDefinition definition = ConfigKeyRegistry.get(key);
        return getString(key, definition == null ? null : definition.defaultValue());
    }

    public String getString(String key, String defaultValue) {
        String value = configSourceManager.snapshot().get(key);
        if (value != null) {
            return value;
        }
        String env = environmentValue(key);
        return env != null ? env : defaultValue;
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
        ConfigKeyDefinition definition = ConfigKeyRegistry.get(key);
        return getList(key, definition == null ? List.of() : parseList(definition.defaultValue()));
    }

    public List<String> getList(String key, List<String> defaultValue) {
        String value = configSourceManager.snapshot().get(key);
        if (value != null) {
            return parseList(value);
        }
        ConfigKeyDefinition definition = ConfigKeyRegistry.get(key);
        if (definition != null) {
            String env = EnvConfigSource.read(environment, definition);
            if (env != null) {
                return parseList(env);
            }
        }
        return defaultValue == null ? List.of() : defaultValue;
    }

    public Set<String> getSet(String key, Set<String> defaultValue) {
        return new LinkedHashSet<>(getList(key, defaultValue == null ? List.of() : new ArrayList<>(defaultValue)));
    }

    /**
     * 配置项当前生效来源：db / env / default。
     */
    public String effectiveSource(String key) {
        ConfigSnapshot snapshot = configSourceManager.snapshot();
        if (snapshot.contains(key)) {
            return snapshot.source();
        }
        ConfigKeyDefinition definition = ConfigKeyRegistry.get(key);
        if (definition != null && EnvConfigSource.read(environment, definition) != null) {
            return "env";
        }
        return "default";
    }

    /**
     * 读取 Environment 中的原始值（列表统一逗号拼接），供“从环境导入”使用。
     */
    public String environmentValue(String key) {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get(key);
        if (definition == null) {
            return environment.getProperty(key);
        }
        return EnvConfigSource.read(environment, definition);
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
