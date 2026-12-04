package com.nway.system.configcenter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 配置读取优先级：活跃源快照 > Environment > 注册表默认值。
 */
class NwayConfigServiceTest {

    @Test
    @DisplayName("快照优先于 Environment 与默认值")
    void snapshotWins() {
        ConfigSourceManager manager = mock(ConfigSourceManager.class);
        when(manager.snapshot()).thenReturn(snapshot(Map.of(
                "nway.tenant.quota.internal-qps", "7",
                "nway.audit.exclude-paths", "/a,/b")));
        Environment environment = mock(Environment.class);
        when(environment.getProperty("nway.tenant.quota.internal-qps")).thenReturn("99");

        NwayConfigService service = new NwayConfigService(manager, environment);

        assertThat(service.getInt("nway.tenant.quota.internal-qps", 1)).isEqualTo(7);
        assertThat(service.getList("nway.audit.exclude-paths")).containsExactly("/a", "/b");
    }

    @Test
    @DisplayName("快照缺失时读取 Environment，再回退默认值")
    void environmentThenDefault() {
        ConfigSourceManager manager = mock(ConfigSourceManager.class);
        when(manager.snapshot()).thenReturn(snapshot(Map.of()));
        Environment environment = mock(Environment.class);
        when(environment.getProperty("nway.message.mail.from")).thenReturn("noreply@example.com");

        NwayConfigService service = new NwayConfigService(manager, environment);

        assertThat(service.getString("nway.message.mail.from")).isEqualTo("noreply@example.com");
        assertThat(service.getInt("not.registered.key", 11)).isEqualTo(11);
        assertThat(service.getBoolean("nway.message.wxwork.corpid", false)).isFalse();
    }

    @Test
    @DisplayName("生效来源：db / env / default")
    void effectiveSource() {
        ConfigSourceManager manager = mock(ConfigSourceManager.class);
        when(manager.snapshot()).thenReturn(snapshot(Map.of("nway.jwt.expire-millis", "1000")));
        Environment environment = mock(Environment.class);
        when(environment.getProperty("nway.message.mail.from")).thenReturn("a@b.com");

        NwayConfigService service = new NwayConfigService(manager, environment);

        assertThat(service.effectiveSource("nway.jwt.expire-millis")).isEqualTo("db");
        assertThat(service.effectiveSource("nway.message.mail.from")).isEqualTo("env");
        assertThat(service.effectiveSource("nway.file.storage-type")).isEqualTo("default");
    }

    @Test
    @DisplayName("集合读取与默认值")
    void setReads() {
        ConfigSourceManager manager = mock(ConfigSourceManager.class);
        when(manager.snapshot()).thenReturn(snapshot(Map.of()));
        NwayConfigService service = new NwayConfigService(manager, mock(Environment.class));

        assertThat(service.getSet("nway.audit.exclude-paths", Set.of("/x")))
                .containsExactly("/x");
    }

    private static ConfigSnapshot snapshot(Map<String, String> values) {
        return new ConfigSnapshot(values, "hash", "db", Instant.now());
    }
}
