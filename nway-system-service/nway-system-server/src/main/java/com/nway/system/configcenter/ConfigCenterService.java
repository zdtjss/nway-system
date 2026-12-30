package com.nway.system.configcenter;

import com.nway.system.common.exception.NwaySystemException;
import com.nway.system.common.security.LoginUser;
import com.nway.system.common.security.LoginUserContext;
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
 * 配置中心管理服务：列表、保存、恢复默认与重载。
 * <p>
 * 启动配置只读展示；运行期配置由 DB / Nacos / Apollo 提供，仅 DB 源允许在管理页写入。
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

    public ConfigCenterService(NwayConfigService configService,
                               ConfigSourceManager sourceManager,
                               SysConfigItemDao configItemDao,
                               ConfigCipher configCipher,
                               ConfigValueValidator configValueValidator,
                               ConfigChangeAudit configChangeAudit,
                               JwtKeyProvider jwtKeyProvider) {
        this.configService = configService;
        this.sourceManager = sourceManager;
        this.configItemDao = configItemDao;
        this.configCipher = configCipher;
        this.configValueValidator = configValueValidator;
        this.configChangeAudit = configChangeAudit;
        this.jwtKeyProvider = jwtKeyProvider;
    }

    /**
     * 注册表配置 + 当前生效值/来源。
     *
     * @param group 配置分组；为空时返回全部分组
     */
    public List<ConfigItemVo> list(String group) {
        boolean filterGroup = group != null && !group.isBlank();
        Map<String, SysConfigItem> overrides = new HashMap<>();
        if (SOURCE_DB.equals(sourceManager.activeType())) {
            try {
                List<SysConfigItem> overrideItems = filterGroup ? configItemDao.listUsingByGroup(group) : configItemDao.listUsing();
                for (SysConfigItem item : overrideItems) {
                    ConfigKeyDefinition definition = ConfigKeyRegistry.get(item.getConfigKey());
                    if (definition != null && definition.runtime()) {
                        overrides.put(item.getConfigKey(), item);
                    }
                }
            } catch (Exception e) {
                // 表未初始化时仍可查看启动配置/默认值，由状态卡提示 DB 不可用
                log.warn("读取配置覆盖表失败，仅展示配置文件/默认值：{}", e.getMessage());
            }
        }
        List<ConfigItemVo> result = new ArrayList<>();
        List<ConfigKeyDefinition> definitions = filterGroup ? ConfigKeyRegistry.byGroup(group) : ConfigKeyRegistry.all();
        for (ConfigKeyDefinition definition : definitions) {
            SysConfigItem override = definition.runtime() ? overrides.get(definition.key()) : null;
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
        ConfigKeyDefinition definition = requireRuntime(request.configKey());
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
            assertSigningKeyAlg(raw);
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
     * 恢复默认值：删除 DB 覆盖，回退注册表默认值。
     */
    @Transactional(rollbackFor = Exception.class)
    public void reset(String configKey) {
        ConfigKeyDefinition definition = requireRuntime(configKey);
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

    private String effectiveValue(ConfigKeyDefinition definition) {
        if (definition.type() == ConfigValueType.LIST) {
            return String.join(ConfigKeyRegistry.LIST_SEPARATOR, configService.getList(definition.key()));
        }
        return configService.getString(definition.key());
    }

    private ConfigKeyDefinition requireRuntime(String configKey) {
        ConfigKeyDefinition definition = ConfigKeyRegistry.get(configKey);
        if (definition == null) {
            throw new NwaySystemException("配置键未注册，禁止修改：" + configKey);
        }
        if (!definition.runtime()) {
            throw new NwaySystemException("启动配置只读，修改需重启：" + configKey);
        }
        return definition;
    }

    private void assertDbWritable() {
        String source = sourceManager.activeType();
        if (!SOURCE_DB.equals(source)) {
            throw new NwaySystemException("当前配置源为 " + source + "，仅 db 源支持页面修改");
        }
    }

    /**
     * 切换签名算法前检查 ACTIVE 密钥，避免配置与密钥算法不一致导致签发失败。
     * <p>
     * 开放平台是否启用没有独立开关，以 OPEN scope 是否已存在密钥为准。
     */
    private void assertSigningKeyAlg(String newAlg) {
        if (newAlg == null || newAlg.isBlank()) {
            return;
        }
        String alg = newAlg.trim().toUpperCase(java.util.Locale.ROOT);
        assertActiveKey(JwtKeyScope.USER, "USER", alg);
        if (openPlatformEnabled()) {
            assertActiveKey(JwtKeyScope.OPEN, "OPEN", alg);
        }
    }

    private void assertActiveKey(JwtKeyScope scope, String label, String alg) {
        JwtKeyMaterial active = jwtKeyProvider.signingKey(scope);
        if (active == null || active.privateKey() == null || !alg.equals(active.alg())) {
            throw new NwaySystemException("切换 JWT 签发算法前，请先为 " + label
                    + " 作用域 prepare 并 activate 算法为 " + alg + " 的密钥");
        }
    }

    private boolean openPlatformEnabled() {
        return !jwtKeyProvider.keySet(JwtKeyScope.OPEN).keys().isEmpty();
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
