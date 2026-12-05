package com.nway.system.jwt;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 某个作用域在某一版本下的完整密钥快照。
 *
 * @param version 单调递增的密钥集版本
 * @param keys    全部密钥（含 RETIRED）
 * @author nway
 */
public record JwtKeySet(long version, List<JwtKeyMaterial> keys) {

    public static JwtKeySet empty() {
        return new JwtKeySet(0, List.of());
    }

    /** 当前签发密钥；没有 ACTIVE 返回 null。 */
    public JwtKeyMaterial activeKey() {
        for (JwtKeyMaterial key : keys) {
            if (key.status() == JwtKeyStatus.ACTIVE) {
                return key;
            }
        }
        return null;
    }

    /** 参与验签的公钥：PREPARED / ACTIVE / PREVIOUS（RETIRED 不下发）。 */
    public Map<String, JwtKeyMaterial> verificationKeys() {
        Map<String, JwtKeyMaterial> result = new LinkedHashMap<>();
        for (JwtKeyMaterial key : keys) {
            if (key.status() == JwtKeyStatus.PREPARED
                    || key.status() == JwtKeyStatus.ACTIVE
                    || key.status() == JwtKeyStatus.PREVIOUS) {
                result.put(key.kid(), key);
            }
        }
        return result;
    }

    /** JWKS 公钥集合：PREPARED / ACTIVE / PREVIOUS。 */
    public List<JwtKeyMaterial> jwksKeys() {
        return keys.stream()
                .filter(key -> key.status() == JwtKeyStatus.PREPARED
                        || key.status() == JwtKeyStatus.ACTIVE
                        || key.status() == JwtKeyStatus.PREVIOUS)
                .toList();
    }
}
