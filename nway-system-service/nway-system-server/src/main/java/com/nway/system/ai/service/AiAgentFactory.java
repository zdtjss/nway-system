package com.nway.system.ai.service;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.nway.system.ai.domain.AiUserContext;
import com.nway.system.ai.tool.ExportAnalysisTool;
import com.nway.system.ai.tool.ExportConversationTool;
import com.nway.system.ai.tool.ExportQueryDataTool;
import com.nway.system.ai.tool.ExportToolResultTool;
import com.nway.system.ai.tool.GetInterfaceConfigTool;
import com.nway.system.ai.tool.GetInterfaceGroupTool;
import com.nway.system.ai.tool.InvokeInterfaceTool;
import com.nway.system.ai.tool.LookupOptionsTool;
import com.nway.system.ai.tool.QueryInterfaceTool;
import com.nway.system.ai.tool.QueryInterfacesTool;
import com.nway.system.ai.tool.ReadFileTool;
import com.nway.system.ai.entity.AiModel;
import com.nway.system.configcenter.ConfigChangedEvent;
import com.nway.system.configcenter.NwayConfigService;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.DistributedStore;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.IsolationScope;
import io.agentscope.harness.agent.filesystem.spec.RemoteFilesystemSpec;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;

/**
 * HarnessAgent 工厂：按「模型 + 系统提示词」缓存 Agent。
 * <p>
 * Agent 本身无会话状态（会话在 Redis），可跨用户复用；提示词变化即换缓存键。
 * 工具：接口检索 / 只读批量查询 / 通用调用 / 确定性导出 / 会话导出 / 结果导出 / 小数据分析导出。
 *
 * @author nway
 */
@Slf4j
@Service
public class AiAgentFactory {

    public static final String AGENT_ID = "nway-assistant";

    private static final int MAX_ITERS = 12;

    private final AgentStateStore stateStore;
    private final AiModelService modelService;
    private final GetInterfaceConfigTool getInterfaceConfigTool;
    private final GetInterfaceGroupTool getInterfaceGroupTool;
    private final QueryInterfaceTool queryInterfaceTool;
    private final QueryInterfacesTool queryInterfacesTool;
    private final InvokeInterfaceTool invokeInterfaceTool;
    private final LookupOptionsTool lookupOptionsTool;
    private final ReadFileTool readFileTool;
    private final ExportQueryDataTool exportQueryDataTool;
    private final ExportConversationTool exportConversationTool;
    private final ExportToolResultTool exportToolResultTool;
    private final ExportAnalysisTool exportAnalysisTool;
    private final AiLimits limits;
    private final NwayConfigService configService;
    private final Path workspace;
    private final DistributedStore distributedStore;

    private final com.github.benmanes.caffeine.cache.Cache<String, HarnessAgent> agentCache =
            Caffeine.newBuilder().maximumSize(16).expireAfterAccess(Duration.ofMinutes(30)).build();

    public AiAgentFactory(AgentStateStore stateStore, AiModelService modelService,
                          GetInterfaceConfigTool getInterfaceConfigTool,
                          GetInterfaceGroupTool getInterfaceGroupTool,
                          @Qualifier("queryInterfaceTool") QueryInterfaceTool queryInterfaceTool,
                          @Qualifier("queryInterfacesTool") QueryInterfacesTool queryInterfacesTool,
                          @Qualifier("invokeInterfaceTool") InvokeInterfaceTool invokeInterfaceTool,
                          LookupOptionsTool lookupOptionsTool,
                          ReadFileTool readFileTool,
                          ExportQueryDataTool exportQueryDataTool,
                          ExportConversationTool exportConversationTool,
                          ExportToolResultTool exportToolResultTool,
                          ExportAnalysisTool exportAnalysisTool,
                          AiLimits limits,
                          NwayConfigService configService,
                          DistributedStore distributedStore,
                          @Value("${nway.ai.workspace:./data/ai-workspace}") String workspaceDir) {
        this.stateStore = stateStore;
        this.modelService = modelService;
        this.getInterfaceConfigTool = getInterfaceConfigTool;
        this.getInterfaceGroupTool = getInterfaceGroupTool;
        this.queryInterfaceTool = queryInterfaceTool;
        this.queryInterfacesTool = queryInterfacesTool;
        this.invokeInterfaceTool = invokeInterfaceTool;
        this.lookupOptionsTool = lookupOptionsTool;
        this.readFileTool = readFileTool;
        this.exportQueryDataTool = exportQueryDataTool;
        this.exportConversationTool = exportConversationTool;
        this.exportToolResultTool = exportToolResultTool;
        this.exportAnalysisTool = exportAnalysisTool;
        this.limits = limits;
        this.configService = configService;
        this.workspace = Path.of(workspaceDir).toAbsolutePath().normalize();
        this.distributedStore = distributedStore;
        try {
            Files.createDirectories(workspace);
        } catch (Exception e) {
            throw new IllegalStateException("创建 AI 工作目录失败：" + workspace, e);
        }
        // 会话消息正文存放在该目录，固定为绝对路径便于排查「历史记录读不到」类问题
        log.info("AI 工作目录：{}", workspace);
    }

    public HarnessAgent getAgent(AiUserContext user, String systemPrompt) {
        return getAgent(user, systemPrompt, null);
    }

