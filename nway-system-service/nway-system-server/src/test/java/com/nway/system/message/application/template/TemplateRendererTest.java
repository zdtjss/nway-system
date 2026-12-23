package com.nway.system.message.application.template;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.message.entity.MessageTemplate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 模板渲染：简单占位符、变量校验、转义与 HTML 清洗。
 */
class TemplateRendererTest {

    private final TemplateRenderer renderer = new TemplateRenderer();

    private MessageTemplate emailHtmlTemplate() {
        MessageTemplate template = new MessageTemplate();
        template.setChannel("email");
        template.setContentType("HTML");
        template.setTitleTemplate("审批提醒-{{applicant}}");
        template.setContentTemplate("<p>你好 {{applicant}}</p><script>alert('x')</script>");
        template.setVariableSchema("[{\"name\":\"applicant\",\"required\":true,\"maxLength\":100}]");
        return template;
    }

    @Test
    @DisplayName("TEXT 模板按 {{var}} 渲染")
    void rendersTextTemplate() {
        MessageTemplate template = new MessageTemplate();
        template.setChannel("inbox");
        template.setTitleTemplate("欢迎 {{name}}");
        template.setContentTemplate("你好 {{name}}，请查看 {{doc}}");
        template.setVariableSchema("[{\"name\":\"name\",\"required\":true,\"maxLength\":10},"
                + "{\"name\":\"doc\",\"required\":true,\"maxLength\":10}]");

        TemplateRenderer.RenderedContent rendered = renderer.render(template,
                Map.of("name", "张三", "doc", "合同A"));

        assertThat(rendered.title()).isEqualTo("欢迎 张三");
        assertThat(rendered.content()).isEqualTo("你好 张三，请查看 合同A");
        assertThat(rendered.contentType()).isEqualTo("TEXT");
    }

    @Test
    @DisplayName("缺失必填变量直接报错")
    void rejectsMissingRequiredVariable() {
        assertThatThrownBy(() -> renderer.render(emailHtmlTemplate(), Map.of()))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("缺少模板变量: applicant");
    }

    @Test
    @DisplayName("变量超长直接报错")
    void rejectsTooLongVariable() {
        assertThatThrownBy(() -> renderer.render(emailHtmlTemplate(),
                Map.of("applicant", "x".repeat(101))))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("模板变量过长: applicant");
    }

    @Test
    @DisplayName("HTML 模板变量转义且危险脚本被清洗")
    void escapesVariablesAndSanitizesHtml() {
        TemplateRenderer.RenderedContent rendered = renderer.render(emailHtmlTemplate(),
                Map.of("applicant", "<img src=x onerror=alert(1)>"));

        assertThat(rendered.content()).doesNotContain("<script>");
        assertThat(rendered.content()).doesNotContain("<img");
        assertThat(rendered.content()).doesNotContain("onerror");
        assertThat(rendered.content()).contains("&lt;img");
        assertThat(rendered.contentType()).isEqualTo("HTML");
    }

    @Test
    @DisplayName("非简单占位符（表达式/非法写法）被拒绝")
    void rejectsExpressionPlaceholders() {
        MessageTemplate template = new MessageTemplate();
        template.setChannel("inbox");
        template.setContentTemplate("{{ T(java.lang.Runtime).getRuntime() }}");
        assertThatThrownBy(() -> renderer.render(template, Map.of()))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("模板占位符不合法");
    }

    @Test
    @DisplayName("非邮件渠道模板不允许 HTML")
    void rejectsHtmlForNonEmailChannel() {
        MessageTemplate template = new MessageTemplate();
        template.setChannel("inbox");
        template.setContentType("HTML");
        template.setContentTemplate("hello");
        assertThatThrownBy(() -> renderer.validateTemplate(template))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("仅邮件渠道模板支持 HTML");
    }

    @Test
    @DisplayName("模板使用了未声明变量时保存校验失败")
    void rejectsUndeclaredVariableOnValidate() {
        MessageTemplate template = new MessageTemplate();
        template.setChannel("inbox");
        template.setTitleTemplate("标题");
        template.setContentTemplate("{{unknown}}");
        template.setVariableSchema("[{\"name\":\"applicant\",\"required\":true}]");
        assertThatThrownBy(() -> renderer.validateTemplate(template))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("未声明的变量");
    }

    @Test
    @DisplayName("自由内容 HTML 同样做危险内容清洗")
    void sanitizesFreeContentHtml() {
        TemplateRenderer.RenderedContent rendered = renderer.renderFreeContent("标题", "<p>ok</p><iframe src=x></iframe>", "HTML");
        assertThat(rendered.content()).isEqualTo("<p>ok</p>");
    }
}
