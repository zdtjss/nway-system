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
 * 配置读取规则：启动配置只读配置文件，运行期配置只读运行时源快照 + 注册表默认值。
 */
class NwayConfigServiceTest {

    @Test
    @DisplayName("运行期配置快照优先于注册表默认值，忽略 Environment")
    void runtimeSnapshotWins() {
        ConfigSourceManager manager = mock(ConfigSourceManager.class);
        when(manager.snapshot()).thenReturn(snapshot(Map.of(
                "nway.tenant.quota.internal-qps", "7",
                "nway.audit.exclude-paths", "/a,/b")));
        Environment environment = mock(Environment.class);
        when(environment.getProperty("nway.tenant.quota.internal-qps")).thenReturn("99");

        NwayConfigService service = new NwayConfigService(manager, environment);

        assertThat(service.getInt("nway.tenant.quota.internal-qps")).isEqualTo(7);
        assertThat(service.getList("nway.audit.exclude-paths")).containsExactly("/a", "/b");
        assertThat(service.effectiveSource("nway.tenant.quota.internal-qps")).isEqualTo("db");
    }

    @Test
    @DisplayName("运行期配置缺失时使用注册表默认值，不回退 Environment")
    void runtimeMissingUsesRegistryDefault() {
        ConfigSourceManager manager = mock(ConfigSourceManager.class);
        when(manager.snapshot()).thenReturn(snapshot(Map.of()));
        Environment environment = mock(Environment.class);
        when(environment.getProperty("nway.login.external.enabled")).thenReturn("true");

        NwayConfigService service = new NwayConfigService(manager, environment);

        assertThat(service.getBoolean("nway.login.external.enabled")).isFalse();
        assertThat(service.getString("nway.login.external.enabled")).isEqualTo("false");
        assertThat(service.effectiveSource("nway.login.external.enabled")).isEqualTo("default");
    }

    @Test
    @DisplayName("启动配置只读配置文件，不受运行时快照影响")
    void startupReadsEnvironmentOnly() {
        ConfigSourceManager manager = mock(ConfigSourceManager.class);
        when(manager.snapshot()).thenReturn(snapshot(Map.of("spring.mail.host", "snapshot-host")));
        Environment environment = mock(Environment.class);
        when(environment.getProperty("spring.mail.host")).thenReturn("smtp.example.com");

        NwayConfigService service = new NwayConfigService(manager, environment);

        assertThat(service.getString("spring.mail.host")).isEqualTo("smtp.example.com");
        assertThat(service.effectiveSource("spring.mail.host")).isEqualTo("config");
    }

    @Test
    @DisplayName("未注册 key 兼容读取 Environment 与显式默认值")
    void unregisteredKeyFallsBackToEnvironmentThenDefault() {
        ConfigSourceManager manager = mock(ConfigSourceManager.class);
        when(manager.snapshot()).thenReturn(snapshot(Map.of()));
        Environment environment = mock(Environment.class);
        when(environment.getProperty("custom.key")).thenReturn("env-value");

        NwayConfigService service = new NwayConfigService(manager, environment);

        assertThat(service.getString("custom.key", "fallback")).isEqualTo("env-value");
        assertThat(service.getInt("not.registered.key", 11)).isEqualTo(11);
    }

    @Test
    @DisplayName("生效来源：运行期为 db/default，启动配置为 config/default")
    void effectiveSource() {
        ConfigSourceManager manager = mock(ConfigSourceManager.class);
        when(manager.snapshot()).thenReturn(snapshot(Map.of("nway.jwt.expire-millis", "1000")));
        Environment environment = mock(Environment.class);
        when(environment.getProperty("spring.mail.host")).thenReturn("smtp.example.com");

        NwayConfigService service = new NwayConfigService(manager, environment);

        assertThat(service.effectiveSource("nway.jwt.expire-millis")).isEqualTo("db");
        assertThat(service.effectiveSource("nway.file.storage-type")).isEqualTo("default");
        assertThat(service.effectiveSource("spring.mail.host")).isEqualTo("config");
        assertThat(service.effectiveSource("server.port")).isEqualTo("default");
    }

    @Test
    @DisplayName("集合读取：注册表默认值优先，未注册 key 使用显式默认值")
    void setReads() {
        ConfigSourceManager manager = mock(ConfigSourceManager.class);
        when(manager.snapshot()).thenReturn(snapshot(Map.of()));
        NwayConfigService service = new NwayConfigService(manager, mock(Environment.class));

        assertThat(service.getSet("nway.audit.exclude-paths"))
                .contains("/message/polling", "/login/refresh", "/open/token", "/configCenter");
        assertThat(service.getSet("not.registered.key", Set.of("/x"))).containsExactly("/x");
    }

    private static ConfigSnapshot snapshot(Map<String, String> values) {
        return new ConfigSnapshot(values, "hash", "db", Instant.now());
    }
}
