package com.nway.system.configcenter;

import com.nway.system.common.exception.NwaySystemException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.env.Environment;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 配置源切换、广播跟随、持久化与 DB 故障恢复。
 */
class ConfigSourceManagerTest {

    private static final String SOURCE_APOLLO = "apollo";

    private DbConfigSource dbSource;
    private ConfigSource apolloSource;
    private Environment environment;
    private ApplicationEventPublisher eventPublisher;
    private ConfigChangePublisher changePublisher;
    private ConfigBootstrapDao bootstrapDao;
    private ConfigSourceManager manager;

    @BeforeEach
    void setUp() {
        dbSource = mock(DbConfigSource.class);
        apolloSource = mock(ConfigSource.class);
        environment = mock(Environment.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        changePublisher = mock(ConfigChangePublisher.class);
        bootstrapDao = mock(ConfigBootstrapDao.class);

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
                changePublisher, bootstrapDao);
    }

    @Test
    @DisplayName("切换源后持久化并广播 source/hash")
    void switchSourcePersistsAndBroadcasts() {
        manager.initialize();

        ConfigSourceStatus status = manager.switchSource(SOURCE_APOLLO);

        assertThat(status.source()).isEqualTo(SOURCE_APOLLO);
        verify(bootstrapDao).save(ConfigBootstrapDao.KEY_ACTIVE_SOURCE, SOURCE_APOLLO);
        verify(changePublisher).publish(eq(SOURCE_APOLLO), anyString());
    }

    @Test
    @DisplayName("收到广播后跟随切换配置源")
    void broadcastFollowsSource() {
        manager.initialize();

        manager.onBroadcast(SOURCE_APOLLO, "some-hash");

        assertThat(manager.status().source()).isEqualTo(SOURCE_APOLLO);
    }

    @Test
    @DisplayName("目标源不可用时保持当前源")
    void broadcastKeepsSourceWhenTargetUnavailable() {
        when(environment.getProperty("nway.config.source", ConfigSourceManager.SOURCE_DB))
                .thenReturn(SOURCE_APOLLO);
        when(dbSource.load()).thenThrow(new IllegalStateException("db down"));
        manager = newManager();
        manager.initialize();

        manager.onBroadcast(ConfigSourceManager.SOURCE_DB, "some-hash");

        assertThat(manager.status().source()).isEqualTo(SOURCE_APOLLO);
    }

    @Test
    @DisplayName("未注册的配置源不可切换")
    void rejectsUnknownSource() {
        manager.initialize();

        assertThatThrownBy(() -> manager.switchSource("env"))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("不支持的配置源");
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
        assertThat(failed.dbAvailable()).isFalse();
        assertThat(failed.warning()).contains("加载失败");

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
        when(bootstrapDao.get(ConfigBootstrapDao.KEY_ACTIVE_SOURCE)).thenReturn(SOURCE_APOLLO);
        manager = newManager();

        manager.initialize();

        assertThat(manager.status().source()).isEqualTo(SOURCE_APOLLO);
        verify(dbSource, never()).load();
    }
}
