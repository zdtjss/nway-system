package com.nway.system.configcenter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.env.Environment;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 配置源固定、广播重载、持久化与 DB 故障恢复。
 */
class ConfigSourceManagerTest {

    private static final String SOURCE_APOLLO = "apollo";

    private DbConfigSource dbSource;
    private ConfigSource apolloSource;
    private Environment environment;
    private ApplicationEventPublisher eventPublisher;
    private ConfigChangePublisher changePublisher;
    private ConfigSourceManager manager;

    @BeforeEach
    void setUp() {
        dbSource = mock(DbConfigSource.class);
        apolloSource = mock(ConfigSource.class);
        environment = mock(Environment.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        changePublisher = mock(ConfigChangePublisher.class);

        when(dbSource.type()).thenReturn(ConfigSourceManager.SOURCE_DB);
        when(dbSource.displayName()).thenReturn("数据库");
        when(dbSource.load()).thenReturn(Map.of("nway.jwt.expire-millis", "1000"));
        when(apolloSource.type()).thenReturn(SOURCE_APOLLO);
        when(apolloSource.displayName()).thenReturn("Apollo");
        when(apolloSource.load()).thenReturn(Map.of("nway.jwt.expire-millis", "2000"));
        when(environment.getProperty("nway.config.source", ConfigSourceManager.SOURCE_DB))
                .thenReturn(ConfigSourceManager.SOURCE_DB);

        manager = newManager();
    }

    private ConfigSourceManager newManager() {
        return new ConfigSourceManager(List.of(dbSource, apolloSource), environment, eventPublisher,
                changePublisher);
    }

    @Test
    @DisplayName("配置源在启动时由 nway.config.source 固定")
    void usesConfiguredSourceAtStartup() {
        when(environment.getProperty("nway.config.source", ConfigSourceManager.SOURCE_DB))
                .thenReturn(SOURCE_APOLLO);
        manager = newManager();

        manager.initialize();

        assertThat(manager.status().source()).isEqualTo(SOURCE_APOLLO);
        assertThat(manager.snapshot().get("nway.jwt.expire-millis")).isEqualTo("2000");
        verify(dbSource, never()).load();
    }

    @Test
    @DisplayName("配置源非法时回退 db")
    void invalidSourceFallsBackToDb() {
        when(environment.getProperty("nway.config.source", ConfigSourceManager.SOURCE_DB))
                .thenReturn("unknown");

        manager.initialize();

        assertThat(manager.status().source()).isEqualTo(ConfigSourceManager.SOURCE_DB);
        assertThat(manager.status().loaded()).isTrue();
    }

    @Test
    @DisplayName("广播仅在同源且 hash 变化时重载")
    void broadcastReloadsWhenHashDiffers() {
        manager.initialize();
        when(dbSource.load()).thenReturn(Map.of("nway.jwt.expire-millis", "3000"));

        manager.onBroadcast(ConfigSourceManager.SOURCE_DB, "other-hash");

        assertThat(manager.snapshot().get("nway.jwt.expire-millis")).isEqualTo("3000");
    }

    @Test
    @DisplayName("广播配置源与本地固定源不一致时忽略")
    void broadcastIgnoresDifferentSource() {
        manager.initialize();

        manager.onBroadcast(SOURCE_APOLLO, "other-hash");

        assertThat(manager.status().source()).isEqualTo(ConfigSourceManager.SOURCE_DB);
        verify(apolloSource, never()).load();
    }

    @Test
    @DisplayName("DB 保存后重载并广播 source/hash")
    void reloadAndPublishBroadcasts() {
        manager.initialize();

        ConfigSourceStatus status = manager.reloadAndPublish();

        assertThat(status.source()).isEqualTo(ConfigSourceManager.SOURCE_DB);
        verify(changePublisher).publish(eq(ConfigSourceManager.SOURCE_DB), anyString());
    }

    @Test
    @DisplayName("启动时 DB 失败：标记未加载并告警，轮询恢复后转为已加载")
    void marksUnloadedWhenDbFailsAndRetries() {
        when(dbSource.load())
                .thenThrow(new IllegalStateException("db down"))
                .thenReturn(Map.of("nway.jwt.expire-millis", "1000"));

        manager.initialize();

        ConfigSourceStatus failed = manager.status();
        assertThat(failed.loaded()).isFalse();
        assertThat(failed.available()).isFalse();
        assertThat(failed.warning()).contains("加载失败");

        manager.poll();

        ConfigSourceStatus recovered = manager.status();
        assertThat(recovered.loaded()).isTrue();
        assertThat(recovered.available()).isTrue();
        assertThat(recovered.source()).isEqualTo(ConfigSourceManager.SOURCE_DB);
    }

    @Test
    @DisplayName("运行期 DB 故障标记不可用并告警，恢复后清除")
    void reflectsRuntimeDbFailureAndRecovery() {
        manager.initialize();
        when(dbSource.load())
                .thenThrow(new IllegalStateException("db lost"))
                .thenReturn(Map.of("nway.jwt.expire-millis", "1000"));

        manager.poll();

        ConfigSourceStatus failed = manager.status();
        assertThat(failed.available()).isFalse();
        assertThat(failed.warning()).contains("运行期加载失败");
        assertThat(failed.hash()).isNotBlank();

        manager.poll();

        ConfigSourceStatus recovered = manager.status();
        assertThat(recovered.available()).isTrue();
        assertThat(recovered.warning()).isNull();
    }
}
