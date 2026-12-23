package com.nway.system.message.channel;

import com.nway.system.message.domain.ChannelCapabilities;
import com.nway.system.message.domain.DeliveryRequest;
import com.nway.system.message.domain.DeliveryResult;
import com.nway.system.message.domain.MessageChannel;

/**
 * 消息渠道 SPI：每种渠道一个实现，新增渠道只需新增枚举值、实现与配置。
 */
public interface MessageChannelSender {

    /**
     * 渠道枚举。
     */
    MessageChannel channel();

    /**
     * 渠道能力声明（默认取枚举内置能力）。
     */
    default ChannelCapabilities capabilities() {
        return channel().capabilities();
    }

    /**
     * 实际供应商/实现标识（排障与统计用）。
     */
    default String provider() {
        return channel().getCode();
    }

    /**
     * 校验单接收人渠道要素（手机号/邮箱/企微映射等），不通过抛带错误码的 {@link MessageDeliveryException}。
     */
    void validateRecipient(DeliveryRequest request);

    /**
     * 发送并返回结构化结果；实现内部应捕获传输异常并归类为可重试/不可重试。
     */
    DeliveryResult send(DeliveryRequest request);
}
