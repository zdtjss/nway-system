package com.nway.system.ai.web.model;

import com.nway.system.ai.domain.AiPageContext;
import lombok.Data;

import java.util.List;

/**
 * 聊天请求。
 *
 * @author nway
 */
@Data
public class AiChatRequest {

    private String conversationId;

    private String message;

    private List<String> fileIds;

    /** 用户选择的模型配置 ID（可选）；为空时使用当前租户默认模型 */
    private String modelId;

    /** 当前页面上下文（可选）：由前端在发送时提取的页面文本快照 */
    private AiPageContext pageContext;

    /** 用户从低置信度候选卡片中明确选择的接口编码（可选） */
    private String selectedInterfaceCode;

    /** 用户从组候选卡片中明确选择的业务能力组编码（可选） */
    private String selectedGroupCode;
}
