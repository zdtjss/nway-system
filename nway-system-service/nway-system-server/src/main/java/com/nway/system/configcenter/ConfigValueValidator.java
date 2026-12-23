package com.nway.system.configcenter;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.file.support.FileStorageRegistry;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;

import java.net.URI;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 配置值校验：类型 + 范围 + 枚举 + 正则。
 * <p>
 * 校验从 {@link ConfigCenterService} 下沉，保存与导入共用同一套规则。
 *
 * @author nway
 */
@Component
public class ConfigValueValidator {

    private static final Pattern EXTENSION = Pattern.compile("[A-Za-z0-9]+");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final NwayConfigService configService;
    private final FileStorageRegistry fileStorageRegistry;

    public ConfigValueValidator(NwayConfigService configService, FileStorageRegistry fileStorageRegistry) {
        this.configService = configService;
        this.fileStorageRegistry = fileStorageRegistry;
    }

    public void validate(ConfigKeyDefinition definition, String value) {
        String text = value == null ? "" : value;
        validateType(definition, text);
        validateSpecific(definition, text);
    }

    private void validateType(ConfigKeyDefinition definition, String text) {
        switch (definition.type()) {
            case INT -> parseNumber(definition, text, Integer.MIN_VALUE, Integer.MAX_VALUE);
            case LONG -> parseNumber(definition, text, Long.MIN_VALUE, Long.MAX_VALUE);
            case BOOLEAN -> {
                String lower = text.trim().toLowerCase();
                if (!"true".equals(lower) && !"false".equals(lower)
                        && !"1".equals(lower) && !"0".equals(lower)) {
                    throw new NwaySystemException("配置项 " + definition.key() + " 需要布尔值（true/false）");
                }
            }
            case STRING, LIST -> {
            }
        }
    }

    private void validateSpecific(ConfigKeyDefinition definition, String text) {
        String key = definition.key();
        switch (key) {
            case "nway.jwt.expire-millis" -> {
                if (parseNumber(definition, text, Long.MIN_VALUE, Long.MAX_VALUE) <= 0) {
                    throw new NwaySystemException("Token 有效期必须大于 0");
                }
            }
            case "nway.jwt.refresh-threshold-millis" -> parseNumber(definition, text, 0, Long.MAX_VALUE);
            case "nway.jwt.signing-alg" -> {
                if (!List.of("RS256", "ES256").contains(text)) {
                    throw new NwaySystemException("JWT 签发算法仅支持 RS256/ES256");
                }
            }
            case "nway.jwt.rotation.grace-hours" -> parseNumber(definition, text, 1, 24 * 365L);
            case "nway.jwt.rotation.propagation-wait-seconds" -> parseNumber(definition, text, 0, 86_400L);
            case "nway.jwt.jwks.cache-seconds" -> parseNumber(definition, text, 0, 86_400L);
            case "nway.jwt.jwks.rate-limit-per-minute" -> requirePositive(definition, text);
            case "nway.jwt.max-refresh-count" -> {
                if (parseNumber(definition, text, 0, Integer.MAX_VALUE) < 0) {
                    throw new NwaySystemException("最大续期次数不能小于 0");
                }
            }
            case "nway.login.external.base-url" -> {
                if (!text.isBlank()) {
                    verifyHttpUrl(key, text);
                }
            }
            case "nway.login.external.login-path", "nway.login.external.change-password-path" -> {
                if (!text.startsWith("/")) {
                    throw new NwaySystemException("配置项 " + key + " 必须以 / 开头");
                }
            }
            case "nway.login.external.connect-timeout-millis", "nway.login.external.read-timeout-millis" -> {
                if (parseNumber(definition, text, 1, Integer.MAX_VALUE) <= 0) {
                    throw new NwaySystemException("配置项 " + key + " 必须大于 0");
                }
            }
            case "nway.login.external.token" -> {
                if (text.isBlank()) {
                    throw new NwaySystemException("外部认证内部凭据不能为空");
                }
            }
            case "nway.file.storage-type" -> {
                if (!fileStorageRegistry.supports(text)) {
                    throw new NwaySystemException("存储引擎未注册：" + text);
                }
            }
            case "nway.file.max-size" -> {
                long maxSize = parseNumber(definition, text, 1, Long.MAX_VALUE);
                long multipartMax = multipartMaxBytes();
                if (multipartMax > 0 && maxSize > multipartMax) {
                    throw new NwaySystemException("文件大小上限不能大于 multipart 上限（"
                            + configService.getString("spring.servlet.multipart.max-file-size") + "）");
                }
            }
            case "nway.file.ticket-ttl-seconds" -> parseNumber(definition, text, 0, Long.MAX_VALUE);
            case "nway.file.allowed-extensions" -> validateExtensions(text);
            case "nway.ai.tools.query-batch-max-calls" -> requirePositive(definition, text);
            case "nway.message.mail.from", "nway.message.mail.reply-to" -> {
                if (!text.isBlank() && !EMAIL.matcher(text).matches()) {
                    throw new NwaySystemException("邮件地址格式不正确：" + text);
                }
            }
            case "nway.message.wxwork.agentid", "nway.message.dingtalk.agentid" ->
                    parseNumber(definition, text, 0, Integer.MAX_VALUE);
            case "nway.message.sms.provider" -> {
                if (text.isBlank()) {
                    throw new NwaySystemException("短信供应商实现不能为空");
                }
            }
            case "nway.message.sms.endpoint" -> {
                if (!text.isBlank()) {
                    verifyHttpUrl(key, text);
                }
            }
            case "nway.message.sms.phone-pattern" -> {
                if (text.isBlank()) {
                    throw new NwaySystemException("手机号校验正则不能为空");
                }
                try {
                    Pattern.compile(text);
                } catch (Exception e) {
                    throw new NwaySystemException("手机号校验正则不合法：" + e.getMessage());
                }
            }
            case "nway.message.sms.rate-limit-per-minute", "nway.message.sms.daily-limit",
                 "nway.message.retry.max-retry", "nway.message.send.max-recipients",
                 "nway.message.send.max-title-length", "nway.message.send.max-content-length",
                 "nway.message.dispatch.lease-seconds" -> requirePositive(definition, text);
            case "nway.message.retry.backoff-seconds" -> {
                List<String> items = splitList(text);
                if (items.isEmpty()) {
                    throw new NwaySystemException("重试退避间隔不能为空");
                }
                for (String item : items) {
                    if (parseNumber(definition, item, 1, 86_400L) <= 0) {
                        throw new NwaySystemException("重试退避间隔必须大于 0");
                    }
                }
            }
            case "nway.internal.service.allowed-channels" -> {
                List<String> items = splitList(text);
                if (items.isEmpty()) {
                    throw new NwaySystemException("内部服务允许渠道不能为空");
                }
                for (String item : items) {
                    if (!"*".equals(item)
                            && !List.of("inbox", "sms", "email", "wxwork", "dingtalk", "inner", "inner_pop").contains(item)) {
                        throw new NwaySystemException("内部服务允许渠道包含未知值：" + item);
                    }
                }
            }
            case "nway.ai.search.llm-routing-timeout-ms" -> requirePositive(definition, text);
            case "nway.ai.limits.display-max-rows", "nway.ai.limits.display-max-chars",
                 "nway.ai.limits.analysis-max-chars", "nway.ai.limits.analysis-max-rows",
                 "nway.ai.limits.analysis-max-total", "nway.ai.limits.turn-analysis-max-chars",
                 "nway.ai.export.data-page-size", "nway.ai.export.data-max-rows",
                 "nway.ai.export.data-max-pages", "nway.ai.export.data-max-bytes",
                 "nway.ai.export.docx-max-rows", "nway.ai.export.conversation-max-messages",
                 "nway.ai.export.conversation-max-chars" -> requirePositive(definition, text);
            case "nway.audit.exclude-paths" -> {
                for (String item : splitList(text)) {
                    if (!item.startsWith("/")) {
                        throw new NwaySystemException("审计排除路径必须以 / 开头：" + item);
                    }
                }
            }
            case "nway.internal.service.allowed-issuers" -> {
                if (splitList(text).isEmpty()) {
                    throw new NwaySystemException("内部服务允许签发方不能为空");
                }
            }
            case "nway.internal.service.audience", "nway.internal.service.required-scope" -> {
                if (text.isBlank()) {
                    throw new NwaySystemException("配置项 " + key + " 不能为空");
                }
            }
            default -> {
            }
        }
    }

