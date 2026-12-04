-- ========================================
-- 13. JWT 签名密钥（DDL）
--   覆盖：
--     - sys_jwt_key：签名密钥实体（USER/OPEN 两个 scope）
--     - sys_jwt_key_meta：密钥集版本（单调递增，scope 级行锁）
--   前置：02_permission_authz.sql（资源/动作种子依赖 sys_resource / sys_resource_action）
--   说明：可重复执行；私钥使用 AES-GCM 加密，密文前缀 v1:
-- ========================================

CREATE TABLE IF NOT EXISTS sys_jwt_key (
  id BIGINT NOT NULL AUTO_INCREMENT,
  key_scope VARCHAR(16) NOT NULL DEFAULT 'USER' COMMENT 'USER/OPEN',
  kid VARCHAR(64) NOT NULL COMMENT 'RFC 7638 thumbprint',
  alg VARCHAR(16) NOT NULL COMMENT 'RS256/ES256/HS256(legacy)',
  status VARCHAR(16) NOT NULL COMMENT 'PREPARED/ACTIVE/PREVIOUS/RETIRED',
  private_key_cipher TEXT NULL COMMENT '私钥 AES-GCM 密文（v1:），legacy HMAC 时为空',
  public_key_jwk TEXT NOT NULL COMMENT '公钥 JWK JSON',
  key_version BIGINT NOT NULL COMMENT '引入该密钥时的密钥集版本',
  activate_at DATETIME NULL,
  retire_at DATETIME NULL,
  created_by VARCHAR(64),
  created_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_by VARCHAR(64),
  updated_time DATETIME NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_jwt_key_scope_kid (key_scope, kid),
  KEY idx_jwt_key_scope_status (key_scope, status)
) COMMENT='JWT 签名密钥';

CREATE TABLE IF NOT EXISTS sys_jwt_key_meta (
  key_scope VARCHAR(16) PRIMARY KEY,
  version BIGINT NOT NULL DEFAULT 0,
  updated_by VARCHAR(64),
  updated_time DATETIME NULL
) COMMENT='JWT 密钥集版本（单调递增）';

INSERT IGNORE INTO sys_jwt_key_meta (key_scope, version, updated_by, updated_time)
VALUES ('USER', 0, 'ddl', NOW()), ('OPEN', 0, 'ddl', NOW());

-- 权限资源种子：JWT 管理无独立菜单（配置中心页签按钮），但资源需可授权；
-- 生产关闭 nway.authz.catalog-sync 时依赖此种子，避免启动校验失败。
INSERT IGNORE INTO sys_resource (id, app_code, resource_code, resource_type, name, description, parent_id,
                                 tenant_scope, owner_tenant_code, status, source, sort,
                                 creator_id, creator_name, create_time, is_deleted)
VALUES ('r_sys_jwt_key', 'nway-system', 'sys_jwt_key', 'CAPABILITY', 'JWT 密钥管理',
        'JWT 签名密钥的轮换、激活、退役与状态查询', '', 'PLATFORM', 'default', 'ACTIVE', 'PLATFORM', 0,
        'ddl', '系统', NOW(), 0);

INSERT IGNORE INTO sys_resource_action (id, resource_id, action, label, risk_level, sort,
                                        creator_id, creator_name, create_time, is_deleted)
VALUES ('ra_jwt_view', 'r_sys_jwt_key', 'view', '查看', 'LOW', 0, 'ddl', '系统', NOW(), 0),
       ('ra_jwt_prepare', 'r_sys_jwt_key', 'prepare', '准备密钥', 'HIGH', 1, 'ddl', '系统', NOW(), 0),
       ('ra_jwt_activate', 'r_sys_jwt_key', 'activate', '激活密钥', 'HIGH', 2, 'ddl', '系统', NOW(), 0),
       ('ra_jwt_retire', 'r_sys_jwt_key', 'retire', '退役密钥', 'HIGH', 3, 'ddl', '系统', NOW(), 0),
       ('ra_jwt_rotate', 'r_sys_jwt_key', 'emergency_rotate', '应急轮换', 'HIGH', 4, 'ddl', '系统', NOW(), 0),
       ('ra_jwt_rollback', 'r_sys_jwt_key', 'rollback', '回滚密钥', 'HIGH', 5, 'ddl', '系统', NOW(), 0);
