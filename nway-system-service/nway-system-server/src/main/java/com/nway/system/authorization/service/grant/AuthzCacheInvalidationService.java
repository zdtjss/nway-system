package com.nway.system.authorization.service.grant;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Collection;

/**
 * 授权缓存统一失效。
 * <p>
 * 授权写入 / 角色与岗位绑定变更后：
 * <ol>
 *   <li>事务内递增全局授权版本（保证提交后跨实例可见）；</li>
 *   <li>事务提交后失效唯一的授权缓存 {@link GrantCacheService}，避免提交前失效被并发请求回填旧数据。</li>
 * </ol>
 *
 * @author nway
 */
@Service
public class AuthzCacheInvalidationService {

    private final AuthzVersionService versionService;
    private final GrantCacheService grantCacheService;

    public AuthzCacheInvalidationService(AuthzVersionService versionService,
                                         GrantCacheService grantCacheService) {
        this.versionService = versionService;
        this.grantCacheService = grantCacheService;
    }

    /**
     * 用户↔角色、用户↔岗位绑定变更后调用：版本递增一次，提交后失效缓存。
     * <p>
     * 缓存按全局版本整体失效，不再按用户逐个驱逐；employeeIds 仅用于调用方语义表达。
     */
    @Transactional(rollbackFor = Exception.class)
    public void onBindingChanged(Collection<String> employeeIds) {
        versionService.bump();
        registerAfterCommit(grantCacheService::invalidateAll);
    }

    /**
     * 授权写入后失效共享缓存（提交后执行）。
     */
    public void invalidateAfterCommit() {
        registerAfterCommit(grantCacheService::invalidateAll);
    }

    private void registerAfterCommit(Runnable action) {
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
}
