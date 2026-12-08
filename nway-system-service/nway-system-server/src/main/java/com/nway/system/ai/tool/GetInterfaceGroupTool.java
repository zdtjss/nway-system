package com.nway.system.ai.tool;

import com.alibaba.fastjson2.JSON;
import com.nway.system.ai.domain.AiGroupStep;
import com.nway.system.ai.domain.AiInterfaceConfig;
import com.nway.system.ai.domain.AiInterfaceGroupConfig;
import com.nway.system.ai.domain.AiOutputField;
import com.nway.system.ai.domain.AiUserContext;
import com.nway.system.ai.service.AiErrors;
import com.nway.system.ai.service.AiInterfaceGroupService;
import com.nway.system.ai.service.AiInterfaceService;
import com.nway.system.ai.service.AiLogs;
import com.nway.system.ai.service.AiPermissionService;
import com.nway.system.ai.service.AiSchemaCompiler;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.ToolBase;
import io.agentscope.core.tool.ToolCallParam;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工具：按需读取业务能力组详情（说明书 + 步骤提示 + 目标接口 Schema）。
 * <p>
 * 只返回模型可见字段，不暴露 invokeConfig.headers、baseUrlOverride、密钥等内部配置。
 *
 * @author nway
 */
@Slf4j
public class GetInterfaceGroupTool extends ToolBase {

    public static final String NAME = "get_interface_group";

    private final AiInterfaceGroupService groupService;
    private final AiInterfaceService interfaceService;
    private final AiPermissionService permissionService;
    private final AiSchemaCompiler schemaCompiler;

    public GetInterfaceGroupTool(AiInterfaceGroupService groupService,
                                 AiInterfaceService interfaceService,
                                 AiPermissionService permissionService,
                                 AiSchemaCompiler schemaCompiler) {
        super(ToolBase.builder()
                .name(NAME)
                .description("""
                        读取业务能力组详情：组是面向模型的业务说明书，不是执行器。
                        返回主目标接口、按建议顺序排列的只读支撑步骤与参数提示；
                        按步骤调用 invoke_interface（依赖查询/写操作）或 query_interfaces（最终展示）。
                        组内最多一个写操作，写操作仍由 invoke_interface 触发用户确认。
                        """)
                .inputSchema(inputSchema())
                .readOnly(true)
                .concurrencySafe(true));
        this.groupService = groupService;
        this.interfaceService = interfaceService;
        this.permissionService = permissionService;
        this.schemaCompiler = schemaCompiler;
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        return Mono.fromCallable(() -> execute(param))
                .subscribeOn(Schedulers.boundedElastic());
    }

