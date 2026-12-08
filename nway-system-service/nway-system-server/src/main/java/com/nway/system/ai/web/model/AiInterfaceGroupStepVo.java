package com.nway.system.ai.web.model;

import com.nway.system.ai.domain.AiGroupStep;
import lombok.Data;

import java.util.List;

/**
 * 接口组成员视图：在步骤提示上补充接口名称、方法与状态，供管理端展示。
 *
 * @author nway
 */
@Data
public class AiInterfaceGroupStepVo {

    private Integer stepNo;

    private String stepKey;

    private String role;

    /** 是否写操作 */
    private Boolean write;

    private String interfaceCode;

    private String name;

    private String appCode;

    private String httpMethod;

    private String riskLevel;

    private String status;

    private String note;

    private List<AiGroupStep.ParamHint> paramHints;
}
