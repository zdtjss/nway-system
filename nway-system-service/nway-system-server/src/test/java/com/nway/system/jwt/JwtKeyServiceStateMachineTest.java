package com.nway.system.jwt;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.config.properties.JwtProperties;
import com.nway.system.jwt.web.model.JwtKeyStatusVo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 密钥状态机：prepare / activate / retire / emergency-rotate / rollback、版本单调、单 ACTIVE 与并发。
 */
class JwtKeyServiceStateMachineTest {

    private FakeSysJwtKeyDao keyDao;
    private JwtProperties jwtProperties;
    private JwtKeyProvider keyProvider;
    private JwtKeyService service;

    @BeforeEach
    void setUp() {
        keyDao = new FakeSysJwtKeyDao();
        jwtProperties = new JwtProperties();
        jwtProperties.getRotation().setPropagationWaitSeconds(0);
        jwtProperties.getRotation().setGraceHours(26);
        JwtKeyCrypto keyCrypto = mock(JwtKeyCrypto.class);
        when(keyCrypto.encrypt(anyString())).thenReturn("v1:cipher");
        keyProvider = mock(JwtKeyProvider.class);
        when(keyProvider.writable()).thenReturn(true);
        JwtKeyVersionPublisher publisher = mock(JwtKeyVersionPublisher.class);
        JwtKeyAudit audit = mock(JwtKeyAudit.class);
        service = new JwtKeyService(keyDao, keyCrypto, keyProvider, jwtProperties, publisher, audit);
    }

