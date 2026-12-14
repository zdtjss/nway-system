package com.nway.system.jwt;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.config.properties.JwtProperties;
import com.nway.system.jwt.web.model.JwtKeyStatusVo;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;

/**
 * JWT 密钥生命周期管理：prepare / activate / retire / emergency-rotate / rollback。
 * <p>
 * 状态变更在事务内通过 {@code sys_jwt_key_meta} 行锁串行化，保证版本单调与单 ACTIVE；
 * 提交后重载本地快照并广播版本。
 *
 * @author nway
 */
@Slf4j
@Service
public class JwtKeyService {

    private final SysJwtKeyDao keyDao;
    private final JwtKeyCrypto keyCrypto;
    private final JwtKeyProvider keyProvider;
    private final JwtProperties jwtProperties;
    private final JwtKeyVersionPublisher versionPublisher;
    private final JwtKeyAudit keyAudit;

    public JwtKeyService(SysJwtKeyDao keyDao, JwtKeyCrypto keyCrypto, JwtKeyProvider keyProvider,
                         JwtProperties jwtProperties, JwtKeyVersionPublisher versionPublisher,
                         JwtKeyAudit keyAudit) {
        this.keyDao = keyDao;
        this.keyCrypto = keyCrypto;
        this.keyProvider = keyProvider;
        this.jwtProperties = jwtProperties;
        this.versionPublisher = versionPublisher;
        this.keyAudit = keyAudit;
    }

    /**
     * 生成并准备新密钥：公钥立即进入 JWKS，状态 PREPARED，版本 +1。
     */
    @Transactional(rollbackFor = Exception.class)
    public synchronized JwtKeyStatusVo prepare(String scopeValue, String algValue) {
        JwtKeyScope scope = JwtKeyScope.parse(scopeValue);
        String alg = resolveAlg(algValue);
        assertWritable();
        String operator = operator();
        // 先锁 meta 行再检查 PREPARED，避免双实例并发时各自生成一个 PREPARED；
        // 检查失败抛异常会回滚本次版本自增。
        long version = keyDao.nextVersion(scope.name(), operator);
        for (SysJwtKeyRow row : keyDao.listByScope(scope.name())) {
            if (JwtKeyStatus.PREPARED.name().equals(row.status())) {
                throw new NwaySystemException("已存在待激活密钥，请先 activate 或 retire：kid=" + row.kid());
            }
        }
        JwkUtils.GeneratedKey generated = JwkUtils.generate(alg);
        keyDao.insert(scope.name(), generated.kid(), alg, JwtKeyStatus.PREPARED.name(),
                keyCrypto.encrypt(Base64.getEncoder().encodeToString(generated.privateKey().getEncoded())),
                generated.publicJwk(), version, operator);
        afterCommitReload(scope);
        log.info("JWT 密钥已准备 scope={} kid={} alg={} version={}", scope, generated.kid(), alg, version);
        keyAudit.record("prepare", scope, generated.kid(), version);
        return status(scope);
    }

    /**
     * 激活 PREPARED 密钥；旧 ACTIVE 进入 PREVIOUS 并设置宽限期。
     */
    @Transactional(rollbackFor = Exception.class)
    public synchronized JwtKeyStatusVo activate(String scopeValue, String kid, boolean force) {
        JwtKeyScope scope = JwtKeyScope.parse(scopeValue);
        assertWritable();
        requireKey(scope, kid);
        String operator = operator();
        // 先锁 meta 行串行化并发 activate，再重读目标状态，保证最终只有一个 ACTIVE
        long version = keyDao.nextVersion(scope.name(), operator);
        SysJwtKeyRow target = requireKey(scope, kid);
        if (!JwtKeyStatus.PREPARED.name().equals(target.status())) {
            throw new NwaySystemException("只有 PREPARED 密钥可以激活，当前状态：" + target.status());
        }
        long waitSeconds = jwtProperties.getPropagationWaitSeconds();
        if (!force && target.createdTime() != null) {
            LocalDateTime readyAt = target.createdTime().plusSeconds(waitSeconds);
            if (readyAt.isAfter(LocalDateTime.now())) {
                throw new NwaySystemException("密钥仍在传播等待期，请等待至 " + readyAt
                        + " 或使用 force=true 强制激活");
            }
        }
        LocalDateTime now = LocalDateTime.now();
        SysJwtKeyRow active = findActive(scope);
        if (active != null) {
            keyDao.updateStatus(scope.name(), active.kid(), JwtKeyStatus.PREVIOUS.name(),
                    active.activateAt(), now.plusHours(jwtProperties.getGraceHours()), operator);
        }
        keyDao.updateStatus(scope.name(), kid, JwtKeyStatus.ACTIVE.name(), now, null, operator);
        afterCommitReload(scope);
        log.info("JWT 密钥已激活 scope={} kid={} version={} 旧ACTIVE={}",
                scope, kid, version, active == null ? null : active.kid());
        keyAudit.record("activate", scope, kid, version);
        return status(scope);
    }

