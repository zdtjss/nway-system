package com.nway.system.jwt;

/**
 * JWT 密钥源 SPI。
 * <p>
 * 同一部署只允许一个权威源；{@code env} 源只读，{@code db} 源支持应用内轮换。
 *
 * @author nway
 */
public interface JwtKeySource {

    /** 源类型：db / env。 */
    String type();

    /**
     * 加载指定作用域的密钥快照。
     * <p>
     * 返回的 {@link JwtKeySet#legacyHmacSecrets()} 可为空，由
     * {@link JwtKeyProvider} 统一合并迁移期 legacy 密钥。
     */
    JwtKeySet load(JwtKeyScope scope);

    /**
     * 源端当前版本；支持版本预检的源返回版本号，未知返回 {@code null}。
     * <p>
     * {@link JwtKeyProvider} 在轮询/重载前先比对版本，未变化时跳过硬加载与私钥解密。
     */
    default Long currentVersion(JwtKeyScope scope) {
        return null;
    }

    /** 是否支持应用内轮换。 */
    boolean writable();
}
