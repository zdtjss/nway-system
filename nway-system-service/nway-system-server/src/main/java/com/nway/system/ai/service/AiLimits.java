package com.nway.system.ai.service;

import com.nway.system.configcenter.NwayConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 查询与导出链路的体量阈值。
 * <p>
 * 阈值只在服务端工具层使用，不交给模型估算；模型只能看到判定结果与 handoff 提示。
 * 所有阈值均为运行期配置，getter 每次委托 {@link NwayConfigService}，修改后无需重启。
 *
 * @author nway
 */
@Component
public class AiLimits {

    @Autowired(required = false)
    private NwayConfigService configService;

    /** 前端展示上限：行数 */
    public int getDisplayMaxRows() {
        return configService == null ? 200 : configService.getInt("nway.ai.limits.display-max-rows", 200);
    }

    /** 前端展示上限：字符数 */
    public int getDisplayMaxChars() {
        return configService == null ? 200_000
                : configService.getInt("nway.ai.limits.display-max-chars", 200_000);
    }

    /** 进入模型分析的上限：字符数 */
    public int getAnalysisMaxChars() {
        return configService == null ? 8_000
                : configService.getInt("nway.ai.limits.analysis-max-chars", 8_000);
    }

    /** 进入模型分析的上限：行数 */
    public int getAnalysisMaxRows() {
        return configService == null ? 100
                : configService.getInt("nway.ai.limits.analysis-max-rows", 100);
    }

    /** 进入模型分析的上限：接口 total */
    public int getAnalysisMaxTotal() {
        return configService == null ? 200
                : configService.getInt("nway.ai.limits.analysis-max-total", 200);
    }

    /** 单轮累计分析预算：所有进入模型上下文的工具结果字符总量 */
    public int getTurnAnalysisMaxChars() {
        return configService == null ? 24_000
                : configService.getInt("nway.ai.limits.turn-analysis-max-chars", 24_000);
    }

    /** 导出分页默认每页行数 */
    public int getExportPageSize() {
        return configService == null ? 200
                : configService.getInt("nway.ai.export.data-page-size", 200);
    }

    /** 单次导出最大行数 */
    public int getExportMaxRows() {
        return configService == null ? 200_000
                : configService.getInt("nway.ai.export.data-max-rows", 200_000);
    }

    /** 单次导出最大页数 */
    public int getExportMaxPages() {
        return configService == null ? 1000
                : configService.getInt("nway.ai.export.data-max-pages", 1000);
    }

    /** 单次导出文件最大字节数 */
    public long getExportMaxBytes() {
        return configService == null ? 209_715_200L
                : configService.getLong("nway.ai.export.data-max-bytes", 209_715_200L);
    }

    /** docx 导出最大行数：超过时提示改用 xlsx */
    public int getDocxMaxRows() {
        return configService == null ? 2_000
                : configService.getInt("nway.ai.export.docx-max-rows", 2_000);
    }

    /** 会话导出最大消息数 */
    public int getConversationMaxMessages() {
        return configService == null ? 2_000
                : configService.getInt("nway.ai.export.conversation-max-messages", 2_000);
    }

    /** 会话导出最大字符数 */
    public int getConversationMaxChars() {
        return configService == null ? 500_000
                : configService.getInt("nway.ai.export.conversation-max-chars", 500_000);
    }

    /** 批量只读查询开关：关闭后回退单次 query_interface */
    public boolean isQueryBatchEnabled() {
        return configService == null || configService.getBoolean("nway.ai.tools.query-batch-enabled", true);
    }

    /** 单次批量查询最多接口数 */
    public int getQueryBatchMaxCalls() {
        return configService == null ? 5
                : configService.getInt("nway.ai.tools.query-batch-max-calls", 5);
    }

    /** 会话导出开关 */
    public boolean isConversationExportEnabled() {
        return configService == null || configService.getBoolean("nway.ai.tools.conversation-export-enabled", true);
    }
}