    /**
     * 退役 PREPARED / PREVIOUS 密钥。
     */
    @Transactional(rollbackFor = Exception.class)
    public synchronized JwtKeyStatusVo retire(String scopeValue, String kid) {
        JwtKeyScope scope = JwtKeyScope.parse(scopeValue);
        assertWritable();
        SysJwtKeyRow target = requireKey(scope, kid);
        if (JwtKeyStatus.RETIRED.name().equals(target.status())) {
            return status(scope);
        }
        String operator = operator();
        long version = keyDao.nextVersion(scope.name(), operator);
        target = requireKey(scope, kid);
        if (JwtKeyStatus.ACTIVE.name().equals(target.status())) {
            throw new NwaySystemException("ACTIVE 密钥不能直接退役，请使用 emergency-rotate");
        }
        if (JwtKeyStatus.RETIRED.name().equals(target.status())) {
            return status(scope);
        }
        keyDao.updateStatus(scope.name(), kid, JwtKeyStatus.RETIRED.name(),
                target.activateAt(), LocalDateTime.now(), operator);
        afterCommitReload(scope);
        log.info("JWT 密钥已退役 scope={} kid={}", scope, kid);
        keyAudit.record("retire", scope, kid, version);
        return status(scope);
    }

    /**
     * 应急轮换：立即生成并激活新密钥，旧 ACTIVE 直接退役。
     */
    @Transactional(rollbackFor = Exception.class)
    public synchronized JwtKeyStatusVo emergencyRotate(String scopeValue, String algValue) {
        JwtKeyScope scope = JwtKeyScope.parse(scopeValue);
        String alg = resolveAlg(algValue);
        assertWritable();
        String operator = operator();
        long version = keyDao.nextVersion(scope.name(), operator);
        LocalDateTime now = LocalDateTime.now();
        keyDao.updateActiveStatus(scope.name(), JwtKeyStatus.RETIRED.name(), now, operator);
        JwkUtils.GeneratedKey generated = JwkUtils.generate(alg);
        keyDao.insert(scope.name(), generated.kid(), alg, JwtKeyStatus.ACTIVE.name(),
                keyCrypto.encrypt(Base64.getEncoder().encodeToString(generated.privateKey().getEncoded())),
                generated.publicJwk(), version, operator);
        keyDao.updateStatus(scope.name(), generated.kid(), JwtKeyStatus.ACTIVE.name(), now, null, operator);
        afterCommitReload(scope);
        log.warn("JWT 密钥已应急轮换 scope={} kid={} version={}", scope, generated.kid(), version);
        keyAudit.record("emergency_rotate", scope, generated.kid(), version);
        return status(scope);
    }

    /**
     * 回滚：把宽限期内的 PREVIOUS 重新激活，版本继续递增。
     */
    @Transactional(rollbackFor = Exception.class)
    public synchronized JwtKeyStatusVo rollback(String scopeValue, String kid) {
        JwtKeyScope scope = JwtKeyScope.parse(scopeValue);
        assertWritable();
        requireKey(scope, kid);
        String operator = operator();
        // 与 activate 相同：先锁 meta 行再重读状态，避免并发回滚产生两个 ACTIVE
        long version = keyDao.nextVersion(scope.name(), operator);
        SysJwtKeyRow target = requireKey(scope, kid);
        if (!JwtKeyStatus.PREVIOUS.name().equals(target.status())) {
            throw new NwaySystemException("只有 PREVIOUS 密钥可以回滚，当前状态：" + target.status());
        }
        if (target.retireAt() != null && target.retireAt().isBefore(LocalDateTime.now())) {
            throw new NwaySystemException("密钥已过宽限期，禁止回滚");
        }
        LocalDateTime now = LocalDateTime.now();
        SysJwtKeyRow active = findActive(scope);
        if (active != null) {
            keyDao.updateStatus(scope.name(), active.kid(), JwtKeyStatus.PREVIOUS.name(),
                    active.activateAt(), now.plusHours(jwtProperties.getGraceHours()), operator);
        }
        keyDao.updateStatus(scope.name(), kid, JwtKeyStatus.ACTIVE.name(), now, null, operator);
        afterCommitReload(scope);
        log.warn("JWT 密钥已回滚 scope={} kid={} version={}", scope, kid, version);
        keyAudit.record("rollback", scope, kid, version);
        return status(scope);
    }

