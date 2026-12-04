-- ========================================
-- 12. 配置中心（DDL + 菜单）
--   覆盖：
--     - sys_config_item：运行期配置覆盖项（B/C 类配置热更）
--   前置：01_platform_tenant_app.sql、02_permission_authz.sql
--   说明：可重复执行；A 类启动配置不落此表，仍由 application.yml / ENV 提供。
-- ========================================

CREATE TABLE IF NOT EXISTS sys_config_item (
  id VARCHAR(20) PRIMARY KEY,
  config_key VARCHAR(150) NOT NULL COMMENT 'Spring 属性名',
  config_value TEXT COMMENT '覆盖值（敏感项为密文）',
  value_type VARCHAR(16) NOT NULL DEFAULT 'STRING' COMMENT 'STRING/INT/LONG/BOOLEAN/LIST',
  config_group VARCHAR(50) NOT NULL DEFAULT 'general' COMMENT '配置分组',
  config_name VARCHAR(100) NOT NULL COMMENT '配置名称',
  remark VARCHAR(500) COMMENT '说明',
  is_sensitive BIT NOT NULL DEFAULT 0 COMMENT '敏感项：接口掩码、落库加密',
  is_editable BIT NOT NULL DEFAULT 1 COMMENT '是否允许运行期修改',
  status VARCHAR(18) NOT NULL DEFAULT 'using' COMMENT 'using/disabled',
  source VARCHAR(16) NOT NULL DEFAULT 'db' COMMENT '覆盖来源',
  version BIGINT NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
  creator_id VARCHAR(64),
  creator_name VARCHAR(64),
  create_time DATETIME,
  modifier_id VARCHAR(64),
  modifier_name VARCHAR(64),
  modified_time DATETIME,
  UNIQUE KEY uk_config_item_key (config_key),
  KEY idx_config_item_group (config_group),
  KEY idx_config_item_status (status)
) COMMENT='运行期配置覆盖项';

-- 配置中心引导配置（当前配置源选择，多实例共享、重启保留）
CREATE TABLE IF NOT EXISTS sys_config_bootstrap (
  config_key VARCHAR(100) PRIMARY KEY,
  config_value VARCHAR(500) NOT NULL,
  updated_time DATETIME
) COMMENT='配置中心引导配置';

-- 平台配置 → 配置中心（可重复执行）
INSERT IGNORE INTO sys_menu (id, parent_id, name, url, icon, app_code, resource_code, type, action, sequence, is_enabled, source, tenant_code, creator_id, creator_name, create_time, is_deleted)
VALUES ('m_sys_config_center', 'm_sys_grp_config', '配置中心', '/views/system/configCenter/configCenter', 'operation', 'nway-system', 'config_center', 'PAGE', NULL, 7, 1, 'PLATFORM', 'default', '001', '系统', NOW(), 0);

-- 权限资源种子：生产关闭 nway.authz.catalog-sync 时仍可启动（否则启动校验会报资源缺失）
INSERT IGNORE INTO sys_resource (id, app_code, resource_code, resource_type, name, description, parent_id,
                                 tenant_scope, owner_tenant_code, status, source, sort,
                                 creator_id, creator_name, create_time, is_deleted)
VALUES ('r_config_center', 'nway-system', 'config_center', 'PAGE', '配置中心', '运行期配置覆盖与配置源管理', '',
        'PLATFORM', 'default', 'ACTIVE', 'PLATFORM', 0, 'ddl', '系统', NOW(), 0);

INSERT IGNORE INTO sys_resource_action (id, resource_id, action, label, risk_level, sort,
                                        creator_id, creator_name, create_time, is_deleted)
VALUES ('ra_cfg_view', 'r_config_center', 'view', '查看', 'LOW', 0, 'ddl', '系统', NOW(), 0),
       ('ra_cfg_create', 'r_config_center', 'create', '新增', 'MEDIUM', 1, 'ddl', '系统', NOW(), 0),
       ('ra_cfg_edit', 'r_config_center', 'edit', '修改', 'MEDIUM', 2, 'ddl', '系统', NOW(), 0);
