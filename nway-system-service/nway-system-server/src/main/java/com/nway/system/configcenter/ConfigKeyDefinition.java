package com.nway.system.configcenter;

/**
 * 配置中心可管理的配置项定义。
 * <p>
 * 只有注册表中的 key 允许出现在管理页与保存接口中（白名单），禁止自由输入 key。
 * A 类启动配置只读展示（{@code editable=false}），B/C 类允许运行期覆盖。
 *
 * @param key           Spring 属性名
 * @param name          展示名称
 * @param group         分组（jwt/login/file/ai/message/security/startup）
 * @param type          值类型
 * @param defaultValue  注册表默认值
 * @param sensitive     是否敏感（接口掩码、落库加密）
 * @param editable      是否允许运行期修改
 * @param remark        说明
 * @author nway
 */
public record ConfigKeyDefinition(
        String key,
        String name,
        String group,
        ConfigValueType type,
        String defaultValue,
        boolean sensitive,
        boolean editable,
        String remark) {

    public boolean restartRequired() {
        return !editable;
    }
}
