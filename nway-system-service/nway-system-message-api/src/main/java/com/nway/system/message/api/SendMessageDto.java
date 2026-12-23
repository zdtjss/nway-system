package com.nway.system.message.api;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 统一消息发送请求契约。
 * <p>
 * 适用于管理端、开放平台与内部服务：
 * <ul>
 *   <li>发送者身份由服务端认证上下文派生，请求中的 {@code senderId}/{@code senderName} 已废弃并被忽略；</li>
 *   <li>渠道使用规范编码：{@code inbox}/{@code sms}/{@code email}/{@code wxwork}，
 *       过渡期兼容 {@code inner}/{@code inner_pop} 别名（归一化为 {@code inbox}，{@code inner_pop} 同时置 {@code popup=true}）；</li>
 *   <li>内容二选一：模板发送（{@code templateCode + templateParams}）或自由内容（{@code title + content}）；
 *       短信渠道必须使用模板；</li>
 *   <li>{@code requestId} 用于幂等：同租户下重复请求返回同一消息，不重复发送。</li>
 * </ul>
 *
 * <pre>{@code
 * SendMessageDto request = new SendMessageDto();
 * request.setRequestId("contract-20261223-0001");
 * request.setChannels(List.of("inbox", "sms"));
 * request.setPopup(true);
 * request.setTemplateCode("CONTRACT_APPROVAL_REMIND");
 * request.setTemplateParams(Map.of("applicant", "张三"));
 * request.setTargets(List.of(new SendMessageDto.MessageTargetDTO("USER", "EMP001")));
 * request.setExpireTime("2026-12-30 23:59:59");
 * List<String> errors = request.validate();
 * }</pre>
 */
@Data
public class SendMessageDto {

    /**
     * 幂等请求标识（推荐）：同租户内唯一，重复请求返回同一 messageId。
     */
    private String requestId;

    /**
     * 幂等请求标识别名（与 {@link #requestId} 等价，优先取 requestId）。
     */
    private String clientRequestId;

    /**
     * 消息标题；自由内容时邮件渠道必填，模板发送时由模板渲染。
     */
    private String title;

    /**
     * 消息正文；模板发送时由模板渲染。
     */
    private String content;

    /**
     * 正文格式：TEXT（默认）/ HTML（仅邮件渠道支持）。
     */
    private String contentType;

    /**
     * 模板编码；与 templateParams 配套使用。
     */
    private String templateCode;

    /**
     * 模板变量（推荐字段）。
     */
    private Map<String, String> templateParams;

    /**
     * 模板变量别名（与 templateParams 合并，templateParams 优先）。
     */
    private Map<String, String> variables;

    /**
     * 发送渠道列表（规范编码）。
     */
    private List<String> channels;

    /**
     * 是否弹窗提醒；仅当渠道包含 inbox 时有效。
     */
    private Boolean popup;

    /**
     * 接收目标列表。
     */
    private List<MessageTargetDTO> targets;

    /**
     * 过期时间，格式 yyyy-MM-dd HH:mm:ss；必须晚于当前时间。
     */
    private String expireTime;

    /**
     * 目标租户编码：仅超级管理员通过管理端跨租户发送时可显式指定；
     * 开放平台/内部服务固定使用 Token 租户，此字段被忽略。
     */
    private String targetTenantCode;

    /**
     * 发送者工号（已废弃，服务端忽略，由认证上下文派生）。
     */
    @Deprecated
    private String senderId;

    /**
     * 发送者名称（已废弃，服务端忽略，由认证上下文派生）。
     */
    @Deprecated
    private String senderName;

    /**
     * 兼容旧调用方的嵌套目标类型。
     */
    @Data
    public static class MessageTargetDTO {
        private String type;
        private String id;
        @Deprecated
        private Integer targetType;
        @Deprecated
        private String targetId;

        public MessageTargetDTO() {
        }

        public MessageTargetDTO(String type, String id) {
            this.type = type;
            this.id = id;
        }

        public String resolveTypeName() {
            if (type != null && !type.isBlank()) {
                return type.trim().toUpperCase();
            }
            if (targetType == null) {
                return null;
            }
            return switch (targetType) {
                case 1 -> "USER";
                case 2 -> "DEPT";
                case 3 -> "ROLE";
                default -> String.valueOf(targetType);
            };
        }

        public String resolveId() {
            if (id != null && !id.isBlank()) {
                return id.trim();
            }
            return targetId == null ? null : targetId.trim();
        }
    }

    /**
     * 解析幂等键：requestId 优先，其次 clientRequestId。
     */
    public String resolveRequestId() {
        if (requestId != null && !requestId.isBlank()) {
            return requestId.trim();
        }
        return clientRequestId == null || clientRequestId.isBlank() ? null : clientRequestId.trim();
    }

    /**
     * 合并模板变量：variables 为底，templateParams 覆盖。
     */
    public Map<String, String> resolvedTemplateParams() {
        java.util.Map<String, String> merged = new java.util.LinkedHashMap<>();
        if (variables != null) {
            variables.forEach((k, v) -> {
                if (k != null) {
                    merged.put(k, v == null ? "" : v);
                }
            });
        }
        if (templateParams != null) {
            templateParams.forEach((k, v) -> {
                if (k != null) {
                    merged.put(k, v == null ? "" : v);
                }
            });
        }
        return merged;
    }

    /**
     * 请求结构基础校验，供调用方在发起请求前复用；服务端仍会执行权威校验。
     *
     * @return 错误描述列表，空表示通过
     */
    public List<String> validate() {
        List<String> errors = new ArrayList<>();
        if (channels == null || channels.isEmpty()) {
            errors.add("发送渠道不能为空");
        }
        if (targets == null || targets.isEmpty()) {
            errors.add("消息目标不能为空");
        } else {
            for (int i = 0; i < targets.size(); i++) {
                MessageTargetDTO target = targets.get(i);
                if (target == null || target.resolveTypeName() == null || target.resolveId() == null) {
                    errors.add("目标 #" + (i + 1) + " 缺少类型或标识");
                }
            }
        }
        boolean hasTemplate = templateCode != null && !templateCode.isBlank();
        boolean hasContent = content != null && !content.isBlank();
        if (!hasTemplate && !hasContent) {
            errors.add("标题/正文或模板编码至少提供一项");
        }
        if (Boolean.TRUE.equals(popup) && channels != null) {
            boolean hasInbox = channels.stream().anyMatch(ch ->
                    "inbox".equalsIgnoreCase(ch) || "inner".equalsIgnoreCase(ch) || "inner_pop".equalsIgnoreCase(ch));
            if (!hasInbox) {
                errors.add("弹窗提醒仅支持站内信渠道(inbox)");
            }
        }
        return errors;
    }
}
