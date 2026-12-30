-- ========================================
-- 12. 配置中心（DDL + 菜单 + 运行期配置基线）
--   覆盖：
--     - sys_config_item：运行期配置覆盖项（DB 源热更）
--     - 运行期配置基线：由 application.yml 迁移的运行期配置（敏感凭据除外）
--   前置：01_platform_tenant_app.sql、02_permission_authz.sql
--   说明：可重复执行；启动配置不落此表，由配置文件 / 环境变量提供；
--         运行期配置只来自 DB / Nacos / Apollo，未配置时使用注册表默认值。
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

-- 平台配置 → 配置中心（可重复执行）
INSERT IGNORE INTO sys_menu (id, parent_id, name, url, icon, app_code, resource_code, type, action, sequence, is_enabled, tenant_code, creator_id, creator_name, create_time, is_deleted)
VALUES ('m_sys_config_center', 'm_sys_grp_config', '配置中心', '/views/system/configCenter/configCenter', 'operation', 'nway-system', 'config_center', 'PAGE', NULL, 7, 1, 'default', '001', '系统', NOW(), 0);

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

-- ========================================
-- 运行期配置基线（由 application.yml 迁移；INSERT IGNORE 不覆盖页面已修改值）
--   1. 敏感项默认值：
--      - nway.login.external.token 写入占位值 X-Nway-Token（与旧 application.yml 默认值、mock-business-api 默认一致），
--        避免新环境开启外部认证后因空值报 1016；生产环境请通过配置中心替换为随机强密钥，并与 portal2 的 nway.auth.token 对齐；
--      - nway.message.wxwork.corpsecret、nway.message.dingtalk.app-secret 不写入：
--        由配置中心页面保存（AES-GCM 加密落库），或由 Nacos / Apollo 提供。
--   2. 默认值为空的配置项（nway.ai.search.routing-model、nway.message.mail.from、
--      nway.message.wxwork.corpid、nway.message.dingtalk.app-key）不写入，未配置时使用注册表默认空值。
--   3. nway.ai.tools.lookup-options-enabled / read-file-enabled 不写入：
--      未配置时使用注册表默认值。
--   4. 运行期配置不再读取配置文件 / 环境变量；若各环境原先通过 JWT_SIGNING_ALG、
--      FILE_STORAGE_TYPE、TENANT_INTERNAL_QPS、EXTERNAL_AUTH_* 等 ENV 覆盖默认值，
--      请先把下方对应值改为该环境实际值再执行，或通过 Nacos / Apollo 下发。
-- ========================================

INSERT IGNORE INTO sys_config_item
  (id, config_key, config_value, value_type, config_group, config_name, remark,
   is_sensitive, is_editable, status, source, version, creator_id, creator_name, create_time, modified_time)
