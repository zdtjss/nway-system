package com.nway.system.configcenter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.env.Environment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 配置源切换、广播跟随、持久化与 DB 恢复探测。
 */
class ConfigSourceManagerTest {

    private EnvConfigSource envSource;
    private DbConfigSource dbSource;
    private Environment environment;
    private ApplicationEventPublisher eventPublisher;
    private ConfigChangePublisher changePublisher;
    private ConfigBootstrapDao bootstrapDao;
    private ConfigSourceManager manager;

    @BeforeEach
    void setUp() {
        envSource = mock(EnvConfigSource.class);
        dbSource = mock(DbConfigSource.class);
        environment = mock(Environment.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        changePublisher = mock(ConfigChangePublisher.class);
        bootstrapDao = mock(ConfigBootstrapDao.class);

        when(envSource.type()).thenReturn(ConfigSourceManager.SOURCE_ENV);
        when(envSource.displayName()).thenReturn("环境变量");
        when(envSource.load()).thenReturn(Map.of("nway.jwt.expire-millis", "2000"));
        when(dbSource.type()).thenReturn(ConfigSourceManager.SOURCE_DB);
        when(dbSource.displayName()).thenReturn("数据库");
        when(dbSource.load()).thenReturn(Map.of("nway.jwt.expire-millis", "1000"));
        when(environment.getProperty("nway.config.source", ConfigSourceManager.SOURCE_DB))
                .thenReturn(ConfigSourceManager.SOURCE_DB);
        when(environment.getProperty("nway.config.auto-recover", "true")).thenReturn("true");

        manager = new ConfigSourceManager(envSource, dbSource, environment, eventPublisher,
                changePublisher, bootstrapDao);
    }

    @Test
    @DisplayName("切换源后持久化并广播 source/hash")
    void switchSourcePersistsAndBroadcasts() {
        manager.initialize();

        ConfigSourceStatus status = manager.switchSource(ConfigSourceManager.SOURCE_ENV);

        assertThat(status.source()).isEqualTo(ConfigSourceManager.SOURCE_ENV);
        verify(bootstrapDao).save(ConfigBootstrapDao.KEY_ACTIVE_SOURCE, ConfigSourceManager.SOURCE_ENV);
        verify(changePublisher).publish(eq(ConfigSourceManager.SOURCE_ENV), anyString());
    }

    @Test
    @DisplayName("收到广播后跟随切换配置源")
    void broadcastFollowsSource() {
        manager.initialize();

        manager.onBroadcast(ConfigSourceManager.SOURCE_ENV, "some-hash");

        assertThat(manager.status().source()).isEqualTo(ConfigSourceManager.SOURCE_ENV);
    }

    @Test
    @DisplayName("目标源不可用时保持当前源")
    void broadcastKeepsSourceWhenTargetUnavailable() {
        when(environment.getProperty("nway.config.source", ConfigSourceManager.SOURCE_DB))
                .thenReturn(ConfigSourceManager.SOURCE_ENV);
        manager = new ConfigSourceManager(envSource, dbSource, environment, eventPublisher,
                changePublisher, bootstrapDao);
        when(dbSource.load()).thenThrow(new IllegalStateException("db down"));
        manager.initialize();

        manager.onBroadcast(ConfigSourceManager.SOURCE_DB, "some-hash");

        assertThat(manager.status().source()).isEqualTo(ConfigSourceManager.SOURCE_ENV);
    }

    @Test
    @DisplayName("DB 回退 ENV 后轮询探测恢复并自动切回")
    void autoRecoverAfterDbFallback() {
        when(dbSource.load())
                .thenThrow(new IllegalStateException("db down"))
                .thenReturn(Map.of("nway.jwt.expire-millis", "1000"));
        manager.initialize();
        assertThat(manager.status().source()).isEqualTo(ConfigSourceManager.SOURCE_ENV);

        manager.poll();

        assertThat(manager.status().source()).isEqualTo(ConfigSourceManager.SOURCE_DB);
        verify(changePublisher).publish(eq(ConfigSourceManager.SOURCE_DB), anyString());
    }

    @Test
    @DisplayName("启动时 DB/ENV 均失败：标记未加载并告警，轮询恢复后转为已加载")
    void marksUnloadedWhenAllSourcesFailAndRetries() {
        when(dbSource.load())
                .thenThrow(new IllegalStateException("db down"))
                .thenReturn(Map.of("nway.jwt.expire-millis", "1000"));
        when(envSource.load()).thenThrow(new IllegalStateException("env down"));

        manager.initialize();

        ConfigSourceStatus failed = manager.status();
        assertThat(failed.loaded()).isFalse();
        assertThat(failed.warning()).contains("ENV 回退加载失败");

        manager.poll();

        ConfigSourceStatus recovered = manager.status();
        assertThat(recovered.loaded()).isTrue();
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
        assertThat(failed.dbAvailable()).isFalse();
        assertThat(failed.warning()).contains("运行期加载失败");
        assertThat(failed.hash()).isNotBlank();

        manager.poll();

        ConfigSourceStatus recovered = manager.status();
        assertThat(recovered.dbAvailable()).isTrue();
        assertThat(recovered.warning()).isNull();
    }

    @Test
    @DisplayName("持久化的源优先于 yml 默认值")
    void persistedSourceWins() {
        when(bootstrapDao.get(ConfigBootstrapDao.KEY_ACTIVE_SOURCE))
                .thenReturn(ConfigSourceManager.SOURCE_ENV);

        manager.initialize();

        assertThat(manager.status().source()).isEqualTo(ConfigSourceManager.SOURCE_ENV);
        verify(dbSource, never()).load();
    }
}
