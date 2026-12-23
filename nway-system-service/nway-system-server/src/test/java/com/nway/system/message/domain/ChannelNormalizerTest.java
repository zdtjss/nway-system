package com.nway.system.message.domain;

import com.nway.system.common.exception.NwaySystemException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 渠道归一化：规范编码与过渡别名、popup 约束。
 */
class ChannelNormalizerTest {

    @Test
    @DisplayName("inner 归一到 inbox，默认不弹窗")
    void innerAliasMapsToInbox() {
        ChannelNormalizer.NormalizedChannels normalized = ChannelNormalizer.normalize(List.of("inner"), null);
        assertThat(normalized.channels()).containsExactly(MessageChannel.INBOX);
        assertThat(normalized.popup()).isFalse();
    }

    @Test
    @DisplayName("inner_pop 归一到 inbox 并置 popup=true")
    void innerPopAliasSetsPopup() {
        ChannelNormalizer.NormalizedChannels normalized = ChannelNormalizer.normalize(List.of("inner_pop"), false);
        assertThat(normalized.channels()).containsExactly(MessageChannel.INBOX);
        assertThat(normalized.popup()).isTrue();
    }

    @Test
    @DisplayName("同时包含 inner 与 inner_pop 去重为 inbox + popup")
    void deduplicatesAliases() {
        ChannelNormalizer.NormalizedChannels normalized =
                ChannelNormalizer.normalize(List.of("inner", "inner_pop", "inbox"), null);
        assertThat(normalized.channels()).containsExactly(MessageChannel.INBOX);
        assertThat(normalized.popup()).isTrue();
    }

    @Test
    @DisplayName("popup=true 但渠道不含 inbox 被拒绝")
    void popupRequiresInbox() {
        assertThatThrownBy(() -> ChannelNormalizer.normalize(List.of("email"), true))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("弹窗提醒仅支持站内信渠道");
    }

    @Test
    @DisplayName("未知渠道与空渠道被拒绝")
    void rejectsUnknownAndEmptyChannels() {
        assertThatThrownBy(() -> ChannelNormalizer.normalize(List.of("wechat"), null))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("无效的消息渠道");
        assertThatThrownBy(() -> ChannelNormalizer.normalize(List.of(), null))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("发送渠道不能为空");
    }

    @Test
    @DisplayName("钉钉渠道支持规范编码与 dingding 别名")
    void dingtalkNormalized() {
        assertThat(ChannelNormalizer.normalize(List.of("dingtalk"), null).channels())
                .containsExactly(MessageChannel.DINGTALK);
        assertThat(ChannelNormalizer.normalize(List.of("dingding"), null).channels())
                .containsExactly(MessageChannel.DINGTALK);
        assertThat(ChannelNormalizer.normalizeSingle("dingtalk")).isEqualTo(MessageChannel.DINGTALK);
    }

    @Test
    @DisplayName("多渠道保持输入顺序")
    void keepsChannelOrder() {
        ChannelNormalizer.NormalizedChannels normalized =
                ChannelNormalizer.normalize(List.of("inbox", "sms", "email"), null);
        assertThat(normalized.channels()).containsExactly(MessageChannel.INBOX, MessageChannel.SMS, MessageChannel.EMAIL);
    }
}