    private ToolResultBlock execute(ToolCallParam param) {
        long start = System.currentTimeMillis();
        String sessionId = AiLogs.sessionId(param);
        String toolCallId = AiLogs.toolCallId(param);
        AiUserContext user = param.getRuntimeContext() == null ? null : param.getRuntimeContext().get(AiUserContext.class);
        if (user == null) {
            log.warn("工具调用失败 tool={} session={} toolCallId={} error=缺少用户上下文",
                    NAME, sessionId, toolCallId);
            return error(AiErrors.USER_CONTEXT_MISSING, "缺少用户上下文");
        }
        Map<String, Object> input = param.getInput() == null ? Map.of() : param.getInput();
        String groupCode = StringUtils.trimToEmpty(string(input.get("groupCode")));
        if (groupCode.isEmpty()) {
            groupCode = StringUtils.trimToEmpty(user.getSelectedGroupCode());
        }
        if (groupCode.isEmpty()) {
            return error(AiErrors.INVALID_ARGUMENT, "groupCode 不能为空");
        }
        AiInterfaceGroupConfig group = groupService.getPublishedByCode(user.effectiveTenantCode(), groupCode);
        if (group == null) {
            return error(AiErrors.NO_MATCH, "未找到可用业务能力组：" + groupCode);
        }
        AiInterfaceConfig target = interfaceService.getPublishedByCode(
                user.effectiveTenantCode(), group.getTargetInterfaceCode());
        if (target == null || !permissionService.isInterfaceAllowed(user, target)) {
            return error(AiErrors.NO_MATCH, "未找到可用业务能力组：" + groupCode);
        }

        List<Map<String, Object>> steps = new ArrayList<>();
        List<String> missingPermissions = new ArrayList<>();
        boolean readOnly = true;
        List<AiGroupStep> ordered = new ArrayList<>(group.getSteps() == null ? List.of() : group.getSteps());
        ordered.sort(Comparator.comparing(step -> step.getStepNo() == null ? Integer.MAX_VALUE : step.getStepNo()));
        for (AiGroupStep step : ordered) {
            AiInterfaceConfig member = interfaceService.getPublishedByCode(
                    user.effectiveTenantCode(), step.getInterfaceCode());
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("stepNo", step.getStepNo());
            node.put("stepKey", step.getStepKey());
            node.put("interfaceCode", step.getInterfaceCode());
            node.put("role", step.getRole());
            node.put("note", step.getNote());
            if (member == null) {
                node.put("available", false);
                node.put("reason", "成员接口未发布或当前租户不可见");
                steps.add(node);
                continue;
            }
            node.put("name", member.getName());
            node.put("riskLevel", member.getRiskLevel());
            if (member.isWrite()) {
                readOnly = false;
            }
            if (!permissionService.isInterfaceAllowed(user, member)) {
                missingPermissions.add(step.getInterfaceCode());
                node.put("available", false);
                node.put("reason", "当前用户无调用权限");
            } else {
                node.put("available", true);
            }
            node.put("inputSchema", compactFields(member));
            if (step.getParamHints() != null && !step.getParamHints().isEmpty()) {
                node.put("paramHints", step.getParamHints());
            }
            steps.add(node);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("groupCode", group.getGroupCode());
        body.put("name", group.getName());
        body.put("description", group.getDescription());
        body.put("targetInterfaceCode", group.getTargetInterfaceCode());
        Map<String, Object> targetNode = new LinkedHashMap<>();
        targetNode.put("interfaceCode", target.getInterfaceCode());
        targetNode.put("name", target.getName());
        targetNode.put("riskLevel", target.getRiskLevel());
        targetNode.put("inputSchema", schemaCompiler.modelFields(target));
        if (target.getOutputSchema() != null) {
            targetNode.put("outputSchema", target.getOutputSchema().stream().map(this::outputField).toList());
        }
        body.put("target", targetNode);
        body.put("steps", steps);
        body.put("readOnly", readOnly);
        body.put("writeCount", readOnly ? 0 : 1);
        if (!missingPermissions.isEmpty()) {
            body.put("missingPermissions", missingPermissions);
        }
        Map<String, Object> execution = new LinkedHashMap<>();
        execution.put("mode", "PLAYBOOK");
        execution.put("rules", List.of(
                "组是说明书，不保证服务端顺序，也不做跨接口事务",
                "依赖型查询用 invoke_interface；query_interfaces 是直返工具，会结束本轮",
                "组内最多一个写操作，写操作使用 invoke_interface 并逐次确认",
                "需要多个写操作时继续逐个调用 invoke_interface，每个写操作单独确认",
                "写操作失败时说明已成功/失败/未执行，不声称已回滚"));
        execution.put("next", "按 stepNo 顺序参考执行；先汇总全部缺失必填字段并一次性向用户询问；"
                + "用户已提供的信息直接复用，不要重复询问");
        body.put("execution", execution);
        log.info("工具调用完成 tool={} session={} toolCallId={} groupCode={} steps={} missingPermissions={} elapsed={}ms",
                NAME, sessionId, toolCallId, groupCode, steps.size(), missingPermissions.size(),
                System.currentTimeMillis() - start);
        return ToolResultBlock.text(JSON.toJSONString(body));
    }

    /**
     * 步骤字段只保留必要信息，避免把所有成员的所有字段都塞进上下文。
     */
    private List<Map<String, Object>> compactFields(AiInterfaceConfig config) {
        List<Map<String, Object>> fields = new ArrayList<>();
        for (Map<String, Object> field : schemaCompiler.modelFields(config)) {
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("key", field.get("key"));
            node.put("label", field.get("label"));
            node.put("type", field.get("type"));
            node.put("required", field.get("required"));
            Object description = field.get("description");
            if (description != null && StringUtils.isNotBlank(String.valueOf(description))) {
                node.put("description", description);
            }
            fields.add(node);
        }
        return fields;
    }

    private Map<String, Object> outputField(AiOutputField field) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("key", field.getKey());
        node.put("label", field.getLabel());
        node.put("type", field.getType());
        node.put("description", field.getDescription());
        if (Boolean.TRUE.equals(field.getSensitive())) {
            node.put("sensitive", true);
        }
        if (field.getProperties() != null && !field.getProperties().isEmpty()) {
            node.put("properties", field.getProperties().stream().map(this::outputField).toList());
        }
        return node;
    }

    private ToolResultBlock error(String code, String message) {
        return ToolResultBlock.text(JSON.toJSONString(Map.of("error", code, "message", message)));
    }

    private String string(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Map<String, Object> inputSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("groupCode", Map.of(
                "type", "string",
                "description", "业务能力组编码，来自 search_interfaces 返回的 groups[].groupCode"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", List.of("groupCode"));
        return schema;
    }
}
