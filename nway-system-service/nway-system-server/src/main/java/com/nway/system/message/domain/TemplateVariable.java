package com.nway.system.message.domain;

import lombok.Data;

/**
 * 模板变量定义（variable_schema 的元素）。
 */
@Data
public class TemplateVariable {

    /** 变量名，仅允许字母/数字/下划线且不以数字开头 */
    private String name;
    /** 是否必填，默认 true */
    private Boolean required = Boolean.TRUE;
    /** 最大长度，默认 2000 */
    private Integer maxLength = 2000;

    public boolean requiredFlag() {
        return required == null || required;
    }

    public int maxLengthOrDefault() {
        return maxLength == null || maxLength <= 0 ? 2000 : maxLength;
    }
}