VALUES
  -- ==================== JWT 策略（运行期） ====================
  ('cfg_jwt_sign_alg', 'nway.jwt.signing-alg', 'RS256', 'STRING', 'jwt', 'JWT 签发算法',
   'RS256/ES256；切换前必须先为目标算法 prepare 并 activate 密钥', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_jwt_grace_hours', 'nway.jwt.rotation.grace-hours', '26', 'INT', 'jwt', '密钥轮换宽限期（小时）',
   '旧密钥停止签发后仍可验签的时长', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_jwt_prop_wait', 'nway.jwt.rotation.propagation-wait-seconds', '390', 'INT', 'jwt', '公钥传播等待（秒）',
   '默认 390s = JWKS 缓存 300 × 1.1 + 轮询 60s', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_jwt_auto_retire', 'nway.jwt.rotation.auto-retire', 'true', 'BOOLEAN', 'jwt', '允许自动退役',
   '宽限期到达后自动把 PREVIOUS 置为 RETIRED', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_jwt_jwks_cache', 'nway.jwt.jwks.cache-seconds', '300', 'INT', 'jwt', 'JWKS 缓存时间（秒）',
   '默认 300s；调高会扩大轮换窗口，需同步增大 propagation-wait-seconds', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_jwt_jwks_rate', 'nway.jwt.jwks.rate-limit-per-minute', '600', 'INT', 'jwt', 'JWKS 每分钟限流',
   '按 IP 分钟窗口限流；小于等于 0 表示不限', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_jwt_expire_ms', 'nway.jwt.expire-millis', '86400000', 'LONG', 'jwt', 'Token 有效期（毫秒）',
   '新登录与续期使用当前值，存量 Token 的 exp 不变', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_jwt_refresh_ms', 'nway.jwt.refresh-threshold-millis', '300000', 'LONG', 'jwt', '续期阈值（毫秒）',
   '剩余不足该时长可续期', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_jwt_max_refresh', 'nway.jwt.max-refresh-count', '30', 'INT', 'jwt', '最大续期次数',
   '调小后存量会话下次续期会被拒绝', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),

  -- ==================== 外部身份认证（运行期） ====================
  ('cfg_login_enabled', 'nway.login.external.enabled', 'false', 'BOOLEAN', 'login', '启用外部身份认证',
   '关闭后使用平台本地密码认证', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_login_base_url', 'nway.login.external.base-url', 'http://localhost:8085/portal', 'STRING', 'login',
   '外部认证服务地址', '含 context-path', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_login_path', 'nway.login.external.login-path', '/portal/user/login', 'STRING', 'login', '外部登录路径',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_login_pwd_path', 'nway.login.external.change-password-path', '/portal/user/nwayChangePassword', 'STRING', 'login',
   '外部改密路径', '需旧密码校验', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_login_token', 'nway.login.external.token', 'X-Nway-Token', 'STRING', 'login', '外部认证内部凭据',
   '请求头 X-Nway-Token 的内部调用凭据；默认占位值，生产请替换为随机强密钥并与外部认证服务的 nway.auth.token 一致',
   1, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_login_tenant', 'nway.login.external.tenant-code', 'OA', 'STRING', 'login', '外部用户归属租户',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_login_provision', 'nway.login.external.auto-provision', 'true', 'BOOLEAN', 'login', '自动补建影子账号',
   '外部认证通过但本地无账号时自动补建', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_login_fallback', 'nway.login.external.local-fallback', 'true', 'BOOLEAN', 'login', '外部账号不存在时本地回退',
   '保留平台管理员登录入口', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_login_conn_ms', 'nway.login.external.connect-timeout-millis', '3000', 'INT', 'login', '外部认证连接超时',
   '变更后重建 HttpClient', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_login_read_ms', 'nway.login.external.read-timeout-millis', '30000', 'INT', 'login', '外部认证读取超时',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),

  -- ==================== 文件业务参数（运行期） ====================
  ('cfg_file_storage', 'nway.file.storage-type', 'local', 'STRING', 'file', '默认存储引擎',
   'local / s3，保存时校验引擎已注册', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_file_max_size', 'nway.file.max-size', '209715200', 'LONG', 'file', '业务上传上限（字节）',
   '不得大于 spring.servlet.multipart.max-file-size', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_file_exts', 'nway.file.allowed-extensions',
   'jpg,jpeg,png,gif,webp,bmp,mp4,webm,ogg,pdf,doc,docx,xls,xlsx,ppt,pptx,txt,csv,zip,rar,7z',
   'LIST', 'file', '允许的扩展名', '逗号分隔，不带点', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_file_ticket_ttl', 'nway.file.ticket-ttl-seconds', '600', 'LONG', 'file', '文件票据有效期（秒）',
   '预览/下载票据有效期', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),

  -- ==================== AI 检索 / 工具 / 限额 / 导出（运行期） ====================
  ('cfg_ai_search_on', 'nway.ai.search.llm-routing-enabled', 'true', 'BOOLEAN', 'ai', '启用大模型语义路由',
   '规则召回置信度不足时启用', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_search_ms', 'nway.ai.search.llm-routing-timeout-ms', '3000', 'LONG', 'ai', '语义路由超时（毫秒）',
   '超时或失败自动回退规则检索结果', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_batch_on', 'nway.ai.tools.query-batch-enabled', 'true', 'BOOLEAN', 'ai', '启用批量只读查询',
   '关闭后回退单次 query_interface', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_batch_max', 'nway.ai.tools.query-batch-max-calls', '5', 'INT', 'ai', '批量查询最大接口数',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_export_on', 'nway.ai.tools.conversation-export-enabled', 'true', 'BOOLEAN', 'ai', '启用会话导出',
   '会话导出与已有结果导出开关', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_disp_rows', 'nway.ai.limits.display-max-rows', '200', 'INT', 'ai', '展示最大行数',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_disp_chars', 'nway.ai.limits.display-max-chars', '200000', 'INT', 'ai', '展示最大字符数',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_ana_chars', 'nway.ai.limits.analysis-max-chars', '8000', 'INT', 'ai', '分析最大字符数',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_ana_rows', 'nway.ai.limits.analysis-max-rows', '100', 'INT', 'ai', '分析最大行数',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_ana_total', 'nway.ai.limits.analysis-max-total', '200', 'INT', 'ai', '分析最大总数',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_turn_chars', 'nway.ai.limits.turn-analysis-max-chars', '24000', 'INT', 'ai', '单轮分析最大字符数',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_exp_page', 'nway.ai.export.data-page-size', '200', 'INT', 'ai', '导出分页大小',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_exp_rows', 'nway.ai.export.data-max-rows', '200000', 'INT', 'ai', '导出最大行数',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_exp_pages', 'nway.ai.export.data-max-pages', '1000', 'INT', 'ai', '导出最大页数',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_exp_bytes', 'nway.ai.export.data-max-bytes', '209715200', 'LONG', 'ai', '导出文件最大字节数',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_docx_rows', 'nway.ai.export.docx-max-rows', '2000', 'INT', 'ai', 'docx 导出最大行数',
   '超过时提示改用 xlsx', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_conv_msgs', 'nway.ai.export.conversation-max-messages', '2000', 'INT', 'ai', '会话导出最大消息数',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_conv_chars', 'nway.ai.export.conversation-max-chars', '500000', 'INT', 'ai', '会话导出最大字符数',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_ai_group_max_user_fields', 'nway.ai.group.max-user-fields', '10', 'INT', 'ai', '接口组用户填写字段阈值',
   '目标接口完全由用户填写时，超过该字段数给出提示', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),

  -- ==================== 消息渠道（运行期，敏感凭据除外） ====================
  ('cfg_msg_wx_agent', 'nway.message.wxwork.agentid', '0', 'INT', 'message', '企业微信 AgentId',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_dingtalk_agent', 'nway.message.dingtalk.agentid', '0', 'INT', 'message', '钉钉 AgentId',
   '钉钉工作通知应用 AgentId，需同时配置 app-key/app-secret', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_email_on', 'nway.message.email.enabled', 'true', 'BOOLEAN', 'message', '启用邮件渠道',
   '需同时配置 spring.mail.host', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_mail_reply', 'nway.message.mail.reply-to', '', 'STRING', 'message', '邮件回复地址',
   '可选 Reply-To 地址', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_sms_on', 'nway.message.sms.enabled', 'false', 'BOOLEAN', 'message', '启用短信渠道',
   '需同时配置 endpoint 等凭据', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_sms_provider', 'nway.message.sms.provider', 'generic-http', 'STRING', 'message', '短信供应商实现',
   '供应商 SPI 标识', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_sms_endpoint', 'nway.message.sms.endpoint', '', 'STRING', 'message', '短信供应商接口地址',
   'http/https URL', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_sms_keyid', 'nway.message.sms.access-key-id', '', 'STRING', 'message', '短信 AccessKeyId',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_sms_sign', 'nway.message.sms.sign-name', '', 'STRING', 'message', '默认短信签名',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_sms_phone', 'nway.message.sms.phone-pattern', '^(?:1[3-9]\\d{9}|\\+?[1-9]\\d{6,14})$', 'STRING',
   'message', '手机号校验正则', '默认支持中国大陆 11 位手机号与 E.164', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_sms_rate', 'nway.message.sms.rate-limit-per-minute', '60', 'INT', 'message', '单租户每分钟短信上限',
   '<=0 表示不限制', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_sms_daily', 'nway.message.sms.daily-limit', '1000', 'INT', 'message', '单租户每日短信上限',
   '<=0 表示不限制', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_retry_max', 'nway.message.retry.max-retry', '3', 'INT', 'message', '投递最大重试次数',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_retry_backoff', 'nway.message.retry.backoff-seconds', '60,300,900', 'LIST', 'message',
   '投递重试退避间隔（秒）', '逗号分隔', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_max_rcpt', 'nway.message.send.max-recipients', '5000', 'INT', 'message', '单次接收人数上限',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_max_title', 'nway.message.send.max-title-length', '200', 'INT', 'message', '消息标题长度上限',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_max_content', 'nway.message.send.max-content-length', '20000', 'INT', 'message', '消息正文长度上限',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_msg_lease', 'nway.message.dispatch.lease-seconds', '300', 'INT', 'message', '投递抢占租约时长（秒）',
   '租约过期后其他实例可回收 sending 任务', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),

  -- ==================== 安全 / 治理（运行期） ====================
  ('cfg_tenant_qps', 'nway.tenant.quota.internal-qps', '1000', 'INT', 'security', '单租户内部接口 QPS',
   '小于等于 0 表示不限制；多实例按实例分别计数', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_audit_excludes', 'nway.audit.exclude-paths',
   '/message/polling,/login/refresh,/open/token,/configCenter', 'LIST', 'security', '审计排除路径',
   '逗号分隔；命中后不写审计', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_int_issuers', 'nway.internal.service.allowed-issuers', 'workflow', 'LIST', 'security', '内部服务允许签发方',
   '逗号分隔', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_int_audience', 'nway.internal.service.audience', 'nway-system', 'STRING', 'security', '内部服务受众',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_int_scope', 'nway.internal.service.required-scope', 'msg:send', 'STRING', 'security', '内部服务要求 scope',
   '', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW()),
  ('cfg_int_channels', 'nway.internal.service.allowed-channels', 'inbox,sms,email', 'LIST', 'security',
   '内部服务允许渠道', '逗号分隔；支持 * 表示全部渠道', 0, 1, 'using', 'db', 0, 'ddl', '系统', NOW(), NOW());

-- ========================================
-- 终态清理：移除 HMAC/legacy JWT 配置，历史 HS 签发值统一归一到 RS256
-- ========================================
DELETE FROM sys_config_item
WHERE config_key IN ('nway.jwt.secret', 'nway.jwt.open-secret',
                     'nway.jwt.legacy-hs256-enabled', 'nway.jwt.legacy-hs256-secrets');

UPDATE sys_config_item
SET config_value = 'RS256', modified_time = NOW()
WHERE config_key = 'nway.jwt.signing-alg' AND UPPER(config_value) LIKE 'HS%';
