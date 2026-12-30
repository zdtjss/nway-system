package com.nway.system.configcenter;

/**
 * 配置中心可管理的配置项定义。
 * <p>
 * 只有注册表中的 key 允许出现在管理页与保存接口中（白名单），禁止自由输入 key。
 * 配置分为启动配置（只读，来自配置文件）与运行期配置（可写，来自 DB/Nacos/Apollo）。
 *
 * @param key          配置键（Spring 属性名）
 * @param name         展示名称
 * @param group        分组（jwt/login/file/ai/message/security/startup）
 * @param type         值类型
 * @param defaultValue 注册表默认值（运行期配置的唯一默认值来源）
 * @param sensitive    是否敏感（接口掩码、落库加密）
 * @param scope        配置分类：启动 / 运行期
 * @param remark       说明
 * @author nway
 */
public record ConfigKeyDefinition(
        String key,
        String name,
        String group,
        ConfigValueType type,
        String defaultValue,
        boolean sensitive,
        ConfigScope scope,
        String remark) {

    public boolean startup() {
        return scope == ConfigScope.STARTUP;
    }

    public boolean runtime() {
        return scope == ConfigScope.RUNTIME;
    }

    /** 是否允许运行期修改：仅运行期配置可写。 */
    public boolean editable() {
        return runtime();
    }

    /** 是否重启生效：仅启动配置需要重启。 */
    public boolean restartRequired() {
        return startup();
    }
}
