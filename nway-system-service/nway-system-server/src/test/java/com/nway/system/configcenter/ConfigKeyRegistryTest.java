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
    @DisplayName("A 类启动配置与 JWT 密钥为只读")
    void readOnlyKeys() {
        ConfigKeyRegistry.all().stream()
                .filter(definition -> ConfigKeyRegistry.GROUP_STARTUP.equals(definition.group()))
                .forEach(definition -> assertThat(definition.editable()).isFalse());

        assertThat(ConfigKeyRegistry.get("nway.jwt.secret").editable()).isFalse();
        assertThat(ConfigKeyRegistry.get("nway.jwt.secret").sensitive()).isTrue();
        assertThat(ConfigKeyRegistry.get("nway.jwt.open-secret").editable()).isFalse();
        assertThat(ConfigKeyRegistry.get("nway.jwt.open-secret").sensitive()).isTrue();
    }

    @Test
    @DisplayName("审计排除路径包含配置中心，避免通用审计重复")
    void auditExcludesConfigCenter() {
        assertThat(ConfigKeyRegistry.get("nway.audit.exclude-paths").defaultValue())
                .contains("/configCenter");
    }

    @Test
    @DisplayName("DB 恢复自动切回开关已注册")
    void autoRecoverRegistered() {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get("nway.config.auto-recover");
        assertThat(definition).isNotNull();
        assertThat(definition.editable()).isFalse();
        assertThat(definition.defaultValue()).isEqualTo("true");
    }
}
