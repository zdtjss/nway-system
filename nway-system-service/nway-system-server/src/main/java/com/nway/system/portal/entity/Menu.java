package com.nway.system.portal.entity;

import com.nway.spring.jdbc.annotation.Table;
import com.nway.system.common.persistence.BaseEntity;
import lombok.Data;

/**
 * 菜单（纯导航，权限由 sys_permission_policy 控制）。
 * <p>
 * 菜单不再承载权限语义（无 powerKey），其可见性由用户的权限策略推导：
 * <ul>
 *   <li>PAGE 类型：用户在对应 resourceCode 上有任意 action 权限 → 可见</li>
 *   <li>BTN 类型：用户在父页面的 resourceCode 上有对应 action 权限 → 可见</li>
 *   <li>DIR 类型：下级有可见菜单 → 可见</li>
 * </ul>
 */
@Data
@Table("sys_menu")
public class Menu extends BaseEntity {

    /** 来源：平台管理员配置 */
    public static final String SOURCE_PLATFORM = "PLATFORM";

    /** 来源：子应用自注册 */
    public static final String SOURCE_APP = "APP";

    /** 菜单名称 */
    private String name;

    /** 上级菜单id，顶级为空串 */
    private String parentId;

    /** 页面路由路径（相对于 App.host） */
    private String url;

    /** 渲染类型：microApp/wujie/iFrame */
    private String renderType;

    /** 图标 */
    private String icon;

    /** 所属应用标识 */
    private String appCode;

    /** 资源标识（PAGE类型必填，与权限策略 resource_code 对应） */
    private String resourceCode;

    /** 权限资源id（sys_resource.id）：导航引用资源，权限语义以资源目录为准 */
    private String resourceId;

    /** 菜单类型：DIR(目录)/PAGE(页面)/BTN(按钮) */
    private String type;

    /** 操作标识（BTN类型必填，如 create/edit/delete/approve） */
    private String action;

    /** 排序 */
    private Integer sequence;

    /** 是否启用 */
    private Boolean isEnabled;

    /** 来源：PLATFORM(平台管理员配置)/APP(子应用自注册) */
    private String source;

    /** 是否在导航中显示（false=隐藏页面：可路由可授权但不进菜单） */
    private Boolean visible;
}
