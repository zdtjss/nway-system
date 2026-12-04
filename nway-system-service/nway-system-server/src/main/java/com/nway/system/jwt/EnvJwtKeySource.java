package com.nway.system.jwt;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * ENV 密钥源：从 {@code nway.jwt.key-set} 读取只读密钥集，未配置时返回空集。
 * <p>
 * 用于未接 DB 的本地开发/测试部署，或由环境变量注入非对称密钥的场景；
 * HMAC legacy 密钥仍由 {@link JwtKeyProvider} 从 {@code nway.jwt.legacy-hs256-secrets} 合并。
 * <p>
 * JSON 格式：
 * <pre>{@code
 * {
 *   "version": 1,
 *   "keys": [
 *     {"kid": "...", "alg": "RS256", "status": "ACTIVE", "scope": "USER",
 *      "privateKey": "base64(pkcs8)", "publicKeyJwk": {"kty": "RSA", "n": "...", "e": "..."}}
 *   ]
 * }
 * }</pre>
 * {@code kid} 缺省时用 RFC 7638 thumbprint；{@code privateKey} 仅签发需要，可省略。
 *
 * @author nway
 */
@Component
public class EnvJwtKeySource implements JwtKeySource {

    public static final String TYPE = "env";

    private final String keySetJson;

    public EnvJwtKeySource(@Value("${nway.jwt.key-set:}") String keySetJson) {
        this.keySetJson = keySetJson;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public JwtKeySet load(JwtKeyScope scope) {
        return JwtKeySetJsonLoader.load(keySetJson, scope);
    }

    @Override
    public boolean writable() {
        return false;
    }
}
