package com.nway.system.message.domain;

/**
 * 渠道能力声明：校验与文档由能力驱动，避免散落的 if/else。
 *
 * @param supportsTitle    是否支持标题
 * @param supportsHtml     是否支持 HTML 正文
 * @param templateRequired 是否必须使用模板
 * @param supportsBatch    是否支持批量投递（站内信落库 / 邮件批次 / 企微批次）
 * @param supportsReceipt  是否支持回执查询（预留）
 * @param maxContentLength 正文字符上限
 */
public record ChannelCapabilities(
        boolean supportsTitle,
        boolean supportsHtml,
        boolean templateRequired,
        boolean supportsBatch,
        boolean supportsReceipt,
        int maxContentLength) {
}
