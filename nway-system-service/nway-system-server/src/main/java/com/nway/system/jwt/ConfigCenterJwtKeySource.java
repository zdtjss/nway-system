package com.nway.system.jwt;

import com.nway.system.configcenter.ConfigSource;

import java.util.Map;

/**
 * 配置中心（Apollo/Nacos）密钥源：读取 {@code nway.jwt.key-set} JSON，只读。
 * <p>
 * 与 ENV 源共用同一份 JSON 格式（见 {@link EnvJwtKeySource}），
 * 用于由配置中心统一下发非对称密钥的场景。
 *
 * @author nway
 */
public class ConfigCenterJwtKeySource implements JwtKeySource {

    private static final String KEY_SET = "nway.jwt.key-set";

    private final String type;
    private final ConfigSource delegate;

    public ConfigCenterJwtKeySource(String type, ConfigSource delegate) {
        this.type = type;
        this.delegate = delegate;
    }

    @Override
    public String type() {
        return type;
    }

    @Override
    public JwtKeySet load(JwtKeyScope scope) {
        Map<String, String> values = delegate.load();
        return JwtKeySetJsonLoader.load(values.get(KEY_SET), scope);
    }

    @Override
    public boolean writable() {
        return false;
    }
}
