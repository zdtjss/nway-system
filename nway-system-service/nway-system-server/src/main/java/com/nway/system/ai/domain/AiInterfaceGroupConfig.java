package com.nway.system.ai.domain;

import lombok.Data;

import java.util.List;

/**
 * 接口组配置：组元数据 + 有序步骤提示。
 *
 * @author nway
 */
@Data
public class AiInterfaceGroupConfig {

    /** 管理端编辑时回传，用于按主键定位记录 */
    private String id;

    private String groupCode;

    private String name;

    /** 面向模型的业务能力描述 */
    private String description;

    /** 归属应用，默认取主目标接口 appCode */
    private String appCode;

    /** 主目标接口编码，必须与 TARGET 步骤一致 */
    private String targetInterfaceCode;

    private List<AiGroupStep> steps;

    private String searchKeywords;

    private List<String> examples;

    /** DRAFT/PUBLISHED/OFFLINE */
    private String status;

    private Integer version;

    private String tenantCode;
}
