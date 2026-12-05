package com.nway.system.configcenter;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * 配置快照：某一时刻某一配置源的全部覆盖值。
 * <p>
 * 不可变对象；hash 只由 key/value 计算，用于多实例间比对是否需要重载。
 *
 * @param values   覆盖值（敏感项已解密）
 * @param hash     内容哈希
 * @param source   配置源类型：db / apollo / nacos
 * @param loadedAt 加载时间
 * @author nway
 */
public record ConfigSnapshot(Map<String, String> values, String hash, String source, Instant loadedAt) {

    public ConfigSnapshot {
        values = values == null ? Map.of() : Map.copyOf(values);
    }

    public boolean contains(String key) {
        return values.containsKey(key);
    }

    public String get(String key) {
        return values.get(key);
    }

    public Set<String> keys() {
        return values.keySet();
    }
}
