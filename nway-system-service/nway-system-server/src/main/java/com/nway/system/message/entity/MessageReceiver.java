package com.nway.system.message.entity;

import com.nway.spring.jdbc.annotation.Table;
import com.nway.system.common.persistence.BaseEntity;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * 消息接收人明细（message_receiver）。
 * <p>
 * 渠道与渠道状态不再冗余存储：渠道以 message_info.channels 为准，
 * 投递状态以 message_send_log 聚合为准。
 */
@Data
@Table("message_receiver")
@Accessors(chain = true)
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(callSuper = false)
public class MessageReceiver extends BaseEntity {

    private String messageId;
    private String userId;
    /** 是否已读：0-未读，1-已读 */
    private Boolean isRead;
    /** 待弹窗提醒：仅 popup=1 且未读消息为 true，客户端 ack 后清除 */
    private Boolean isNew;
    private LocalDateTime readTime;
}