    private void requirePositive(ConfigKeyDefinition definition, String text) {
        if (parseNumber(definition, text, Long.MIN_VALUE, Long.MAX_VALUE) <= 0) {
            throw new NwaySystemException("配置项 " + definition.key() + " 必须大于 0");
        }
    }

    private static void validateExtensions(String text) {
        List<String> extensions = splitList(text);
        if (extensions.isEmpty()) {
            throw new NwaySystemException("允许的扩展名不能为空");
        }
        for (String ext : extensions) {
            if (!EXTENSION.matcher(ext).matches()) {
                throw new NwaySystemException("扩展名不合法（仅允许字母数字、不带点）：" + ext);
            }
        }
    }

    private static void verifyHttpUrl(String key, String text) {
        try {
            URI uri = URI.create(text);
            String scheme = uri.getScheme();
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                throw new NwaySystemException("配置项 " + key + " 仅支持 http/https");
            }
            if (uri.getHost() == null) {
                throw new NwaySystemException("配置项 " + key + " 缺少主机名");
            }
            if (uri.getUserInfo() != null || uri.getFragment() != null) {
                throw new NwaySystemException("配置项 " + key + " 禁止包含用户名密码或 fragment");
            }
        } catch (IllegalArgumentException e) {
            throw new NwaySystemException("配置项 " + key + " 不是合法 URL：" + text);
        }
    }

    private long multipartMaxBytes() {
        String value = configService.getString("spring.servlet.multipart.max-file-size");
        if (StringUtils.isBlank(value)) {
            return -1;
        }
        try {
            return DataSize.parse(value).toBytes();
        } catch (Exception e) {
            return -1;
        }
    }

    private static List<String> splitList(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(text.split("[,，\\n]"))
                .map(String::trim)
                .filter(item -> !item.isEmpty())
                .toList();
    }

    private static long parseNumber(ConfigKeyDefinition definition, String text, long min, long max) {
        try {
            long parsed = Long.parseLong(text.trim());
            if (parsed < min || parsed > max) {
                throw new NwaySystemException("配置项 " + definition.key() + " 超出允许范围");
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new NwaySystemException("配置项 " + definition.key() + " 需要数字：" + text);
        }
    }
}
