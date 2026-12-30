package com.nway.system.configcenter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 配置注册表白名单与分类约束。
 */
class ConfigKeyRegistryTest {

    @Test
    @DisplayName("注册表 key 唯一，且分组/类型不为空")
    void keysAreUniqueAndComplete() {
        assertThat(ConfigKeyRegistry.all()).isNotEmpty();
        assertThat(ConfigKeyRegistry.all().stream().map(ConfigKeyDefinition::key).distinct().count())
                .isEqualTo(ConfigKeyRegistry.all().size());
        ConfigKeyRegistry.all().forEach(definition -> {
            assertThat(definition.name()).isNotBlank();
            assertThat(definition.group()).isNotBlank();
            assertThat(definition.type()).isNotNull();
        });
    }

    @Test
    @DisplayName("启动配置只读，运行期配置可写且默认值唯一")
    void startupReadOnlyAndRuntimeEditable() {
        ConfigKeyRegistry.all().stream()
                .filter(definition -> definition.scope() == ConfigScope.STARTUP)
                .forEach(definition -> {
                    assertThat(definition.editable()).isFalse();
                    assertThat(definition.restartRequired()).isTrue();
                    assertThat(ConfigKeyRegistry.GROUP_STARTUP).isEqualTo(definition.group());
                });
        ConfigKeyRegistry.all().stream()
                .filter(definition -> definition.scope() == ConfigScope.RUNTIME)
                .forEach(definition -> {
                    assertThat(definition.editable()).isTrue();
                    assertThat(definition.restartRequired()).isFalse();
                    assertThat(definition.defaultValue()).isNotNull();
                });

        assertThat(ConfigKeyRegistry.get("nway.jwt.key-source").runtime()).isFalse();
        assertThat(ConfigKeyRegistry.get("nway.jwt.key-set").runtime()).isFalse();
        assertThat(ConfigKeyRegistry.get("nway.jwt.key-set").sensitive()).isTrue();
        assertThat(ConfigKeyRegistry.get("nway.jwt.signing-alg").defaultValue()).isEqualTo("RS256");
        assertThat(ConfigKeyRegistry.get("nway.login.external.enabled").defaultValue()).isEqualTo("false");
        assertThat(ConfigKeyRegistry.isRuntime("nway.login.external.enabled")).isTrue();
        assertThat(ConfigKeyRegistry.isRuntime("server.port")).isFalse();
    }

    @Test
    @DisplayName("审计排除路径包含配置中心，避免通用审计重复")
    void auditExcludesConfigCenter() {
        assertThat(ConfigKeyRegistry.get("nway.audit.exclude-paths").defaultValue())
                .contains("/configCenter");
    }
}
