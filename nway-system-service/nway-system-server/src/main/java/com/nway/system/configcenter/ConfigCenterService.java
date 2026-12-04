package com.nway.system.configcenter;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
import com.nway.system.config.properties.JwtProperties;
import com.nway.system.configcenter.web.model.ConfigImportResult;
import com.nway.system.configcenter.web.model.ConfigItemVo;
import com.nway.system.configcenter.web.model.ConfigSaveRequest;
import com.nway.system.jwt.JwtKeyMaterial;
import com.nway.system.jwt.JwtKeyProvider;
import com.nway.system.jwt.JwtKeyScope;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 配置中心管理服务：列表、保存、恢复默认、从环境导入与重载。
 *
 * @author nway
 */
@Slf4j
@Service
public class ConfigCenterService {

    private static final String SOURCE_DB = ConfigSourceManager.SOURCE_DB;

    private final NwayConfigService configService;
    private final ConfigSourceManager sourceManager;
    private final SysConfigItemDao configItemDao;
    private final ConfigCipher configCipher;
    private final ConfigValueValidator configValueValidator;
    private final ConfigChangeAudit configChangeAudit;
    private final JwtKeyProvider jwtKeyProvider;
    private final JwtProperties jwtProperties;

    public ConfigCenterService(NwayConfigService configService,
                               ConfigSourceManager sourceManager,
                               SysConfigItemDao configItemDao,
                               ConfigCipher configCipher,
                               ConfigValueValidator configValueValidator,
                               ConfigChangeAudit configChangeAudit,
                               JwtKeyProvider jwtKeyProvider,
                               JwtProperties jwtProperties) {
        this.configService = configService;
        this.sourceManager = sourceManager;
        this.configItemDao = configItemDao;
        this.configCipher = configCipher;
        this.configValueValidator = configValueValidator;
        this.configChangeAudit = configChangeAudit;
        this.jwtKeyProvider = jwtKeyProvider;
        this.jwtProperties = jwtProperties;
    }

    /**
     * 注册表全量配置 + 当前生效值/来源。
     */
    public List<ConfigItemVo> list() {
        Map<String, SysConfigItem> overrides = new HashMap<>();
        try {
            for (SysConfigItem item : configItemDao.listUsing()) {
                overrides.put(item.getConfigKey(), item);
            }
        } catch (Exception e) {
            // 表未初始化时仍可查看 ENV/默认值，由状态卡提示 DB 不可用
            log.warn("读取配置覆盖表失败，仅展示环境/默认值：{}", e.getMessage());
        }
        List<ConfigItemVo> result = new ArrayList<>();
        for (ConfigKeyDefinition definition : ConfigKeyRegistry.all()) {
            SysConfigItem override = overrides.get(definition.key());
            String value = effectiveValue(definition);
            String source = configService.effectiveSource(definition.key());
            result.add(new ConfigItemVo(
                    definition.key(),
                    definition.name(),
                    definition.group(),
                    definition.type().name(),
                    definition.sensitive() && value != null && !value.isEmpty() ? "******" : value,
                    source,
                    value != null && !value.isEmpty(),
                    definition.sensitive(),
                    definition.editable(),
                    definition.restartRequired(),
                    definition.remark(),
                    override == null ? null : override.getVersion(),
                    override != null,
                    override == null ? null : override.getModifiedTime()));
        }
        return result;
    }