    @Test
    @DisplayName("prepare：重复 PREPARED 被拒绝，仅保留一个")
    void prepareRejectsDuplicatePrepared() {
        JwtKeyStatusVo first = service.prepare("USER", "RS256");
        assertThat(first.preparedKid()).isNotBlank();

        assertThatThrownBy(() -> service.prepare("USER", "RS256"))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("已存在待激活密钥");
        assertThat(preparedCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("只读密钥源拒绝轮换，算法仅支持 RS256/ES256")
    void rejectsReadOnlySourceAndUnsupportedAlg() {
        assertThatThrownBy(() -> service.prepare("USER", "HS256"))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("仅支持 RS256 / ES256");

        when(keyProvider.writable()).thenReturn(false);
        assertThatThrownBy(() -> service.prepare("USER", "RS256"))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("只读");
    }

    @Test
    @DisplayName("activate：传播等待、force、旧 ACTIVE 转 PREVIOUS")
    void activateWaitsAndMovesOldActiveToPrevious() {
        jwtProperties.getRotation().setPropagationWaitSeconds(300);
        String firstKid = service.prepare("USER", "RS256").preparedKid();
        assertThatThrownBy(() -> service.activate("USER", firstKid, false))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("传播等待期");
        service.activate("USER", firstKid, true);
        assertThat(service.status(JwtKeyScope.USER).activeKid()).isEqualTo(firstKid);

        jwtProperties.getRotation().setPropagationWaitSeconds(0);
        String secondKid = service.prepare("USER", "RS256").preparedKid();
        service.activate("USER", secondKid, true);

        assertThat(service.status(JwtKeyScope.USER).activeKid()).isEqualTo(secondKid);
        assertThat(keyDao.findByKid("USER", firstKid).status()).isEqualTo("PREVIOUS");
        assertThat(keyDao.findByKid("USER", firstKid).retireAt()).isNotNull();
    }

    @Test
    @DisplayName("retire：ACTIVE 拒绝，PREVIOUS 幂等退役")
    void retireRules() {
        String activeKid = prepareAndActivate("RS256");
        assertThatThrownBy(() -> service.retire("USER", activeKid))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("emergency-rotate");

        String nextKid = service.prepare("USER", "RS256").preparedKid();
        service.activate("USER", nextKid, true);
        service.retire("USER", activeKid);
        assertThat(keyDao.findByKid("USER", activeKid).status()).isEqualTo("RETIRED");

        long versionAfterRetire = keyDao.version("USER");
        service.retire("USER", activeKid);
        assertThat(keyDao.version("USER")).isEqualTo(versionAfterRetire);
    }

    @Test
    @DisplayName("emergency-rotate：旧 ACTIVE 立即 RETIRED，新密钥 ACTIVE")
    void emergencyRotateRetiresActiveImmediately() {
        String oldKid = prepareAndActivate("RS256");

        JwtKeyStatusVo status = service.emergencyRotate("USER", "ES256");

        assertThat(status.activeKid()).isNotBlank().isNotEqualTo(oldKid);
        assertThat(keyDao.findByKid("USER", oldKid).status()).isEqualTo("RETIRED");
        assertThat(activeCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("rollback：宽限期内可回滚，过期 PREVIOUS 拒绝")
    void rollbackRules() {
        String firstKid = prepareAndActivate("RS256");
        String secondKid = service.prepare("USER", "RS256").preparedKid();
        service.activate("USER", secondKid, true);

        service.rollback("USER", firstKid);
        assertThat(service.status(JwtKeyScope.USER).activeKid()).isEqualTo(firstKid);
        assertThat(keyDao.findByKid("USER", secondKid).status()).isEqualTo("PREVIOUS");

        String thirdKid = service.prepare("USER", "RS256").preparedKid();
        service.activate("USER", thirdKid, true);
        assertThat(keyDao.findByKid("USER", firstKid).status()).isEqualTo("PREVIOUS");
        keyDao.setRetireAt("USER", firstKid, LocalDateTime.now().minusHours(1));
        assertThatThrownBy(() -> service.rollback("USER", firstKid))
                .isInstanceOf(NwaySystemException.class)
                .hasMessageContaining("已过宽限期");
    }

    @Test
    @DisplayName("版本单调递增且任意时刻只有一个 ACTIVE")
    void versionMonotonicAndSingleActive() {
        long start = keyDao.version("USER");
        String firstKid = prepareAndActivate("RS256");
        String secondKid = service.prepare("USER", "RS256").preparedKid();
        service.activate("USER", secondKid, true);
        service.rollback("USER", firstKid);
        service.retire("USER", secondKid);

        assertThat(keyDao.version("USER")).isGreaterThan(start);
        assertThat(activeCount()).isEqualTo(1);
        assertThat(service.status(JwtKeyScope.USER).activeKid()).isEqualTo(firstKid);
    }

    @Test
    @DisplayName("并发 prepare：最终仅一个 PREPARED")
    void concurrentPrepareKeepsSinglePrepared() throws Exception {
        AtomicInteger failures = new AtomicInteger();
        runConcurrently(2, index -> {
            try {
                service.prepare("USER", "RS256");
            } catch (NwaySystemException e) {
                failures.incrementAndGet();
            }
        });

        assertThat(failures.get()).isEqualTo(1);
        assertThat(preparedCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("并发 activate 不同密钥：最终仅一个 ACTIVE")
    void concurrentActivateKeepsSingleActive() throws Exception {
        String firstKid = service.prepare("USER", "RS256").preparedKid();
        // prepare 不允许同时存在两个 PREPARED，直接构造第二把用于并发激活
        keyDao.insert("USER", "manual-kid", "RS256", "PREPARED", "v1:cipher", "{}",
                0, "tester");
        runConcurrently(2, index -> service.activate("USER", index == 0 ? firstKid : "manual-kid", true));

        assertThat(activeCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("并发 activate 同一 kid：仅一次成功")
    void concurrentActivateSameKidOnlyOnce() throws Exception {
        String kid = service.prepare("USER", "RS256").preparedKid();
        AtomicInteger failures = new AtomicInteger();
        runConcurrently(2, index -> {
            try {
                service.activate("USER", kid, true);
            } catch (NwaySystemException e) {
                failures.incrementAndGet();
            }
        });

        assertThat(failures.get()).isEqualTo(1);
        assertThat(activeCount()).isEqualTo(1);
    }

    private String prepareAndActivate(String alg) {
        String kid = service.prepare("USER", alg).preparedKid();
        service.activate("USER", kid, true);
        return kid;
    }

    private int preparedCount() {
        return (int) keyDao.listByScope("USER").stream()
                .filter(row -> "PREPARED".equals(row.status())).count();
    }

    private int activeCount() {
        return (int) keyDao.listByScope("USER").stream()
                .filter(row -> "ACTIVE".equals(row.status())).count();
    }

    private static void runConcurrently(int threads, java.util.function.IntConsumer task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            for (int i = 0; i < threads; i++) {
                int index = i;
                pool.submit(() -> {
                    try {
                        start.await();
                        task.accept(index);
                    } catch (Throwable ignored) {
                        // 业务异常由各用例自行计数
                    }
                });
            }
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * 内存版 DAO：用行锁语义模拟 meta 版本自增与密钥行更新。
     */
    private static final class FakeSysJwtKeyDao extends SysJwtKeyDao {

        private final Map<String, SysJwtKeyRow> rows = new LinkedHashMap<>();
        private final Map<String, Long> versions = new LinkedHashMap<>();
        private final Object lock = new Object();
        private long sequence = 0L;

        private FakeSysJwtKeyDao() {
            super(new JdbcTemplate());
        }

        @Override
        public List<SysJwtKeyRow> listByScope(String scope) {
            synchronized (lock) {
                return rows.values().stream()
                        .filter(row -> scope.equals(row.keyScope()))
                        .sorted(Comparator.comparingLong(SysJwtKeyRow::id))
                        .toList();
            }
        }

        @Override
        public List<SysJwtKeyRow> listForStatus(String scope, LocalDateTime retiredCutoff) {
            synchronized (lock) {
                return rows.values().stream()
                        .filter(row -> scope.equals(row.keyScope()))
                        .filter(row -> !("RETIRED".equals(row.status()) && row.retireAt() != null
                                && row.retireAt().isBefore(retiredCutoff)))
                        .sorted(Comparator.comparing(SysJwtKeyRow::activateAt,
                                Comparator.nullsLast(Comparator.reverseOrder())))
                        .toList();
            }
        }

        @Override
        public SysJwtKeyRow findByKid(String scope, String kid) {
            synchronized (lock) {
                return rows.get(scope + "|" + kid);
            }
        }

        @Override
        public int insert(String scope, String kid, String alg, String status, String privateKeyCipher,
                          String publicKeyJwk, long keyVersion, String operator) {
            synchronized (lock) {
                SysJwtKeyRow row = new SysJwtKeyRow(++sequence, scope, kid, alg, status,
                        privateKeyCipher, publicKeyJwk, keyVersion, null, null, operator,
                        LocalDateTime.now(), operator, null);
                rows.put(scope + "|" + kid, row);
                return 1;
            }
        }

        @Override
        public int updateStatus(String scope, String kid, String status, LocalDateTime activateAt,
                                LocalDateTime retireAt, String operator) {
            synchronized (lock) {
                SysJwtKeyRow row = rows.get(scope + "|" + kid);
                if (row == null) {
                    return 0;
                }
                rows.put(scope + "|" + kid, new SysJwtKeyRow(row.id(), row.keyScope(), row.kid(),
                        row.alg(), status, row.privateKeyCipher(), row.publicKeyJwk(),
                        row.keyVersion(), activateAt, retireAt, row.createdBy(), row.createdTime(),
                        operator, LocalDateTime.now()));
                return 1;
            }
        }

        @Override
        public int updateActiveStatus(String scope, String status, LocalDateTime retireAt, String operator) {
            synchronized (lock) {
                int updated = 0;
                for (SysJwtKeyRow row : new ArrayList<>(rows.values())) {
                    if (scope.equals(row.keyScope()) && "ACTIVE".equals(row.status())) {
                        updateStatus(scope, row.kid(), status, row.activateAt(), retireAt, operator);
                        updated++;
                    }
                }
                return updated;
            }
        }

        @Override
        public long version(String scope) {
            synchronized (lock) {
                return versions.getOrDefault(scope, 0L);
            }
        }

        @Override
        public long nextVersion(String scope, String operator) {
            synchronized (lock) {
                long next = versions.merge(scope, 1L, Long::sum);
                return next;
            }
        }

        private void setRetireAt(String scope, String kid, LocalDateTime retireAt) {
            synchronized (lock) {
                SysJwtKeyRow row = rows.get(scope + "|" + kid);
                rows.put(scope + "|" + kid, new SysJwtKeyRow(row.id(), row.keyScope(), row.kid(),
                        row.alg(), row.status(), row.privateKeyCipher(), row.publicKeyJwk(),
                        row.keyVersion(), row.activateAt(), retireAt, row.createdBy(),
                        row.createdTime(), row.updatedBy(), row.updatedTime()));
            }
        }
    }
}
