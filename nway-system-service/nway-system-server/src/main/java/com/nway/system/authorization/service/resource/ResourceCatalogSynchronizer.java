package com.nway.system.authorization.service.resource;

import com.nway.system.authorization.dao.ResourceDao;
import com.nway.system.authorization.entity.SysResource;
import com.nway.system.authorization.entity.SysResourceAction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 资源目录同步（代码 → 库）。
 * <p>
 * 注解声明的资源/动作是事实源；启动时把缺失项补登记到 {@code sys_resource} /
 * {@code sys_resource_action}，让存量库无需手工补数据。
 * <p>
 * 生产可设 {@code nway.authz.catalog-sync=false}，此时缺失项交给
 * {@link ResourceManifestValidator} 按 {@code nway.authz.catalog-check} 阻断启动。
 */
@Component
@Order(0)
public class ResourceCatalogSynchronizer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ResourceCatalogSynchronizer.class);

    /** 审计列 creator_id 为 varchar(10)，标记必须不超过 10 字符 */
    private static final String SYNC_ACTOR = "codesync";

    /** 平台内置应用编码 */
    private static final String PLATFORM_APP_CODE = "nway-system";

    private final ResourceManifestProvider manifestProvider;
    private final ResourceDao resourceDao;

    @Value("${nway.authz.catalog-sync:true}")
    private boolean syncEnabled;

    public ResourceCatalogSynchronizer(ResourceManifestProvider manifestProvider, ResourceDao resourceDao) {
        this.manifestProvider = manifestProvider;
        this.resourceDao = resourceDao;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!syncEnabled) {
            log.info("资源目录自动同步已关闭（nway.authz.catalog-sync=false）");
            return;
        }
        ResourceManifest manifest = manifestProvider.rebuild();
        Map<String, SysResource> resources = new HashMap<>();
        for (SysResource resource : resourceDao.listAll()) {
            resources.put(resource.getAppCode() + ":" + resource.getResourceCode(), resource);
        }
        int newResources = 0;
        int newActions = 0;
        for (ResourceManifest.Entry entry : manifest.entries()) {
            if (entry.source() != ResourceManifest.Source.ANNOTATION || entry.resourceCode() == null) {
                continue;
            }
            String key = entry.appCode() + ":" + entry.resourceCode();
            SysResource resource = resources.get(key);
            if (resource == null) {
                resource = insertResourceIfAbsent(entry, key, resources);
                if (resource != null) {
                    newResources++;
                }
                resource = resources.get(key);
            }
            if (resource == null) {
                continue;
            }
            Set<String> actions = new LinkedHashSet<>(entry.actions());
            for (String action : actions) {
                // 词表外动作直接启动失败：避免错误动作进入资源目录后产生永不生效的授权
                if (!ActionVocabulary.isAllowed(action)) {
                    throw new IllegalStateException("注解声明了词表外的动作：" + entry.appCode() + ":"
                            + entry.resourceCode() + ":" + action + "（允许值 "
                            + ActionVocabulary.ALLOWED_ACTIONS + "）");
                }
                if (resourceDao.getAction(resource.getId(), action) == null) {
                    try {
                        resourceDao.insertAction(createAction(resource.getId(), action));
                        newActions++;
                    } catch (DuplicateKeyException e) {
                        // 多实例同时启动：另一实例已登记，按“已存在”处理
                        log.debug("动作已被其他实例登记，跳过：{}:{}", key, action);
                    }
                }
            }
        }
        // 无注解、仅由服务层二次鉴权的动作：集中登记在 ActionVocabulary，必须补登记，
        // 否则策略写入会被判定为「动作未登记」
        ActionVocabulary.SERVICE_ONLY_ACTIONS.forEach((resourceCode, actions) -> {
            for (String action : actions) {
                ensureStandaloneAction(resources, resourceCode, action);
            }
        });
        if (newResources > 0 || newActions > 0) {
            manifestProvider.rebuild();
            log.info("资源目录已同步：新增资源 {} 个、动作 {} 个", newResources, newActions);
        }
    }

    /**
     * 确保「仅服务层二次鉴权」的独立动作在资源目录中存在（资源不存在时一并创建）。
     */
    private void ensureStandaloneAction(Map<String, SysResource> resources,
                                        String resourceCode, String action) {
        String key = PLATFORM_APP_CODE + ":" + resourceCode;
        SysResource resource = resources.get(key);
        if (resource == null) {
            ResourceManifest.Entry entry = new ResourceManifest.Entry("/" + resourceCode,
                    PLATFORM_APP_CODE, resourceCode, List.of(action),
                    ResourceManifest.Source.ANNOTATION, Set.of("*"));
            insertResourceIfAbsent(entry, key, resources);
            resource = resources.get(key);
        }
        if (resource == null) {
            return;
        }
        if (resourceDao.getAction(resource.getId(), action) == null) {
            try {
                resourceDao.insertAction(createAction(resource.getId(), action));
            } catch (DuplicateKeyException e) {
                log.debug("动作已被其他实例登记，跳过：{}:{}", key, action);
            }
        }
    }

    /**
     * 幂等登记资源：唯一键冲突说明其他实例已写入，按“已存在”处理并回读。
     */
    private SysResource insertResourceIfAbsent(ResourceManifest.Entry entry, String key,
                                               Map<String, SysResource> resources) {
        SysResource resource = createResource(entry);
        try {
            resourceDao.insert(resource);
            resources.put(key, resource);
            return resource;
        } catch (DuplicateKeyException e) {
            SysResource existing = resourceDao.getByAppAndCode(entry.appCode(), entry.resourceCode());
            if (existing == null) {
                throw e;
            }
            resources.put(key, existing);
            return null;
        }
    }

    private SysResource createResource(ResourceManifest.Entry entry) {
        SysResource resource = new SysResource();
        resource.setAppCode(entry.appCode());
        resource.setResourceCode(entry.resourceCode());
        resource.setResourceType(SysResource.TYPE_PAGE);
        resource.setName(entry.resourceCode());
        resource.setDescription("由代码注解自动登记");
        resource.setParentId("");
        boolean platform = "nway-system".equals(entry.appCode());
        resource.setTenantScope(platform ? SysResource.SCOPE_PLATFORM : SysResource.SCOPE_SHARED);
        resource.setOwnerTenantCode(platform ? "default" : "public");
        resource.setStatus(SysResource.STATUS_ACTIVE);
        resource.setSource("CODE");
        resource.setSort(0);
        resource.setCreatorId(SYNC_ACTOR);
        resource.setCreateTime(java.time.LocalDateTime.now());
        resource.setIsDeleted(Boolean.FALSE);
        return resource;
    }

    private SysResourceAction createAction(String resourceId, String action) {
        SysResourceAction row = new SysResourceAction();
        row.setResourceId(resourceId);
        row.setAction(action);
        row.setLabel(action);
        row.setRiskLevel(ActionVocabulary.riskLevelOf(action));
        row.setSort(0);
        row.setCreatorId(SYNC_ACTOR);
        row.setCreateTime(java.time.LocalDateTime.now());
        row.setIsDeleted(Boolean.FALSE);
        return row;
    }
}
