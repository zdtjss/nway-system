package com.nway.system.configcenter;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.file.support.FileStorageRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 配置值校验：范围、枚举、URL、扩展名与 multipart 上限。
 */
class ConfigValueValidatorTest {

    private NwayConfigService configService;
    private FileStorageRegistry fileStorageRegistry;
    private ConfigValueValidator validator;

    @BeforeEach
    void setUp() {
        configService = mock(NwayConfigService.class);
        fileStorageRegistry = mock(FileStorageRegistry.class);
        validator = new ConfigValueValidator(configService, fileStorageRegistry);
    }

    @Test
    @DisplayName("扩展名只允许字母数字、不带点")
    void validatesExtensions() {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get("nway.file.allowed-extensions");
        assertThatThrownBy(() -> validator.validate(definition, "jpg,.exe"))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("扩展名不合法");
        assertThatCode(() -> validator.validate(definition, "jpg,png,docx"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("文件大小上限不得超过 multipart 上限")
    void validatesFileMaxSize() {
        when(configService.getString("spring.servlet.multipart.max-file-size")).thenReturn("1MB");
        ConfigKeyDefinition definition = ConfigKeyRegistry.get("nway.file.max-size");

        assertThatThrownBy(() -> validator.validate(definition, String.valueOf(2 * 1024 * 1024)))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("multipart");
        assertThatCode(() -> validator.validate(definition, String.valueOf(1024)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("外部认证地址必须是 http/https 且不含用户信息")
    void validatesBaseUrl() {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get("nway.login.external.base-url");
        assertThatThrownBy(() -> validator.validate(definition, "ftp://example.com"))
                .isInstanceOf(NwaySystemException.class);
        assertThatThrownBy(() -> validator.validate(definition, "http://user:pass@example.com"))
                .isInstanceOf(NwaySystemException.class);
        assertThatCode(() -> validator.validate(definition, "http://localhost:8085/eccp-portal2"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("AI 阈值必须为正数")
    void validatesAiLimits() {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get("nway.ai.limits.display-max-rows");
        assertThatThrownBy(() -> validator.validate(definition, "0"))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("必须大于 0");
    }

    @Test
    @DisplayName("审计排除路径必须以 / 开头")
    void validatesAuditPaths() {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get("nway.audit.exclude-paths");
        assertThatThrownBy(() -> validator.validate(definition, "message/polling"))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("必须以 / 开头");
        assertThatCode(() -> validator.validate(definition, "/message/polling,/configCenter"))
                .doesNotThrowAnyException();
    }
}
