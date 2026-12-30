package com.nway.system.configcenter;

/**
 * 配置分类：仅启动配置与运行期配置两种。
 * <ul>
 *   <li>{@link #STARTUP}：启动时从配置文件（application*.yml / 环境变量）读取，运行期只读；</li>
 *   <li>{@link #RUNTIME}：运行时从 DB / Nacos / Apollo 读取，未配置时使用注册表默认值。</li>
 * </ul>
 *
 * @author nway
 */
public enum ConfigScope {

    STARTUP,
    RUNTIME
}
