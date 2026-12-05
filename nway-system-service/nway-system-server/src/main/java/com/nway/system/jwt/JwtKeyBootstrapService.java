package com.nway.system.jwt;

import com.nway.system.config.properties.JwtProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;

/**
 * 首次启动密钥引导。
 * <p>
 * 仅对可写密钥源（DB）生效：目标作用域没有 ACTIVE 密钥时，优先激活已有 PREPARED 密钥，
 * 否则按 {@code nway.jwt.signing-alg} 生成一对新密钥并直接置为 ACTIVE。
 * 通过 {@code sys_jwt_key_meta} 行锁串行化，多实例同时启动也只会生成一份密钥。
 *
 * @author nway
 */
@Slf4j
@Service
public class JwtKeyBootstrapService {

    private static final String OPERATOR = "system";

    private final SysJwtKeyDao keyDao;
    private final JwtKeyCrypto keyCrypto;
    private final JwtProperties jwtProperties;
    private final JwtKeyAudit keyAudit;

    public JwtKeyBootstrapService(SysJwtKeyDao keyDao, JwtKeyCrypto keyCrypto,
                                  JwtProperties jwtProperties, JwtKeyAudit keyAudit) {
        this.keyDao = keyDao;
        this.keyCrypto = keyCrypto;
        this.jwtProperties = jwtProperties;
        this.keyAudit = keyAudit;
    }

    /**
     * 确保指定作用域存在 ACTIVE 密钥；已存在时不做任何变更。
     */
    @Transactional(rollbackFor = Exception.class)
    public void ensureActive(JwtKeyScope scope) {
        if (findActive(scope) != null) {
            return;
        }
        // 锁 meta 行后再检查一次，避免多实例同时生成 ACTIVE 密钥
        long version = keyDao.nextVersion(scope.name(), OPERATOR);
        if (findActive(scope) != null) {
            return;
        }
        SysJwtKeyRow prepared = findPrepared(scope);
        LocalDateTime now = LocalDateTime.now();
        if (prepared != null) {
            keyDao.updateStatus(scope.name(), prepared.kid(), JwtKeyStatus.ACTIVE.name(), now, null, OPERATOR);
            keyAudit.record("bootstrap_activate", scope, prepared.kid(), version);
            log.warn("首次启动已激活 PREPARED JWT 密钥 scope={} kid={}", scope, prepared.kid());
            return;
        }
        String alg = jwtProperties.getSigningAlg();
        JwkUtils.GeneratedKey generated = JwkUtils.generate(alg);
        keyDao.insert(scope.name(), generated.kid(), alg, JwtKeyStatus.ACTIVE.name(),
                keyCrypto.encrypt(Base64.getEncoder().encodeToString(generated.privateKey().getEncoded())),
                generated.publicJwk(), version, OPERATOR);
        keyAudit.record("bootstrap", scope, generated.kid(), version);
        log.warn("首次启动自动生成 JWT 签名密钥 scope={} alg={} kid={} version={}",
                scope, alg, generated.kid(), version);
    }

    private SysJwtKeyRow findActive(JwtKeyScope scope) {
        for (SysJwtKeyRow row : keyDao.listByScope(scope.name())) {
            if (JwtKeyStatus.ACTIVE.name().equals(row.status())) {
                return row;
            }
        }
        return null;
    }

    private SysJwtKeyRow findPrepared(JwtKeyScope scope) {
        List<SysJwtKeyRow> rows = keyDao.listByScope(scope.name());
        for (SysJwtKeyRow row : rows) {
            if (JwtKeyStatus.PREPARED.name().equals(row.status())) {
                return row;
            }
        }
        return null;
    }
}
