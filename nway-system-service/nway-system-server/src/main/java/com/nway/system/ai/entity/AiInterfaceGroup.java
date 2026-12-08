package com.nway.system.ai.entity;

import com.nway.spring.jdbc.annotation.Table;
import com.nway.system.common.persistence.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * AI 业务能力组：一个业务说明 + 1 个主目标接口 + N 个只读支撑接口提示。
 * <p>
 * 组不复制接口的 HTTP 配置、Schema 和权限，只引用 interfaceCode。
 *
 * @author nway
 */
@Data
@Table("ai_interface_group")
@EqualsAndHashCode(callSuper = false)
public class AiInterfaceGroup extends BaseEntity {

    /** 全局唯一组编码 */
    private String groupCode;

    private String name;

    /** 面向模型的业务能力描述 */
    private String description;

    private String appCode;

    /** 主目标接口编码，用于检索展示与权限继承 */
    private String targetInterfaceCode;

    /** 有序步骤提示 JSON 数组 */
    private String stepsJson;

    private String searchKeywords;

    /** 用户表达示例 JSON 数组 */
    private String examples;

    /** 名称+描述+关键词+示例，保存时生成 */
    private String searchText;

    /** DRAFT/PUBLISHED/OFFLINE */
    private String status;

    private Integer version;
}