    /**
     * 定时退役到期 PREVIOUS 密钥（{@code nway.jwt.rotation.auto-retire}）。
     * <p>
     * 仅在 DB 源可写时执行；单条失败不影响其它 scope，下一轮继续。
     */
    @Scheduled(fixedDelay = 600_000L, initialDelay = 300_000L)
    @Transactional(rollbackFor = Exception.class)
    public void autoRetire() {
        if (!jwtProperties.isAutoRetire() || !keyProvider.writable()) {
            return;
        }
        for (JwtKeyScope scope : JwtKeyScope.values()) {
            try {
                retireExpired(scope);
            } catch (Exception e) {
                log.warn("JWT 密钥自动退役失败 scope={}：{}", scope, e.getMessage());
            }
        }
    }

    private void retireExpired(JwtKeyScope scope) {
        LocalDateTime now = LocalDateTime.now();
        int retired = 0;
        for (SysJwtKeyRow row : keyDao.listByScope(scope.name())) {
            if (JwtKeyStatus.PREVIOUS.name().equals(row.status())
                    && row.retireAt() != null && !row.retireAt().isAfter(now)) {
                keyDao.updateStatus(scope.name(), row.kid(), JwtKeyStatus.RETIRED.name(),
                        row.activateAt(), row.retireAt(), operator());
                retired++;
            }
        }
        if (retired > 0) {
            long version = keyDao.nextVersion(scope.name(), operator());
            afterCommitReload(scope);
            log.info("JWT 密钥自动退役 scope={} count={} version={}", scope, retired, version);
            keyAudit.record("auto_retire", scope, null, version);
        }
    }

    /**
     * 查询密钥状态（不返回私钥）。
     * <p>
     * 过滤与排序均在 SQL 层完成：退役超过 {@code nway.jwt.rotation.retired-display-days}
     * 天的密钥不返回（数据库记录保留），其余按激活时间倒序。
     */
    public JwtKeyStatusVo status(JwtKeyScope scope) {
        LocalDateTime retiredCutoff = LocalDateTime.now().minusDays(jwtProperties.getRetiredDisplayDays());
        List<SysJwtKeyRow> rows = keyDao.listForStatus(scope.name(), retiredCutoff);
        String activeKid = null;
        String preparedKid = null;
        String previousKid = null;
        List<JwtKeyStatusVo.KeyInfo> keys = new java.util.ArrayList<>(rows.size());
        for (SysJwtKeyRow row : rows) {
            if (JwtKeyStatus.ACTIVE.name().equals(row.status())) {
                activeKid = row.kid();
            } else if (JwtKeyStatus.PREPARED.name().equals(row.status())) {
                preparedKid = row.kid();
            } else if (JwtKeyStatus.PREVIOUS.name().equals(row.status())) {
                previousKid = row.kid();
            }
            keys.add(new JwtKeyStatusVo.KeyInfo(row.kid(), row.alg(), row.status(),
                    row.activateAt(), row.retireAt(), row.createdTime()));
        }
        return new JwtKeyStatusVo(scope.name(), keyDao.version(scope.name()),
                activeKid, preparedKid, previousKid, keys);
    }

    private SysJwtKeyRow requireKey(JwtKeyScope scope, String kid) {
        if (kid == null || kid.isBlank()) {
            throw new NwaySystemException("kid 不能为空");
        }
        SysJwtKeyRow row = keyDao.findByKid(scope.name(), kid);
        if (row == null) {
            throw new NwaySystemException("密钥不存在：scope=" + scope + " kid=" + kid);
        }
        return row;
    }

    private SysJwtKeyRow findActive(JwtKeyScope scope) {
        for (SysJwtKeyRow row : keyDao.listByScope(scope.name())) {
            if (JwtKeyStatus.ACTIVE.name().equals(row.status())) {
                return row;
            }
        }
        return null;
    }

    private void assertWritable() {
        if (!keyProvider.writable()) {
            throw new NwaySystemException("当前 JWT 密钥源只读（env/apollo/nacos），请切换到 db 后再轮换");
        }
    }

    private String resolveAlg(String algValue) {
        String alg = algValue == null || algValue.isBlank()
                ? jwtProperties.getSigningAlg() : algValue.trim().toUpperCase();
        if (!"RS256".equals(alg) && !"ES256".equals(alg)) {
            throw new NwaySystemException("密钥算法仅支持 RS256 / ES256：" + algValue);
        }
        return alg;
    }

    private void afterCommitReload(JwtKeyScope scope) {
        Runnable action = () -> {
            try {
                keyProvider.reload();
                versionPublisher.publish(scope, keyProvider.version(scope));
            } catch (Exception e) {
                log.warn("JWT 密钥变更后重载/广播失败，将在 60 秒轮询后生效：{}", e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private static String operator() {
        LoginUser user = LoginUserContext.current();
        return user == null || user.getEmployeeId() == null ? "system" : user.getEmployeeId();
    }
}