    /**
     * 保存覆盖值；仅 DB 源可写，敏感项留空表示不修改。
     *
     * @return true 表示发生了变更；false 表示未做修改（敏感项留空/占位值）
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean save(ConfigSaveRequest request) {
        if (request == null || request.configKey() == null || request.configKey().isBlank()) {
            throw new NwaySystemException("配置键不能为空");
        }
        ConfigKeyDefinition definition = requireEditable(request.configKey());
        assertDbWritable();

        SysConfigItem existing = configItemDao.getByKey(definition.key());
        String raw = request.configValue();
        // null / __UNCHANGED__ 表示不修改；敏感项留空同样视为不修改（避免掩码值被当成新值）
        if (raw == null || NwayConfigService.UNCHANGED.equals(raw)
                || (definition.sensitive() && raw.isBlank())) {
            if (existing == null && definition.sensitive()) {
                throw new NwaySystemException("敏感配置需要输入值：" + definition.key());
            }
            return false;
        }
        configValueValidator.validate(definition, raw);
        if ("nway.jwt.signing-alg".equals(definition.key())) {
            assertSigningKeyReady(raw);
        }
        String oldValue = effectiveValue(definition);
        String stored = definition.sensitive() ? configCipher.encrypt(raw) : raw;
        if (existing == null) {
            SysConfigItem item = new SysConfigItem();
            fillDefinition(item, definition);
            item.setConfigValue(stored);
            item.setVersion(0L);
            LocalDateTime now = LocalDateTime.now();
            item.setCreatorId(currentEmployeeId());
            item.setCreatorName(currentRealName());
            item.setCreateTime(now);
            item.setModifiedTime(now);
            configItemDao.insert(item);
        } else {
            long expected = existing.getVersion() == null ? 0L : existing.getVersion();
            if (request.version() != null && request.version() != expected) {
                throw new NwaySystemException("配置已被其他管理员修改，请刷新后重试");
            }
            SysConfigItem item = new SysConfigItem();
            item.setId(existing.getId());
            fillDefinition(item, definition);
            item.setConfigValue(stored);
            item.setVersion(expected + 1);
            item.setModifierId(currentEmployeeId());
            item.setModifierName(currentRealName());
            item.setModifiedTime(LocalDateTime.now());
            int updated = configItemDao.updateWithVersion(item, expected);
            if (updated == 0) {
                throw new NwaySystemException("配置已被其他管理员修改，请刷新后重试");
            }
        }
        configChangeAudit.record("save", definition.key(), oldValue, raw, definition.sensitive());
        reloadAfterCommit();
        return true;
    }

    /**
     * 恢复默认值：删除 DB 覆盖，回退 Environment / 注册表默认值。
     */
    @Transactional(rollbackFor = Exception.class)
    public void reset(String configKey) {
        ConfigKeyDefinition definition = requireEditable(configKey);
        assertDbWritable();
        if (configItemDao.getByKey(definition.key()) == null) {
            return;
        }
        String oldValue = effectiveValue(definition);
        configItemDao.deleteByKey(definition.key());
        configChangeAudit.record("reset", definition.key(), oldValue, "(默认值)", definition.sensitive());
        reloadAfterCommit();
    }

    /**
     * 将当前 Environment 中的值导入 DB，作为后续热更的基线。
     * <p>
     * 默认只插入缺失的非敏感 key；{@code force=true} 时才覆盖已有值并包含非 JWT 敏感项。
     * JWT 密钥类配置（secret/open-secret/legacy-hs256-secrets/key-set）始终跳过。
     */
    @Transactional(rollbackFor = Exception.class)
    public ConfigImportResult importEnv(boolean force) {
        assertDbWritable();
        int inserted = 0;
        int updated = 0;
        int skipped = 0;
        List<String> skippedKeys = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        for (ConfigKeyDefinition definition : ConfigKeyRegistry.all()) {
            if (isJwtSecret(definition.key())) {
                skipped++;
                skippedKeys.add(definition.key());
                continue;
            }
            if (!definition.editable()) {
                continue;
            }
            if (!force && definition.sensitive()) {
                skipped++;
                skippedKeys.add(definition.key());
                continue;
            }
            String value = configService.environmentValue(definition.key());
            if (value == null) {
                skipped++;
                skippedKeys.add(definition.key());
                continue;
            }
            configValueValidator.validate(definition, value);
            SysConfigItem existing = configItemDao.getByKey(definition.key());
            if (existing != null && !force) {
                skipped++;
                skippedKeys.add(definition.key());
                continue;
            }
            String stored = definition.sensitive() ? configCipher.encrypt(value) : value;
            if (existing == null) {
                SysConfigItem item = new SysConfigItem();
                fillDefinition(item, definition);
                item.setConfigValue(stored);
                item.setVersion(0L);
                item.setCreatorId(currentEmployeeId());
                item.setCreatorName(currentRealName());
                item.setCreateTime(now);
                item.setModifiedTime(now);
                configItemDao.insert(item);
                inserted++;
            } else {
                long expected = existing.getVersion() == null ? 0L : existing.getVersion();
                SysConfigItem item = new SysConfigItem();
                item.setId(existing.getId());
                fillDefinition(item, definition);
                item.setConfigValue(stored);
                item.setVersion(expected + 1);
                item.setModifierId(currentEmployeeId());
                item.setModifierName(currentRealName());
                item.setModifiedTime(now);
                if (configItemDao.updateWithVersion(item, expected) > 0) {
                    updated++;
                } else {
                    skipped++;
                    skippedKeys.add(definition.key());
                }
            }
        }
        if (inserted + updated > 0) {
            reloadAfterCommit();
        }
        configChangeAudit.record("importEnv", "(importEnv)", "force=" + force,
                "inserted=" + inserted + ";updated=" + updated + ";skipped=" + skipped, false);
        return new ConfigImportResult(inserted, updated, skipped, List.copyOf(skippedKeys));
    }

