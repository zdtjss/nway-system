package com.nway.system.configcenter;

import java.util.Map;

/**
 * 配置源 SPI。
 * <p>
 * 本批实现 DB / ENV；后续批次按同一接口接入 Apollo / Nacos，不改调用点。
 *
 * @author nway
 */
public interface ConfigSource {

    /** 源类型：db / env / apollo / nacos */
    String type();

    /** 展示名称 */
    String displayName();

    /** 加载当前源的全部覆盖值（敏感值由实现负责解密） */
    Map<String, String> load();

    /** 是否允许在管理页写入（ENV/Apollo/Nacos 只读） */
    boolean writable();

    /**
     * 源当前是否可用；DB 由 {@link ConfigSourceManager} 通过探测结果判断，
     * 远程源（Apollo/Nacos）按需覆盖。
     */
    default boolean available() {
        return true;
    }
}
