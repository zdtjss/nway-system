package com.nway.system.message.channel.sms;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 短信供应商注册表：按配置 nway.message.sms.provider 选择实现，支持热切换。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SmsProviderRegistry {

    private final List<SmsProvider> providers;

    private Map<String, SmsProvider> providerMap = Collections.emptyMap();

    @jakarta.annotation.PostConstruct
    public void init() {
        this.providerMap = providers.stream()
                .collect(Collectors.toUnmodifiableMap(p -> p.providerCode().toLowerCase(Locale.ROOT),
                        Function.identity(), (a, b) -> {
                            throw new IllegalStateException("短信供应商重复注册: " + a.providerCode());
                        }));
        log.info("短信供应商注册完成: {}", providerMap.keySet());
    }

    public SmsProvider get(String providerCode) {
        if (providerCode == null) {
            return null;
        }
        return providerMap.get(providerCode.trim().toLowerCase(Locale.ROOT));
    }
}
