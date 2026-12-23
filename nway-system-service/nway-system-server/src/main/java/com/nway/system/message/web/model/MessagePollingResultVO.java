package com.nway.system.message.web.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 轮询响应：待弹窗提醒列表 + 未读数（只读，不消费）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MessagePollingResultVO {
    private List<MessagePollingVO> data;
    /** 未读数：is_read=0 且未过期未撤回的站内消息数 */
    private long unreadCount;
}
