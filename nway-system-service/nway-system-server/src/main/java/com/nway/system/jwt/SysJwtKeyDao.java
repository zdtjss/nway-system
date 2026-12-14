package com.nway.system.jwt;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

/**
 * JWT 签名密钥 DAO。
 * <p>
 * 版本号通过 {@code sys_jwt_key_meta} 的原子 upsert + {@code SELECT ... FOR UPDATE}
 * 保证多实例下单调递增，并串行化同一 scope 的状态变更。
 *
 * @author nway
 */
@Repository
public class SysJwtKeyDao {

    private static final String COLUMNS = "id, key_scope, kid, alg, status, private_key_cipher, "
            + "public_key_jwk, key_version, activate_at, retire_at, created_by, created_time, "
            + "updated_by, updated_time";

    private static final RowMapper<SysJwtKeyRow> ROW_MAPPER = (rs, rowNum) -> new SysJwtKeyRow(
            rs.getLong("id"),
            rs.getString("key_scope"),
            rs.getString("kid"),
            rs.getString("alg"),
            rs.getString("status"),
            rs.getString("private_key_cipher"),
            rs.getString("public_key_jwk"),
            rs.getLong("key_version"),
            toLocalDateTime(rs.getTimestamp("activate_at")),
            toLocalDateTime(rs.getTimestamp("retire_at")),
            rs.getString("created_by"),
            toLocalDateTime(rs.getTimestamp("created_time")),
            rs.getString("updated_by"),
            toLocalDateTime(rs.getTimestamp("updated_time")));

    private final JdbcTemplate jdbcTemplate;

    public SysJwtKeyDao(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<SysJwtKeyRow> listByScope(String scope) {
        return jdbcTemplate.query("select " + COLUMNS + " from sys_jwt_key where key_scope = ? order by id",
                ROW_MAPPER, scope);
    }

    /**
     * 密钥状态展示查询：退役早于截止时间的 RETIRED 行不返回（数据保留），
     * 其余按激活时间倒序（MySQL 中 DESC 时 NULL 靠后，未激活的 PREPARED 排在末尾）。
     */
    public List<SysJwtKeyRow> listForStatus(String scope, LocalDateTime retiredCutoff) {
        return jdbcTemplate.query("select " + COLUMNS + " from sys_jwt_key where key_scope = ? "
                        + "and (status <> 'RETIRED' or retire_at is null or retire_at >= ?) "
                        + "order by activate_at desc, id desc",
                ROW_MAPPER, scope, retiredCutoff);
    }

    public SysJwtKeyRow findByKid(String scope, String kid) {
        List<SysJwtKeyRow> rows = jdbcTemplate.query(
                "select " + COLUMNS + " from sys_jwt_key where key_scope = ? and kid = ?",
                ROW_MAPPER, scope, kid);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public int insert(String scope, String kid, String alg, String status, String privateKeyCipher,
                      String publicKeyJwk, long keyVersion, String operator) {
        return jdbcTemplate.update("insert into sys_jwt_key "
                        + "(key_scope, kid, alg, status, private_key_cipher, public_key_jwk, key_version, "
                        + "created_by, created_time, updated_by, updated_time) "
                        + "values (?, ?, ?, ?, ?, ?, ?, ?, now(), ?, now())",
                scope, kid, alg, status, privateKeyCipher, publicKeyJwk, keyVersion, operator, operator);
    }

    public int updateStatus(String scope, String kid, String status, LocalDateTime activateAt,
                            LocalDateTime retireAt, String operator) {
        return jdbcTemplate.update("update sys_jwt_key set status = ?, activate_at = ?, retire_at = ?, "
                        + "updated_by = ?, updated_time = now() where key_scope = ? and kid = ?",
                status, activateAt, retireAt, operator, scope, kid);
    }

    /**
     * 把指定 scope 下所有 ACTIVE 密钥置为指定状态。
     */
    public int updateActiveStatus(String scope, String status, LocalDateTime retireAt, String operator) {
        return jdbcTemplate.update("update sys_jwt_key set status = ?, retire_at = ?, updated_by = ?, "
                + "updated_time = now() where key_scope = ? and status = 'ACTIVE'",
                status, retireAt, operator, scope);
    }

    public long version(String scope) {
        Long version = jdbcTemplate.queryForObject(
                "select version from sys_jwt_key_meta where key_scope = ?", Long.class, scope);
        return version == null ? 0L : version;
    }

    /**
     * 原子递增并返回新版本；行不存在时补插。必须在事务内调用。
     */
    public long nextVersion(String scope, String operator) {
        jdbcTemplate.update("insert into sys_jwt_key_meta (key_scope, version, updated_by, updated_time) "
                        + "values (?, 1, ?, now()) on duplicate key update version = version + 1, "
                        + "updated_by = values(updated_by), updated_time = now()",
                scope, operator);
        Long version = jdbcTemplate.queryForObject(
                "select version from sys_jwt_key_meta where key_scope = ? for update", Long.class, scope);
        return version == null ? 1L : version;
    }

    private static LocalDateTime toLocalDateTime(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toLocalDateTime();
    }
}
