package com.nway.system.message.application.template;

import com.alibaba.fastjson2.JSON;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.message.domain.MessageErrorCodes;
import com.nway.system.message.domain.TemplateVariable;
import com.nway.system.message.entity.MessageTemplate;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 模板渲染器：只支持 {@code {{变量名}}} 简单占位符，禁止表达式/脚本求值。
 * <p>
 * 不依赖数据库，变量值按渠道转义（HTML 转义 / 纯文本），渲染后做长度与头注入校验。
 */
@Slf4j
@Component
public class TemplateRenderer {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*}}");
    private static final Pattern ANY_BRACE = Pattern.compile("\\{\\{|}}");

    public record RenderedContent(String title, String content, String contentType) {
    }

    /**
     * 渲染模板。
     *
     * @param template 模板
     * @param params   变量值
     */
    public RenderedContent render(MessageTemplate template, Map<String, String> params) {
        if (template == null) {
            throw new NwaySystemException("模板不存在");
        }
        String contentType = normalizeContentType(template.getContentType());
        boolean html = "HTML".equals(contentType);
        Map<String, String> safeParams = params == null ? Map.of() : params;
        Map<String, TemplateVariable> schema = parseSchema(template.getVariableSchema());
        String titleTemplate = StringUtils.defaultString(template.getTitleTemplate());
        String contentTemplate = StringUtils.defaultString(template.getContentTemplate());
        validatePlaceholders(titleTemplate);
        validatePlaceholders(contentTemplate);

        Set<String> referenced = new LinkedHashSet<>();
        referenced.addAll(extractVariables(titleTemplate));
        referenced.addAll(extractVariables(contentTemplate));

        Map<String, String> resolved = new HashMap<>();
        for (String name : referenced) {
            TemplateVariable def = schema.get(name);
            String raw = safeParams.get(name);
            boolean required = def == null || def.requiredFlag();
            if (raw == null || (required && raw.isBlank())) {
                if (required) {
                    throw new NwaySystemException(String.format(MessageErrorCodes.TEMPLATE_VAR_MISSING, name));
                }
                raw = "";
            }
            int maxLength = def == null ? 2000 : def.maxLengthOrDefault();
            if (raw.length() > maxLength) {
                throw new NwaySystemException(String.format(MessageErrorCodes.TEMPLATE_VAR_TOO_LONG, name));
            }
            resolved.put(name, raw);
        }

        String title = substitute(titleTemplate, resolved, false);
        String content = substitute(contentTemplate, resolved, html);
        if (containsCrLf(title)) {
            throw new NwaySystemException(MessageErrorCodes.TITLE_HEADER_INJECTION);
        }
        if (html) {
            content = HtmlSanitizer.sanitize(content);
        }
        return new RenderedContent(title, content, contentType);
    }

    /**
     * 自由内容渲染（仅做格式归一与 HTML 清洗）。
     */
    public RenderedContent renderFreeContent(String title, String content, String contentType) {
        String normalized = normalizeContentType(contentType);
        String body = StringUtils.defaultString(content);
        if ("HTML".equals(normalized)) {
            body = HtmlSanitizer.sanitize(body);
        }
        String safeTitle = StringUtils.defaultString(title);
        if (containsCrLf(safeTitle)) {
            throw new NwaySystemException(MessageErrorCodes.TITLE_HEADER_INJECTION);
        }
        return new RenderedContent(safeTitle, body, normalized);
    }

    /**
     * 解析 variable_schema；格式非法时抛业务异常。
     */
    public List<TemplateVariable> parseSchemaList(String schemaJson) {
        if (StringUtils.isBlank(schemaJson)) {
            return List.of();
        }
        try {
            List<TemplateVariable> list = JSON.parseArray(schemaJson, TemplateVariable.class);
            return list == null ? List.of() : list;
        } catch (RuntimeException e) {
            throw new NwaySystemException("模板变量定义格式不合法");
        }
    }

    /**
     * 校验模板语法与变量定义；供模板保存时调用。
     */
    public void validateTemplate(MessageTemplate template) {
        String contentType = normalizeContentType(template.getContentType());
        if ("HTML".equals(contentType) && !"email".equalsIgnoreCase(template.getChannel())) {
            throw new NwaySystemException("仅邮件渠道模板支持 HTML 正文");
        }
        String titleTemplate = StringUtils.defaultString(template.getTitleTemplate());
        String contentTemplate = StringUtils.defaultString(template.getContentTemplate());
        if (StringUtils.isBlank(contentTemplate)) {
            throw new NwaySystemException("模板正文不能为空");
        }
        if (containsCrLf(titleTemplate)) {
            throw new NwaySystemException("模板标题不能包含换行符");
        }
        validatePlaceholders(titleTemplate);
        validatePlaceholders(contentTemplate);
        Map<String, TemplateVariable> schema = parseSchema(template.getVariableSchema());
        Set<String> declared = schema.keySet();
        for (String name : extractVariables(titleTemplate)) {
            checkDeclaredVariable(declared, name, "标题");
        }
        for (String name : extractVariables(contentTemplate)) {
            checkDeclaredVariable(declared, name, "正文");
        }
    }

    public Set<String> extractVariables(String template) {
        Set<String> names = new LinkedHashSet<>();
        if (template == null) {
            return names;
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return names;
    }

    private void checkDeclaredVariable(Set<String> declared, String name, String part) {
        if (!declared.isEmpty() && !declared.contains(name)) {
            throw new NwaySystemException("模板" + part + "使用了未声明的变量: " + name);
        }
    }

    private void validatePlaceholders(String template) {
        if (StringUtils.isBlank(template)) {
            return;
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        String remaining = matcher.replaceAll("");
        if (ANY_BRACE.matcher(remaining).find()) {
            throw new NwaySystemException("模板占位符不合法，仅支持 {{变量名}} 形式");
        }
    }

    private String substitute(String template, Map<String, String> values, boolean htmlEscape) {
        if (StringUtils.isBlank(template)) {
            return template == null ? "" : template;
        }
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1);
            String value = values.getOrDefault(name, "");
            if (htmlEscape) {
                value = HtmlUtils.htmlEscape(value, "UTF-8");
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private Map<String, TemplateVariable> parseSchema(String schemaJson) {
        Map<String, TemplateVariable> map = new HashMap<>();
        List<TemplateVariable> list = parseSchemaList(schemaJson);
        for (TemplateVariable item : list) {
            if (item == null || StringUtils.isBlank(item.getName())) {
                continue;
            }
            String name = item.getName().trim();
            if (!name.matches("[A-Za-z_][A-Za-z0-9_]*")) {
                throw new NwaySystemException("模板变量名不合法: " + name);
            }
            map.put(name, item);
        }
        return map;
    }

    private String normalizeContentType(String contentType) {
        if (StringUtils.isBlank(contentType)) {
            return "TEXT";
        }
        String upper = contentType.trim().toUpperCase();
        if (!"TEXT".equals(upper) && !"HTML".equals(upper)) {
            throw new NwaySystemException("正文格式仅支持 TEXT/HTML");
        }
        return upper;
    }

    private static boolean containsCrLf(String value) {
        return value != null && (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0);
    }

    /**
     * 模板变量清单（去重），供管理端提示。
     */
    public List<String> referencedVariables(String titleTemplate, String contentTemplate) {
        List<String> list = new ArrayList<>();
        Set<String> set = new LinkedHashSet<>();
        set.addAll(extractVariables(titleTemplate));
        set.addAll(extractVariables(contentTemplate));
        list.addAll(set);
        return list;
    }
}