    /**
     * 重新加载当前配置源并广播 hash。
     */
    public ConfigSourceStatus reload() {
        ConfigSourceStatus before = sourceManager.status();
        ConfigSourceStatus after = sourceManager.reloadAndPublish();
        configChangeAudit.record("reload", "(reload)",
                before.source() + ":" + before.hash(), after.source() + ":" + after.hash(), false);
        return after;
    }

    public ConfigSourceStatus status() {
        return sourceManager.status();
    }

    public ConfigSourceStatus switchSource(String source) {
        String oldSource = sourceManager.status().source();
        ConfigSourceStatus status = sourceManager.switchSource(source);
        configChangeAudit.record("switchSource", "nway.config.source", oldSource, status.source(), false);
        return status;
    }

    private String effectiveValue(ConfigKeyDefinition definition) {
        if (definition.type() == ConfigValueType.LIST) {
            return String.join(ConfigKeyRegistry.LIST_SEPARATOR, configService.getList(definition.key()));
        }
        return configService.getString(definition.key());
    }

    private ConfigKeyDefinition requireEditable(String configKey) {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get(configKey);
        if (definition == null) {
            throw new NwaySystemException("配置键未注册，禁止修改：" + configKey);
        }
        if (!definition.editable()) {
            throw new NwaySystemException("启动配置只读，修改需重启：" + configKey);
        }
        return definition;
    }

    private void assertDbWritable() {
        ConfigSourceStatus status = sourceManager.status();
        if (!SOURCE_DB.equals(status.source())) {
            throw new NwaySystemException("当前配置源为 " + status.source() + "，请先切换到 db 再修改");
        }
    }

    /**
     * HS → 非对称切换前检查 ACTIVE 签名密钥，避免一次误操作让所有登录/续期失败。
     * <p>
     * 开放平台是否启用没有独立开关，以 {@code open-secret} 已配置或 OPEN scope 已存在密钥为准。
     */
    private void assertSigningKeyReady(String newAlg) {
        if (newAlg == null) {
            return;
        }
        String alg = newAlg.trim().toUpperCase(java.util.Locale.ROOT);
        boolean asymmetric = alg.startsWith("RS") || alg.startsWith("ES");
        if (!asymmetric) {
            return;
        }
        String current = jwtProperties.getSigningAlg();
        if (current != null && (current.startsWith("RS") || current.startsWith("ES"))) {
            return;
        }
        assertActiveKey(JwtKeyScope.USER, "USER");
        if (openPlatformEnabled()) {
            assertActiveKey(JwtKeyScope.OPEN, "OPEN");
        }
    }

    private void assertActiveKey(JwtKeyScope scope, String label) {
        JwtKeyMaterial active = jwtKeyProvider.signingKey(scope);
        if (active == null || active.privateKey() == null) {
            throw new NwaySystemException("切换到非对称签发前，请先为 " + label
                    + " 作用域 prepare 并 activate 可用私钥的密钥");
        }
    }

    private boolean openPlatformEnabled() {
        String openSecret = jwtProperties.getOpenSecret();
        if (openSecret != null && !openSecret.isBlank()) {
            return true;
        }
        return !jwtKeyProvider.keySet(JwtKeyScope.OPEN).keys().isEmpty();
    }

    private static boolean isJwtSecret(String configKey) {
        return "nway.jwt.secret".equals(configKey)
                || "nway.jwt.open-secret".equals(configKey)
                || "nway.jwt.legacy-hs256-secrets".equals(configKey)
                || "nway.jwt.key-set".equals(configKey);
    }

    private static void fillDefinition(SysConfigItem item, ConfigKeyDefinition definition) {
        item.setConfigKey(definition.key());
        item.setValueType(definition.type().name());
        item.setConfigGroup(definition.group());
        item.setConfigName(definition.name());
        item.setRemark(definition.remark());
        item.setSensitive(definition.sensitive());
        item.setEditable(definition.editable());
        item.setStatus("using");
        item.setSource(SOURCE_DB);
    }

    private void reloadAfterCommit() {
        runAfterCommit(() -> sourceManager.reloadAndPublish());
    }

    private static void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safelyRun(action);
                }
            });
        } else {
            safelyRun(action);
        }
    }

    private static void safelyRun(Runnable action) {
        try {
            action.run();
        } catch (Exception e) {
            log.warn("配置变更后重载失败，将在 60 秒轮询后生效：{}", e.getMessage());
        }
    }

    private static String currentEmployeeId() {
        LoginUser user = LoginUserContext.current();
        return user == null || user.getEmployeeId() == null ? "system" : user.getEmployeeId();
    }

    private static String currentRealName() {
        LoginUser user = LoginUserContext.current();
        return user == null || user.getRealName() == null ? "系统" : user.getRealName();
    }
}
