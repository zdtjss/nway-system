package com.nway.system.configcenter;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * DB 配置源：读取 {@code sys_config_item} 中生效中的覆盖值。
 * <p>
 * 只接受注册表内且允许运行期修改的 key；敏感值按 {@link ConfigCipher} 解密。
 * 表不存在或访问失败时由 {@link ConfigSourceManager} 回退 ENV，不阻断启动。
 *
 * @author nway
 */
@Slf4j
@Component
public class DbConfigSource implements ConfigSource {

    private final SysConfigItemDao configItemDao;
    private final ConfigCipher configCipher;

    public DbConfigSource(SysConfigItemDao configItemDao, ConfigCipher configCipher) {
        this.configItemDao = configItemDao;
        this.configCipher = configCipher;
    }

    @Override
    public String type() {
        return "db";
    }

    @Override
    public String displayName() {
        return "数据库";
    }

    @Override
    public Map<String, String> load() {
        List<SysConfigItem> items = configItemDao.listUsing();
        Map<String, String> values = new LinkedHashMap<>();
        for (SysConfigItem item : items) {
            ConfigKeyDefinition definition = ConfigKeyRegistry.get(item.getConfigKey());
            // A 类启动配置不允许被 DB 覆盖；未注册 key 一律忽略，避免绕过白名单
            if (definition == null || !definition.editable()) {
                continue;
            }
            String value = item.getConfigValue();
            if (value == null) {
                continue;
            }
            boolean sensitive = definition.sensitive() || Boolean.TRUE.equals(item.getSensitive());
            if (sensitive && configCipher.isEncrypted(value)) {
                try {
                    value = configCipher.decrypt(value);
                } catch (Exception e) {
                    log.error("配置项解密失败，已跳过该覆盖值 key={}：{}", item.getConfigKey(), e.getMessage());
                    continue;
                }
            }
            values.put(definition.key(), value);
        }
        return values;
    }

    @Override
    public boolean writable() {
        return true;
    }
}
