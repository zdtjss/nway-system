package com.nway.system.jwt;

import java.time.LocalDateTime;

/**
 * {@code sys_jwt_key} 行。
 *
 * @author nway
 */
public record SysJwtKeyRow(long id, String keyScope, String kid, String alg, String status,
                           String privateKeyCipher, String publicKeyJwk, long keyVersion,
                           LocalDateTime activateAt, LocalDateTime retireAt,
                           String createdBy, LocalDateTime createdTime,
                           String updatedBy, LocalDateTime updatedTime) {
}
