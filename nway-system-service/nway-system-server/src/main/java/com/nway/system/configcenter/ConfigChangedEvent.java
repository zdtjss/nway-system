package com.nway.system.configcenter;

import org.springframework.context.ApplicationEvent;

import java.util.Set;

/**
 * 配置变更事件（进程内）。
 * <p>
 * 快照 hash 或生效源变化后发布，供企业微信 accessToken、外部认证 HttpClient、
 * AI Agent 缓存等运行期缓存按需失效。
 *
 * @author nway
 */
public class ConfigChangedEvent extends ApplicationEvent {

    private final String configSource;
    private final String hash;
    private final Set<String> changedKeys;

    public ConfigChangedEvent(Object source, String configSource, String hash, Set<String> changedKeys) {
        super(source);
        this.configSource = configSource;
        this.hash = hash;
        this.changedKeys = changedKeys == null ? Set.of() : Set.copyOf(changedKeys);
    }

    public String getConfigSource() {
        return configSource;
    }

    public String getHash() {
        return hash;
    }

    public Set<String> getChangedKeys() {
        return changedKeys;
    }
}
