package com.nway.system.message.application.template;

import java.util.regex.Pattern;

/**
 * 邮件 HTML 白名单清洗（保守实现）：
 * <ul>
 *   <li>移除 script/style/iframe/object/embed/form/input/link/meta/base 等危险标签及其内容；</li>
 *   <li>移除所有 on* 事件属性；</li>
 *   <li>将 javascript:/vbscript:/data: 协议链接替换为 #；</li>
 *   <li>模板变量在渲染阶段已做 HTML 转义，本清洗作用于最终 HTML 作为纵深防御。</li>
 * </ul>
 */
public final class HtmlSanitizer {

    private static final Pattern SCRIPT_BLOCK = Pattern.compile(
            "(?is)<\\s*(script|style|iframe|object|embed|form|svg|math)[^>]*>.*?</\\s*\\1\\s*>");
    private static final Pattern VOID_TAG = Pattern.compile(
            "(?is)<\\s*(script|style|iframe|object|embed|form|input|button|link|meta|base)[^>]*/?>");
    private static final Pattern EVENT_ATTR = Pattern.compile(
            "(?is)\\s+on[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)");
    private static final Pattern DANGEROUS_URI = Pattern.compile(
            "(?is)(href|src)\\s*=\\s*(\"\\s*(?:javascript|vbscript|data):[^\"]*\"|'\\s*(?:javascript|vbscript|data):[^']*')");

    private HtmlSanitizer() {
    }

    public static String sanitize(String html) {
        if (html == null || html.isEmpty()) {
            return html;
        }
        String result = SCRIPT_BLOCK.matcher(html).replaceAll("");
        result = VOID_TAG.matcher(result).replaceAll("");
        result = EVENT_ATTR.matcher(result).replaceAll("");
        result = DANGEROUS_URI.matcher(result).replaceAll("$1=\"#\"");
        return result;
    }
}
