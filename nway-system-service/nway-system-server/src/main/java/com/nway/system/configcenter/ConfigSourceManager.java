package com.nway.system.configcenter;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 配置源管理器。
 * <p>
 * 配置源在启动时由配置文件中的 {@code nway.config.source} 固定为 db / apollo / nacos 之一，运行期不再切换：
 * <ul>
 *   <li>启动加载失败时标记未加载并写入告警，由轮询继续重试；</li>
 *   <li>DB 保存后由保存方 afterCommit 调用 {@link #reloadAndPublish()} 广播 hash；</li>
 *   <li>其它实例收到广播后比对 hash 重载，60 秒轮询兜底。</li>
 * </ul>
 *
 * @author nway
 */
@Slf4j
@Component
public class ConfigSourceManager {

    public static final String SOURCE_DB = "db";

    private final Map<String, ConfigSource> sources;
    private final Environment environment;
    private final ApplicationEventPublisher eventPublisher;
    private final ConfigChangePublisher changePublisher;

    private volatile ConfigSnapshot snapshot = new ConfigSnapshot(Map.of(), "", SOURCE_DB, Instant.now());
    private volatile String activeType = SOURCE_DB;
    private volatile Boolean available;
    private volatile String warning;
    private volatile boolean initialized;
    /** 是否成功加载过快照；false 表示初始化仅完成尝试，后续轮询继续重试 */
    private volatile boolean loaded;

    /**
     * 按 {@link ConfigSource} SPI 自动收集 db/apollo/nacos。
     */
    public ConfigSourceManager(List<ConfigSource> sourceList,
                               Environment environment,
                               ApplicationEventPublisher eventPublisher,
                               ConfigChangePublisher changePublisher) {
        this.sources = Collections.unmodifiableMap(sourceMap(sourceList));
        this.environment = environment;
        this.eventPublisher = eventPublisher;
        this.changePublisher = changePublisher;
    }

    /**
     * 固定 db 在前的顺序，保证状态页展示稳定。
     */
    private static Map<String, ConfigSource> sourceMap(List<ConfigSource> sourceList) {
        Map<String, ConfigSource> map = new LinkedHashMap<>();
        if (sourceList != null) {
            sourceList.stream()
                    .filter(source -> SOURCE_DB.equals(source.type()))
                    .forEach(source -> map.put(source.type(), source));
            sourceList.stream()
                    .filter(source -> !SOURCE_DB.equals(source.type()))
                    .forEach(source -> map.put(source.type(), source));
        }
        return map;
    }

    /**
     * 首次加载：由 {@link NwayConfigService} 在 {@code @PostConstruct} 调用，保证 Web 端口开放前完成。
     */
    public synchronized void initialize() {
        if (initialized) {
            return;
        }
        try {
            loadInitial();
        } finally {
            initialized = true;
        }
    }

    /**
     * 启动加载：配置源由 nway.config.source 固定；失败时标记未加载并写入告警，由轮询继续重试。
     */
    private void loadInitial() {
        String configured = normalize(environment.getProperty("nway.config.source", SOURCE_DB));
        if (configured == null) {
            log.warn("配置项 nway.config.source 值非法，回退使用 db");
            configured = SOURCE_DB;
        }
        activeType = configured;
        try {
            apply(load(currentSource()), false);
            markLoadSuccess();
            loaded = true;
        } catch (Exception e) {
            loaded = false;
            markLoadFailure(e, true);
        }
        log.info("配置中心初始化完成 source={} hash={} loaded={}", activeType, snapshot.hash(), loaded);
    }

    public ConfigSnapshot snapshot() {
        if (!initialized) {
            initialize();
        }
        return snapshot;
    }

    public boolean isInitialized() {
        return initialized;
    }

    /** 当前固定配置源类型（db / apollo / nacos），不触发远程可用性探测。 */
    public String activeType() {
        if (!initialized) {
            initialize();
        }
        return activeType;
    }

    public ConfigSourceStatus status() {
        if (!initialized) {
            initialize();
        }
        ConfigSource active = currentSource();
        return new ConfigSourceStatus(activeType, active.displayName(), snapshot.hash(),
                snapshot.loadedAt(), currentAvailable(), warning, loaded);
    }

    /**
     * 重新加载当前源并按需发布进程内事件。
     */
    public synchronized ConfigSourceStatus reload() {
        initialize();
        try {
            apply(load(currentSource()), false);
            markLoadSuccess();
            loaded = true;
        } catch (Exception e) {
            markLoadFailure(e, false);
            throw e;
        }
        return status();
    }

    /**
     * DB 写入事务提交后调用：重新加载 + 广播 hash。
     */
    public synchronized ConfigSourceStatus reloadAndPublish() {
        initialize();
        ConfigSnapshot next;
        try {
            next = load(currentSource());
        } catch (Exception e) {
            markLoadFailure(e, false);
            throw e;
        }
        markLoadSuccess();
        loaded = true;
        apply(next, false);
        changePublisher.publish(next.source(), next.hash());
        return status();
    }

    /**
     * 60 秒轮询兜底：Redis 广播丢失时仍能收敛；初始化加载失败时继续重试。
     */
    @Scheduled(fixedDelay = 60_000L, initialDelay = 60_000L)
    public synchronized void poll() {
        if (!initialized) {
            return;
        }
        if (!loaded) {
            loadInitial();
            return;
        }
        try {
            reloadIfChanged();
        } catch (Exception e) {
            markLoadFailure(e, false);
        }
    }

    /**
     * hash 未变化时跳过重载；运行期加载失败保留最后快照并写入告警。
     */
    public synchronized void reloadIfChanged() {
        if (!initialized) {
            return;
        }
        ConfigSnapshot next;
        try {
            next = load(currentSource());
        } catch (Exception e) {
            markLoadFailure(e, false);
            return;
        }
        markLoadSuccess();
        loaded = true;
        if (!Objects.equals(next.hash(), snapshot.hash()) || !Objects.equals(next.source(), snapshot.source())) {
            apply(next, false);
        }
    }

    /**
     * 收到其它实例广播：配置源已固定，仅当 hash 变化时重载本地快照。
     */
    public synchronized void onBroadcast(String source, String hash) {
        if (!initialized) {
            return;
        }
        if (source != null && !source.equals(activeType)) {
            log.warn("收到其它实例配置源广播 source={}，本实例启动固定为 {}，忽略该广播", source, activeType);
            return;
        }
        if (hash != null && hash.equals(snapshot.hash())) {
            return;
        }
        reloadIfChanged();
    }

    /**
     * 当前生效值（已解密），供管理页展示。
     */
    public ConfigSnapshot currentSnapshot() {
        return snapshot();
    }

    private void markLoadFailure(Exception e, boolean initial) {
        available = false;
        warning = "配置源 " + activeType + (initial ? " 加载失败，等待轮询重试：" : " 运行期加载失败，已保留最后快照：")
                + e.getMessage();
        log.warn(warning);
    }

    private void markLoadSuccess() {
        available = true;
        warning = null;
    }

    private boolean currentAvailable() {
        if (!Boolean.TRUE.equals(available)) {
            return false;
        }
        ConfigSource source = currentSource();
        return SOURCE_DB.equals(source.type()) || source.available();
    }

    private ConfigSource currentSource() {
        return sources.getOrDefault(activeType, sources.get(SOURCE_DB));
    }

    private ConfigSnapshot load(ConfigSource source) {
        Map<String, String> values = source.load();
        Map<String, String> immutable = new HashMap<>(values);
        return new ConfigSnapshot(immutable, hash(values), source.type(), Instant.now());
    }

    private void apply(ConfigSnapshot next, boolean forceEvent) {
        ConfigSnapshot old = snapshot;
        boolean changed = forceEvent
                || !Objects.equals(old.hash(), next.hash())
                || !Objects.equals(old.source(), next.source());
        snapshot = next;
        // 首次加载发生在 NwayConfigService 的 @PostConstruct 中，此时其它监听 Bean 可能尚未创建，
        // 不发布事件，避免启动期触发监听器实例化；运行期变更才通知缓存失效。
        if (changed && initialized) {
            eventPublisher.publishEvent(new ConfigChangedEvent(this, next.source(), next.hash(),
                    changedKeys(old, next)));
        }
    }

    private static Set<String> changedKeys(ConfigSnapshot old, ConfigSnapshot next) {
        Set<String> keys = new LinkedHashSet<>(old.keys());
        keys.addAll(next.keys());
        Set<String> changed = new LinkedHashSet<>();
        for (String key : keys) {
            if (!Objects.equals(old.get(key), next.get(key))) {
                changed.add(key);
            }
        }
        return changed;
    }

    private static String hash(Map<String, String> values) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            values.entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> {
                        digest.update(entry.getKey().getBytes(StandardCharsets.UTF_8));
                        digest.update((byte) 0);
                        String value = entry.getValue();
                        if (value != null) {
                            digest.update(value.getBytes(StandardCharsets.UTF_8));
                        }
                        digest.update((byte) 0);
                    });
            byte[] bytes = digest.digest();
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("配置快照 hash 计算失败", e);
        }
    }

    private String normalize(String type) {
        if (type == null) {
            return SOURCE_DB;
        }
        String value = type.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) {
            return SOURCE_DB;
        }
        return sources.containsKey(value) ? value : null;
    }
}
