package com.nway.system.jwt.web.model;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;
import java.util.List;

/**
 * JWT 密钥状态（不包含任何私钥/密钥明文）。
 *
 * @author nway
 */
public record JwtKeyStatusVo(String scope, long version, String activeKid, String preparedKid,
                             String previousKid, List<KeyInfo> keys) {

    public record KeyInfo(String kid, String alg, String status,
                          @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8") LocalDateTime activateAt,
                          @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8") LocalDateTime retireAt,
                          @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "GMT+8") LocalDateTime createdTime) {
    }
}
