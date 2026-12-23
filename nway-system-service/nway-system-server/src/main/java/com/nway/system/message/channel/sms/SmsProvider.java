package com.nway.system.message.channel.sms;

/**
 * 短信供应商 SPI：新增厂商只需实现本接口并注册为 Spring Bean。
 */
public interface SmsProvider {

    /**
     * 供应商实现标识（对应 nway.message.sms.provider）。
     */
    String providerCode();

    /**
     * 发送模板短信；实现内部应捕获传输异常并归类可重试性。
     */
    SmsSendResult send(SmsSendRequest request);
}
