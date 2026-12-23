package com.nway.system.message.application.template;

import com.alibaba.fastjson2.JSON;
import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.tenant.TenantUtil;
import com.nway.system.common.web.PageVo;
import com.nway.system.message.application.MessageAuditService;
import com.nway.system.message.application.MessageTenantSupport;
import com.nway.system.message.dao.MessageTemplateDao;
import com.nway.system.message.domain.MessageChannel;
import com.nway.system.message.domain.TemplateVariable;
import com.nway.system.message.entity.MessageTemplate;
import com.nway.system.message.web.model.MessageTemplateQuery;
import com.nway.system.message.web.model.MessageTemplateSaveRequest;
import com.nway.system.message.web.model.MessageTemplateVO;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 消息模板管理：同租户 (code, channel) 唯一；模板变更不影响已发消息快照。
 */
@Service
@RequiredArgsConstructor
public class MessageTemplateService {

    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Za-z0-9_\\-]{1,64}$");
    private static final Pattern VAR_NAME_PATTERN = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");
    private static final Set<String> STATUSES = Set.of("enabled", "disabled");

    private final MessageTemplateDao templateDao;
    private final TemplateRenderer templateRenderer;
    private final MessageTenantSupport tenantSupport;
    private final MessageAuditService auditService;

    public PageVo<MessageTemplateVO> queryPage(MessageTemplateQuery query) {
        String tenant = tenantSupport.effectiveTenant(null);
        com.nway.spring.jdbc.pagination.Page<MessageTemplate> page = TenantUtil.callAsSystem(
                () -> templateDao.queryPage(query, tenant));
        List<MessageTemplateVO> list = new ArrayList<>();
        if (page != null && page.getPageData() != null) {
            for (MessageTemplate template : page.getPageData()) {
                list.add(toVO(template));
            }
        }
        return new PageVo<>(list, page == null ? 0L : page.getTotal());
    }

    public MessageTemplateVO detail(String id) {
        MessageTemplate template = requireTemplate(id);
        tenantSupport.assertCanAccessTenant(template.getTenantCode());
        return toVO(template);
    }

    public String create(MessageTemplateSaveRequest request) {
        String tenant = tenantSupport.effectiveTenant(null);
        MessageTemplate template = buildEntity(request, tenant);
        MessageTemplate existing = TenantUtil.callAsSystem(
                () -> templateDao.queryByCode(tenant, template.getCode(), template.getChannel()));
        if (existing != null) {
            throw new NwaySystemException("模板已存在: " + template.getCode() + "（渠道: " + template.getChannel() + "）");
        }
        template.setTenantCode(tenant);
        template.setStatus(StringUtils.defaultIfBlank(request.getStatus(), "enabled"));
        templateRenderer.validateTemplate(template);
        try {
            templateDao.insert(template);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw new NwaySystemException("模板已存在: " + template.getCode() + "（渠道: " + template.getChannel() + "）");
        }
        auditTemplate("MSG_TEMPLATE_CREATE", template);
        return template.getId();
    }

    public void update(MessageTemplateSaveRequest request) {
        if (request == null || StringUtils.isBlank(request.getId())) {
            throw new NwaySystemException("模板ID不能为空");
        }
        MessageTemplate existing = requireTemplate(request.getId());
        String tenant = existing.getTenantCode();
        requireTenantWritable(tenant);
        MessageTemplate template = buildEntity(request, tenant);
        template.setId(existing.getId());
        template.setStatus(StringUtils.defaultIfBlank(request.getStatus(), existing.getStatus()));
        MessageTemplate duplicate = TenantUtil.callAsSystem(
                () -> templateDao.queryByCode(tenant, template.getCode(), template.getChannel()));
        if (duplicate != null && !duplicate.getId().equals(existing.getId())) {
            throw new NwaySystemException("模板已存在: " + template.getCode() + "（渠道: " + template.getChannel() + "）");
        }
        templateRenderer.validateTemplate(template);
        templateDao.update(template);
        auditTemplate("MSG_TEMPLATE_UPDATE", template);
    }

    public void toggle(String id, String status) {
        if (!STATUSES.contains(status)) {
            throw new NwaySystemException("模板状态仅支持 enabled/disabled");
        }
        MessageTemplate existing = requireTemplate(id);
        requireTenantWritable(existing.getTenantCode());
        templateDao.updateStatus(id, status);
        auditTemplate("MSG_TEMPLATE_TOGGLE", existing);
    }

    public void delete(String id) {
        MessageTemplate existing = requireTemplate(id);
        requireTenantWritable(existing.getTenantCode());
        templateDao.deleteById(id);
        auditTemplate("MSG_TEMPLATE_DELETE", existing);
    }

    /**
     * 发送阶段按租户 + 编码 + 渠道读取启用模板。
     */
    public MessageTemplate requireEnabledTemplate(String tenantCode, String code, String channel) {
        MessageTemplate template = TenantUtil.callAsSystem(
                () -> templateDao.queryByCode(tenantCode, code, channel));
        if (template == null || !"enabled".equalsIgnoreCase(template.getStatus())) {
            throw new NwaySystemException(
                    String.format(com.nway.system.message.domain.MessageErrorCodes.TEMPLATE_NOT_FOUND,
                            code, channel));
        }
        return template;
    }

    public List<TemplateVariable> parseVariables(String schemaJson) {
        return templateRenderer.parseSchemaList(schemaJson);
    }

    // ==================== Private ====================

    private MessageTemplate requireTemplate(String id) {
        if (StringUtils.isBlank(id)) {
            throw new NwaySystemException("模板ID不能为空");
        }
        MessageTemplate template = TenantUtil.callAsSystem(() -> templateDao.selectById(id));
        if (template == null) {
            throw new NwaySystemException("模板不存在");
        }
        return template;
    }

    private void requireTenantWritable(String tenantCode) {
        String effective = tenantSupport.effectiveTenant(null);
        if (!effective.equals(tenantCode)) {
            throw new NwaySystemException(403, "无权限操作该租户模板");
        }
    }

    private MessageTemplate buildEntity(MessageTemplateSaveRequest request, String tenantCode) {
        if (request == null) {
            throw new NwaySystemException("请求不能为空");
        }
        String code = StringUtils.trimToEmpty(request.getCode());
        if (!CODE_PATTERN.matcher(code).matches()) {
            throw new NwaySystemException("模板编码仅允许字母、数字、下划线和短横线，长度 1-64");
        }
        String name = StringUtils.trimToEmpty(request.getName());
        if (StringUtils.isBlank(name) || name.length() > 100) {
            throw new NwaySystemException("模板名称不能为空且不超过 100 字");
        }
        MessageChannel channel = MessageChannel.of(request.getChannel());
        String contentType = StringUtils.defaultIfBlank(request.getContentType(), "TEXT").trim().toUpperCase();
        if (!"TEXT".equals(contentType) && !"HTML".equals(contentType)) {
            throw new NwaySystemException("正文格式仅支持 TEXT/HTML");
        }
        if ("HTML".equals(contentType) && channel != MessageChannel.EMAIL) {
            throw new NwaySystemException("仅邮件渠道模板支持 HTML 正文");
        }
        String titleTemplate = StringUtils.trimToEmpty(request.getTitleTemplate());
        String contentTemplate = StringUtils.trimToEmpty(request.getContentTemplate());
        if (channel == MessageChannel.EMAIL && StringUtils.isBlank(titleTemplate)) {
            throw new NwaySystemException("邮件模板标题不能为空");
        }
        String providerTemplateId = StringUtils.trimToNull(request.getProviderTemplateId());
        if (channel == MessageChannel.SMS && providerTemplateId == null) {
            throw new NwaySystemException("短信模板必须配置供应商模板ID");
        }
        String variableSchema = normalizeVariableSchema(request.getVariables());

        MessageTemplate template = new MessageTemplate();
        template.setTenantCode(tenantCode);
        template.setCode(code);
        template.setChannel(channel.getCode());
        template.setName(name);
        template.setTitleTemplate(titleTemplate.length() > 500 ? titleTemplate.substring(0, 500) : titleTemplate);
        template.setContentTemplate(contentTemplate);
        template.setContentType(contentType);
        template.setProviderTemplateId(providerTemplateId);
        template.setSignName(StringUtils.trimToNull(request.getSignName()));
        template.setVariableSchema(variableSchema);
        template.setStatus(StringUtils.defaultIfBlank(request.getStatus(), "enabled"));
        if (!STATUSES.contains(template.getStatus())) {
            throw new NwaySystemException("模板状态仅支持 enabled/disabled");
        }
        return template;
    }

    private String normalizeVariableSchema(List<TemplateVariable> variables) {
        if (variables == null || variables.isEmpty()) {
            return null;
        }
        List<TemplateVariable> normalized = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        for (TemplateVariable item : variables) {
            if (item == null || StringUtils.isBlank(item.getName())) {
                continue;
            }
            String name = item.getName().trim();
            if (!VAR_NAME_PATTERN.matcher(name).matches()) {
                throw new NwaySystemException("模板变量名不合法: " + name);
            }
            if (!names.add(name)) {
                throw new NwaySystemException("模板变量重复: " + name);
            }
            TemplateVariable copy = new TemplateVariable();
            copy.setName(name);
            copy.setRequired(item.requiredFlag());
            copy.setMaxLength(item.maxLengthOrDefault());
            normalized.add(copy);
        }
        return normalized.isEmpty() ? null : JSON.toJSONString(normalized);
    }

    private MessageTemplateVO toVO(MessageTemplate template) {
        MessageTemplateVO vo = new MessageTemplateVO();
        vo.setId(template.getId());
        vo.setCode(template.getCode());
        vo.setChannel(template.getChannel());
        MessageChannel channel = MessageChannel.ofNullable(template.getChannel());
        vo.setChannelName(channel == null ? template.getChannel() : channel.getDesc());
        vo.setName(template.getName());
        vo.setTitleTemplate(template.getTitleTemplate());
        vo.setContentTemplate(template.getContentTemplate());
        vo.setContentType(template.getContentType());
        vo.setProviderTemplateId(template.getProviderTemplateId());
        vo.setSignName(template.getSignName());
        vo.setVariables(templateRenderer.parseSchemaList(template.getVariableSchema()));
        vo.setStatus(template.getStatus());
        vo.setTenantCode(template.getTenantCode());
        vo.setCreateTime(template.getCreateTime());
        vo.setModifiedTime(template.getModifiedTime());
        return vo;
    }

    private void auditTemplate(String operation, MessageTemplate template) {
        Map<String, Object> detail = new java.util.LinkedHashMap<>();
        detail.put("messageId", null);
        detail.put("tenantCode", template.getTenantCode());
        detail.put("templateCode", template.getCode());
        detail.put("channel", template.getChannel());
        detail.put("result", operation);
        auditService.record(operation, "/message/template", detail);
    }
}
