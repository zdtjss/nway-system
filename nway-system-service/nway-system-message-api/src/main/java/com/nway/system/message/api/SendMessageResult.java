package com.nway.system.message.api;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 消息发送受理结果。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SendMessageResult {

    /** 消息 ID */
    private String messageId;

    /** 请求幂等标识（未传时为 null） */
    private String requestId;

    /** 受理后的消息状态：QUEUED/SENT 等 */
    private String status;

    /** 受理渠道（规范编码） */
    private List<String> acceptedChannels;

    /** 解析去重后的接收人数 */
    private int recipientCount;

    /** 是否已受理（幂等重复请求返回既有结果时同样为 true） */
    private boolean accepted;
}
