package com.nway.system.ai.domain;

import lombok.Data;

import java.util.List;

/**
 * 接口组步骤提示：只作为给模型的建议，服务端不保证执行顺序，也不做跨步骤参数绑定。
 *
 * @author nway
 */
@Data
public class AiGroupStep {

    /** 建议执行顺序，从 1 开始连续 */
    private Integer stepNo;

    /** 组内唯一步骤标识，用于说明与参数提示引用 */
    private String stepKey;

    /** 引用的接口编码 */
    private String interfaceCode;

    /** TARGET（主目标，唯一）/ SUPPORT（只读支撑） */
    private String role;

    /** 面向模型的步骤说明：做什么、什么时候做 */
    private String note;

    /** 参数提示列表，可选 */
    private List<ParamHint> paramHints;

    /** 参数来源提示：自然语言或简单路径，不做运行时强制解析 */
    @Data
    public static class ParamHint {

        private String arg;

        /** 例如「用户提供」「employee 步骤输出 $.employeeId」 */
        private String from;
    }
}
