package com.nway.system.configcenter;

import com.nway.system.common.exception.NwaySystemException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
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
 * 负责启动引导、配置源切换、快照重载与一致性：
 * <ul>
 *   <li>DB 表不可用时回退 ENV，不阻断启动；</li>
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
    public static final String SOURCE_ENV = "env";

    private final Map<String, ConfigSource> sources;
    private final Environment environment;
    private final ApplicationEventPublisher eventPublisher;
    private final ConfigChangePublisher changePublisher;
    private final ConfigBootstrapDao bootstrapDao;

    private volatile ConfigSnapshot snapshot = new ConfigSnapshot(Map.of(), "", SOURCE_ENV, Instant.now());
    private volatile String activeType = SOURCE_ENV;
    private volatile Boolean dbAvailable;
    private volatile String warning;
    private volatile boolean fallbackToEnv;
    private volatile boolean initialized;
    /** 是否成功加载过快照；false 表示初始化仅完成尝试，后续轮询继续重试 */
    private volatile boolean loaded;
    /** 运行期加载失败标记，恢复后清除对应告警 */
    private volatile boolean runtimeFailure;

    public ConfigSourceManager(EnvConfigSource envConfigSource,
                               DbConfigSource dbConfigSource,
                               Environment environment,
                               ApplicationEventPublisher eventPublisher,
                               ConfigChangePublisher changePublisher,
                               ConfigBootstrapDao bootstrapDao) {
        this(sourceMap(List.of(envConfigSource, dbConfigSource)), environment, eventPublisher,
                changePublisher, bootstrapDao);
    }

    /**
     * 生产构造器：按 {@link ConfigSource} SPI 自动收集 db/env/apollo/nacos。
     */
    @org.springframework.beans.factory.annotation.Autowired
    public ConfigSourceManager(List<ConfigSource> sourceList,
                               Environment environment,
                               ApplicationEventPublisher eventPublisher,
                               ConfigChangePublisher changePublisher,
                               ConfigBootstrapDao bootstrapDao) {
        this(sourceMap(sourceList), environment, eventPublisher, changePublisher, bootstrapDao);
    }

    private ConfigSourceManager(Map<String, ConfigSource> sources,
                                Environment environment,
                                ApplicationEventPublisher eventPublisher,
                                ConfigChangePublisher changePublisher,
                                ConfigBootstrapDao bootstrapDao) {
        this.sources = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(sources));
        this.environment = environment;
        this.eventPublisher = eventPublisher;
        this.changePublisher = changePublisher;
        this.bootstrapDao = bootstrapDao;
    }

    /**
     * 固定 db/env 在前的顺序，保证状态页展示稳定。
     */
    private static Map<String, ConfigSource> sourceMap(List<ConfigSource> sourceList) {
        Map<String, ConfigSource> map = new LinkedHashMap<>();
        if (sourceList != null) {
            sourceList.stream()
                    .filter(source -> SOURCE_DB.equals(source.type()))
                    .forEach(source -> map.put(source.type(), source));
            sourceList.stream()
                    .filter(source -> SOURCE_ENV.equals(source.type()))
                    .forEach(source -> map.put(source.type(), source));
            sourceList.stream()
                    .filter(source -> !SOURCE_DB.equals(source.type()) && !SOURCE_ENV.equals(source.type()))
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
     * 启动加载：失败时区分「已加载」与「仅尝试」，失败原因写入 warning 并由轮询重试。
     */
    private void loadInitial() {
        String persisted = persistedSource();
        String configured = persisted != null ? normalize(persisted)
                : normalize(environment.getProperty("nway.config.source", SOURCE_DB));
        if (configured == null) {
            log.warn("配置项 nway.config.source 值非法，回退使用 db");
            configured = SOURCE_DB;
        }
        if (SOURCE_DB.equals(configured)) {
            try {
                activeType = SOURCE_DB;
                apply(load(sources.get(SOURCE_DB)), false);
                dbAvailable = true;
                warning = null;
                fallbackToEnv = false;
                runtimeFailure = false;
                loaded = true;
            } catch (Exception e) {
                String message = "DB 配置源不可用，已回退 ENV：" + e.getMessage();
                log.warn(message);
                activeType = SOURCE_ENV;
                dbAvailable = false;
                fallbackToEnv = true;
                loaded = applyEnvFallback(message);
            }
        } else {
            // ENV/Apollo/Nacos：启动时直接加载所选源；不可用则回退 ENV，避免配置中心阻断启动
            try {
                activeType = configured;
                apply(load(sources.get(configured)), false);
                dbAvailable = null;
                warning = null;
                fallbackToEnv = false;
                runtimeFailure = false;
                loaded = true;
            } catch (Exception e) {
                String message = "配置源 " + configured + " 不可用，已回退 ENV：" + e.getMessage();
                log.warn(message);
                activeType = SOURCE_ENV;
                dbAvailable = null;
                fallbackToEnv = false;
                loaded = applyEnvFallback(message);
            }
        }
        log.info("配置中心初始化完成 source={} hash={} loaded={}", activeType, snapshot.hash(), loaded);
    }

    /**
     * ENV 兜底加载；ENV 也失败时保留空快照并写入告警，等待下一次轮询重试。
     */
    private boolean applyEnvFallback(String cause) {
        try {
            apply(load(sources.get(SOURCE_ENV)), false);
            warning = cause;
            runtimeFailure = false;
            return true;
        } catch (Exception envError) {
            warning = cause + "；ENV 回退加载失败：" + envError.getMessage();
            log.error("配置中心初始化失败：{}", warning);
            return false;
        }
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

    public ConfigSourceStatus status() {
        if (!initialized) {
            initialize();
        }
        ConfigSource active = currentSource();
        List<ConfigSourceStatus.SourceInfo> infos = sources.values().stream()
                .map(source -> new ConfigSourceStatus.SourceInfo(
                        source.type(), source.displayName(), available(source), source.writable()))
                .toList();
        return new ConfigSourceStatus(activeType, active.displayName(), snapshot.hash(),
                snapshot.loadedAt(), dbAvailable, warning, loaded, infos);
    }

    /**
     * 重新加载当前源并按需发布进程内事件。
     */
    public synchronized ConfigSourceStatus reload() {
        initialize();
        try {
            apply(load(currentSource()), false);
            markLoadSuccess();
        } catch (Exception e) {
            markLoadFailure(e);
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
            markLoadFailure(e);
            throw e;
        }
        markLoadSuccess();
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
            if (fallbackToEnv) {
                probeDbRecovery();
            } else {
                reloadIfChanged();
            }
        } catch (Exception e) {
            markLoadFailure(e);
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
            markLoadFailure(e);
            return;
        }
        markLoadSuccess();
        if (!Objects.equals(next.hash(), snapshot.hash()) || !Objects.equals(next.source(), snapshot.source())) {
            apply(next, false);
        }
    }

    /**
     * 运行期加载失败：保留最后快照（不回退 ENV），DB 源标记不可用并写入告警。
     */
    private void markLoadFailure(Exception e) {
        runtimeFailure = true;
        if (SOURCE_DB.equals(activeType)) {
            dbAvailable = false;
        }
        warning = "配置源 " + activeType + " 运行期加载失败，已保留最后快照：" + e.getMessage();
        log.warn(warning);
    }

    /**
     * 运行期加载恢复：清除故障告警并恢复 DB 可用标记。
     */
    private void markLoadSuccess() {
        if (runtimeFailure) {
            runtimeFailure = false;
            warning = null;
        }
        if (SOURCE_DB.equals(activeType)) {
            dbAvailable = true;
        }
    }

    /**
     * 收到其它实例广播：先跟随源切换（目标源可用时），再按 hash 重载。
     */
    public synchronized void onBroadcast(String source, String hash) {
        if (source != null && !source.equals(activeType)) {
            ConfigSource target = sources.get(source);
            if (target == null) {
                log.warn("收到未知配置源广播 source={}，保持当前源 {}", source, activeType);
            } else {
                try {
                    ConfigSnapshot next = load(target);
                    activeType = source;
                    if (SOURCE_DB.equals(source)) {
                        dbAvailable = true;
                    }
                    warning = null;
                    fallbackToEnv = false;
                    runtimeFailure = false;
                    loaded = true;
                    apply(next, false);
                    log.info("跟随其它实例切换配置源 source={} hash={}", source, next.hash());
                } catch (Exception e) {
                    if (SOURCE_DB.equals(source)) {
                        dbAvailable = false;
                        runtimeFailure = true;
                        warning = "跟随配置源切换失败 source=" + source + "：" + e.getMessage();
                    }
                    log.warn("跟随配置源切换失败 source={}，保持当前源 {}：{}", source, activeType, e.getMessage());
                }
            }
        }
        if (hash != null && hash.equals(snapshot.hash())) {
            return;
        }
        reloadIfChanged();
    }

    /**
     * 切换配置源。
     * <p>
     * db/env 可即时切换；apollo/nacos 需在启动时已完成连接参数绑定，
     * 未配置或不可达时返回 409 并提示补齐参数后重启。
     */
    public synchronized ConfigSourceStatus switchSource(String type) {
        initialize();
        if (type == null || type.isBlank()) {
            throw new NwaySystemException("配置源不能为空（已注册：" + sources.keySet() + "）");
        }
        String target = normalize(type);
        ConfigSource source = target == null ? null : sources.get(target);
        if (source == null) {
            throw new NwaySystemException("不支持的配置源：" + type + "（已注册：" + sources.keySet() + "）");
        }
        ConfigSnapshot next;
        try {
            next = load(source);
        } catch (Exception e) {
            if (SOURCE_DB.equals(target)) {
                dbAvailable = false;
            }
            if (SOURCE_DB.equals(target)) {
                throw new NwaySystemException("切换配置源失败：" + e.getMessage());
            }
            throw new NwaySystemException(409,
                    "配置源 " + target + " 未就绪，需补齐连接参数并重启：" + e.getMessage());
        }
        activeType = target;
        if (SOURCE_DB.equals(target)) {
            dbAvailable = true;
        }
        warning = null;
        fallbackToEnv = false;
        runtimeFailure = false;
        loaded = true;
        apply(next, false);
        persistSource(target);
        changePublisher.publish(target, next.hash());
        log.info("配置源已切换为 {} hash={}，已广播", target, next.hash());
        return status();
    }

    /**
     * 当前生效值（已解密），供管理页展示。
     */
    public ConfigSnapshot currentSnapshot() {
        return snapshot();
    }

    /**
     * 读取持久化的配置源选择；表不存在时回退 yml 默认值。
     */
    private String persistedSource() {
        try {
            return bootstrapDao.get(ConfigBootstrapDao.KEY_ACTIVE_SOURCE);
        } catch (Exception e) {
            log.warn("读取配置源引导配置失败，使用 nway.config.source：{}", e.getMessage());
            return null;
        }
    }

    /**
     * 持久化配置源选择；失败只告警，不阻断切换（内存与广播仍然生效）。
     */
    private void persistSource(String source) {
        try {
            bootstrapDao.save(ConfigBootstrapDao.KEY_ACTIVE_SOURCE, source);
        } catch (Exception e) {
            log.warn("持久化配置源失败 source={}：{}", source, e.getMessage());
        }
    }

    /**
     * DB 回退 ENV 后探测恢复：默认自动切回并广播，可配置关闭。
     */
    private void probeDbRecovery() {
        try {
            ConfigSnapshot db = load(sources.get(SOURCE_DB));
            dbAvailable = true;
            loaded = true;
            runtimeFailure = false;
            boolean autoRecover = Boolean.parseBoolean(
                    environment.getProperty("nway.config.auto-recover", "true"));
            if (autoRecover) {
                activeType = SOURCE_DB;
                fallbackToEnv = false;
                warning = null;
                apply(db, false);
                persistSource(SOURCE_DB);
                changePublisher.publish(SOURCE_DB, db.hash());
                log.info("DB 配置源已恢复，自动切回 db 并广播 hash={}", db.hash());
            } else {
                fallbackToEnv = false;
                warning = "DB 配置源已恢复，可手动切换到 db";
                log.info(warning);
            }
        } catch (Exception e) {
            dbAvailable = false;
        }
    }

    private ConfigSource currentSource() {
        return sources.getOrDefault(activeType, sources.get(SOURCE_ENV));
    }

    private boolean available(ConfigSource source) {
        if (SOURCE_DB.equals(source.type())) {
            return Boolean.TRUE.equals(dbAvailable);
        }
        return source.available();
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