    /**
     * 按用户选择的模型构建 Agent；modelId 为空时使用租户默认模型。
     */
    public HarnessAgent getAgent(AiUserContext user, String systemPrompt, String modelId) {
        AiModel modelEntity = modelService.getChatModel(user.effectiveTenantCode(), modelId);
        boolean lookupOptionsEnabled = configService.getBoolean("nway.ai.tools.lookup-options-enabled", false);
        boolean readFileEnabled = configService.getBoolean("nway.ai.tools.read-file-enabled", true);
        String prompt = systemPrompt + optionalToolHint(lookupOptionsEnabled, readFileEnabled);
        String promptHash = sha256(prompt);
        // 工具开关纳入缓存键：开关变更后必须重建 Toolkit，不能复用旧 Agent
        String key = modelEntity.getId() + ":" + modelEntity.getModifiedTime() + ":" + promptHash
                + ":" + lookupOptionsEnabled + ":" + readFileEnabled;
        HarnessAgent cached = agentCache.getIfPresent(key);
        if (cached != null) {
            log.debug("复用 AI Agent 缓存 model={} promptHash={}", modelEntity.getModelName(),
                    promptHash.substring(0, 8));
            return cached;
        }
        log.info("AI Agent 缓存未命中 model={} modelId={} promptHash={} tenant={}",
                modelEntity.getModelName(), modelEntity.getId(), promptHash.substring(0, 8),
                user.effectiveTenantCode());
        return agentCache.get(key, k -> build(prompt, modelEntity, lookupOptionsEnabled, readFileEnabled));
    }

    /**
     * 配置变更后清空 Agent 缓存，确保工具开关与提示词立即生效。
     */
    @EventListener
    public void onConfigChanged(ConfigChangedEvent event) {
        agentCache.invalidateAll();
    }

    /**
     * 本轮对话模型单次输出上限：与 buildModel 的 maxTokens 取值一致，用于识别回答是否被截断。
     */
    public int maxOutputTokens(AiUserContext user, String modelId) {
        return modelService.effectiveMaxTokens(
                modelService.getChatModel(user.effectiveTenantCode(), modelId));
    }

    private String optionalToolHint(boolean lookupOptionsEnabled, boolean readFileEnabled) {
        StringBuilder sb = new StringBuilder();
        if (!limits.isQueryBatchEnabled()) {
            sb.append("\n补充：批量查询不可用，只读查询请使用 query_interface 单次调用。");
        }
        if (!limits.isConversationExportEnabled()) {
            sb.append("\n补充：会话导出不可用；用户要求导出对话时说明该功能暂未开放。");
        }
        if (lookupOptionsEnabled) {
            sb.append("\n补充：字段带 optionSource 或候选值过多时，可用 lookup_options(interfaceCode, fieldKey, keyword) 查询候选值。");
        }
        if (readFileEnabled) {
            sb.append("\n补充：图片已随消息直接提供，可直接分析；文档用 read_file(fileId) 按需读取；"
                    + "纯粹的文件内容分析不要调用业务接口，需要读文件再调接口时先 read_file 提取信息。");
        }
        return sb.toString();
    }

    private HarnessAgent build(String systemPrompt, AiModel modelEntity,
                               boolean lookupOptionsEnabled, boolean readFileEnabled) {
        Toolkit toolkit = new Toolkit();
        toolkit.registerAgentTool(getInterfaceConfigTool);
        toolkit.registerAgentTool(getInterfaceGroupTool);
        if (limits.isQueryBatchEnabled()) {
            toolkit.registerAgentTool(queryInterfacesTool);
        } else {
            // 开关关闭时回退到单次直查，保持旧行为
            toolkit.registerAgentTool(queryInterfaceTool);
        }
        toolkit.registerAgentTool(invokeInterfaceTool);
        toolkit.registerAgentTool(exportQueryDataTool);
        if (limits.isConversationExportEnabled()) {
            toolkit.registerAgentTool(exportConversationTool);
            toolkit.registerAgentTool(exportToolResultTool);
        }
        toolkit.registerAgentTool(exportAnalysisTool);
        if (lookupOptionsEnabled) {
            toolkit.registerAgentTool(lookupOptionsTool);
        }
        if (readFileEnabled) {
            toolkit.registerAgentTool(readFileTool);
        }

        HarnessAgent agent = HarnessAgent.builder()
                .name(AGENT_ID)
                .agentId(AGENT_ID)
                .description("办公助手：理解提问、附件与当前页面，基于已接入的业务接口完成查询与办理；提交前需用户确认。")
                .sysPrompt(systemPrompt)
                .model(modelService.buildModel(modelEntity))
                .toolkit(toolkit)
                .stateStore(stateStore)
                .distributedStore(distributedStore)            // 新增：自动注入 baseStore
                .filesystem(new RemoteFilesystemSpec()         // 新增：会话/内存路由到数据库
                        .isolationScope(IsolationScope.USER)
                        .anonymousUserId("_default"))
                .workspace(workspace)
                .maxIters(MAX_ITERS)
                .compaction(CompactionConfig.builder()
                        .triggerMessages(30)
                        .keepMessages(10)
                        .build())
                .permissionContext(PermissionContextState.builder()
                        .mode(PermissionMode.DEFAULT)
                        .build())
                .disableFilesystemTools()
                .disableShellTool()
                .disableWebTools()
                .disableMemoryTools()
                .disableSubagents()
                .disableDynamicSkills()
                .disableDefaultWorkspaceSkills()
                .disableWorkspaceContext()
                .disableToolsConfig()
                .stopOnReject(true)
                .build();
        log.info("构建 AI Agent：model={} modelId={} promptHash={} tools={} maxIters={}",
                modelEntity.getModelName(), modelEntity.getId(), sha256(systemPrompt).substring(0, 8),
                toolkit.getToolNames(), MAX_ITERS);
        return agent;
    }

    private String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            return Integer.toHexString(text.hashCode());
        }
    }
}
