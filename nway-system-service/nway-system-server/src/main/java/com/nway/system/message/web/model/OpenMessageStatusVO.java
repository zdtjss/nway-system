package com.nway.system.message.web.model;

import lombok.Data;

import java.util.List;

/**
 * 开放接口消息状态查询响应。
 */
@Data
public class OpenMessageStatusVO {
    private String messageId;
    private String status;
    private List<ChannelStatVO> channels;
}
