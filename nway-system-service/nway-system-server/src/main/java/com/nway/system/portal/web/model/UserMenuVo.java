package com.nway.system.portal.web.model;

import lombok.Data;

import java.util.List;

/**
 * 用户所有菜单
 */
@Data
public class UserMenuVo {

    /**
     * 首页（用户设置的收藏首页）
     */
    private FavMenuViewVo index;

    /**
     * 常用
     */
    private List<FavMenuViewVo> favorite;

    /**
     * 外部链接
     */
    private List<MenuVo> sys;

    /**
     * 所有菜单
     */
    private List<MenuTreeVo> menuList;

    /**
     * 按钮权限标识（resourceCode:action），由授权直接生成，不依赖 BTN 菜单。
     * <p>
     * 超管为 {@code ["*"]}；前端 v-permission 据此判断按钮显隐。
     */
    private List<String> permissionKeys;
}
