package com.nway.system.ai.web.model;

import com.nway.system.ai.domain.AiInterfaceGroupConfig;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 接口组管理端视图。
 *
 * @author nway
 */
@Data
@EqualsAndHashCode(callSuper = false)
public class AiInterfaceGroupVo extends AiInterfaceGroupConfig {

    private LocalDateTime createTime;

    private LocalDateTime modifiedTime;

    /** 主目标接口摘要 */
    private Target primaryTarget;

    /** 步骤成员（含接口名称/状态） */
    private List<AiInterfaceGroupStepVo> members;

    /** 组内无写操作 */
    private Boolean readOnly;

    /** 写接口数量：0 或 1 */
    private Integer writeCount;

    @Data
    public static class Target {

        private String interfaceCode;

        private String name;

        private String appCode;

        private String httpMethod;

        private String riskLevel;

        private String status;
    }
}
