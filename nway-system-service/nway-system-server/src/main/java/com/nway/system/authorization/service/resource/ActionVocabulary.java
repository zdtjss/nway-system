package com.nway.system.authorization.service.resource;

import com.nway.system.authorization.entity.SysResourceAction;

import java.util.Set;

/**
 * 受控动作词表（唯一事实源）。
 * <p>
 * 资源登记台、启动同步器、接口清单校验共用同一份词表：
 * 词表外的动作不允许写入 md 资源目录，注解声明了词表外动作时启动直接失败，
 * 避免错误动作静默进入资源目录后产生「配置了但永不生效」的授权。
 *
 * @author nway
 */
public final class ActionVocabulary {

    /** 允许进入资源目录的动作 */
    public static final Set<String> ALLOWED_ACTIONS = Set.of(
            "view", "read", "create", "edit", "write", "delete",
            "export", "import", "approve", "execute", "design", "publish", "offline",
            "reset", "grant", "revoke",
            // 安全修复引入的独立动作
            "rollback", "assign", "grant_global", "scope", "test", "test_draft", "test_high_risk",
            // 高危数据类动作：敏感配置导出、跨用户读取
            "export_secret", "read_any",
            // JWT 密钥轮换
            "prepare", "activate", "retire", "rotate", "emergency_rotate");

    /** 高危动作：管理端需要显式确认，策略页面应给出风险提示 */
    public static final Set<String> HIGH_RISK_ACTIONS = Set.of(
            "delete", "reset", "grant", "revoke", "export", "export_secret", "read_any",
            "rollback", "assign", "grant_global", "scope", "approve", "test_high_risk",
            "prepare", "activate", "retire", "rotate", "emergency_rotate");

    /** 中危动作：可执行但影响面小于删除/授权（如发布/下线、接口测试） */
    public static final Set<String> MEDIUM_RISK_ACTIONS = Set.of(
            "offline", "execute", "test");

    private ActionVocabulary() {
    }

    public static boolean isAllowed(String action) {
        return action != null && ALLOWED_ACTIONS.contains(action);
    }

    /**
     * 动作风险级别。
     */
    public static String riskLevelOf(String action) {
        if (HIGH_RISK_ACTIONS.contains(action)) {
            return SysResourceAction.RISK_HIGH;
        }
        if (MEDIUM_RISK_ACTIONS.contains(action)) {
            return SysResourceAction.RISK_MEDIUM;
        }
        return SysResourceAction.RISK_LOW;
    }
}
