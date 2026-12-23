-- ========================================
-- 06. 消息中心：消息主表、目标、接收人、投递任务（Outbox）与模板（DDL）
--   覆盖：message_info / message_target / message_receiver / message_send_log / message_template
--   前置：01_platform_tenant_app.sql（tenant_code 语义）
--   说明：
--     - 一消息一租户：message_info / message_receiver / message_send_log 的 tenant_code 统一等于消息租户
--     - 渠道统一为 inbox/sms/email/wxwork/dingtalk；原 inner/inner_pop 归一化为 inbox + popup
--     - message_send_log 为投递任务表（Outbox）与渠道投递状态唯一事实源
--     - 已有历史库升级见 db/migrations/20261223_message_center_refactor.sql
-- ========================================

-- 消息主表
CREATE TABLE message_info (
   id varchar(32) NOT NULL COMMENT '消息ID，主键',
   title VARCHAR(200) DEFAULT '' COMMENT '消息标题',
   content TEXT NOT NULL COMMENT '消息内容（模板渲染后的快照）',
   content_type VARCHAR(16) NOT NULL DEFAULT 'TEXT' COMMENT '正文格式：TEXT/HTML',
   sender_id varchar(32) NOT NULL COMMENT '发送者ID（工号/应用编码/服务主体）',
   sender_name varchar(32) NOT NULL COMMENT '发送者名称',
   sender_type VARCHAR(20) NOT NULL DEFAULT 'user' COMMENT '发送主体类型：user/open/internal',
   status VARCHAR(20) NOT NULL DEFAULT 'SENT' COMMENT '消息状态：DRAFT/QUEUED/SENT/PARTIAL_FAILED/FAILED/REVOKED',
   channels JSON NULL COMMENT '规范渠道数组：inbox/sms/email/wxwork/dingtalk',
   popup BIT NOT NULL DEFAULT b'0' COMMENT '站内消息是否弹窗提醒',
   template_code VARCHAR(64) NULL COMMENT '模板编码快照',
   template_params TEXT NULL COMMENT '模板变量快照JSON（仅含需供应商模板的渠道时落库，不写日志/审计）',
   client_request_id VARCHAR(64) NULL COMMENT '幂等键，与 tenant_code 组合唯一',
   send_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '消息发送时间',
   expire_time DATETIME NULL COMMENT '消息过期时间',
   tenant_code varchar(20) COMMENT '租户编码（消息归属租户）',
   creator_id varchar(10) COMMENT '创建人id',
   creator_name varchar(10) COMMENT '创建人名称',
   modifier_id varchar(10) COMMENT '修改人Id',
   modifier_name varchar(10) COMMENT '修改人名称',
   create_time datetime COMMENT '创建时间',
   modified_time datetime COMMENT '修改日期',
   is_deleted bit DEFAULT b'0' COMMENT '删除标记',
   PRIMARY KEY (id),
   UNIQUE KEY uk_msg_info_request (tenant_code, client_request_id),
   INDEX idx_sender_id (sender_id),
   INDEX idx_send_time (send_time),
   INDEX idx_msg_info_tenant_time (tenant_code, create_time),
   INDEX idx_msg_info_tenant_status_time (tenant_code, status, send_time)
) COMMENT = '消息主表';

-- 消息目标表
CREATE TABLE message_target (
  id varchar(32) NOT NULL COMMENT '记录ID，主键',
  message_id varchar(32) NOT NULL COMMENT '关联的消息ID',
  target_type TINYINT NOT NULL COMMENT '目标类型：1=用户，2=部门，3=角色',
  target_id varchar(32) NOT NULL COMMENT '目标ID',
  target_name varchar(100) DEFAULT '' COMMENT '目标名称快照',
  create_time DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  PRIMARY KEY (id),
  INDEX idx_message_id (message_id),
  INDEX idx_target (target_type, target_id)
) COMMENT='消息目标中间表';

-- 消息接收人表（渠道与渠道状态已迁出：渠道见 message_info.channels，投递状态见 message_send_log）
CREATE TABLE message_receiver (
  id varchar(32) NOT NULL COMMENT '记录ID，主键',
  message_id varchar(32) NOT NULL COMMENT '关联的消息ID',
  user_id varchar(32) NOT NULL COMMENT '接收用户ID',
  is_read TINYINT DEFAULT 0 COMMENT '是否已读：0=未读，1=已读',
  is_new TINYINT DEFAULT 0 COMMENT '待弹窗提醒：1=是，0=否（仅 popup=1 消息置 1，客户端 ack 后清 0）',
  read_time DATETIME COMMENT '阅读时间',
  tenant_code varchar(20) comment '租户编码（统一等于消息租户）',
  creator_id varchar(10) COMMENT '创建人id',
  creator_name varchar(10) COMMENT '创建人名称',
  modifier_id varchar(10) COMMENT '修改人Id',
  modifier_name varchar(10) COMMENT '修改人名称',
  create_time datetime COMMENT '创建时间',
  modified_time datetime COMMENT '修改日期',
  is_deleted bit DEFAULT b'0' COMMENT '删除标记',
  PRIMARY KEY (id),
  UNIQUE KEY uk_msg_user (message_id, user_id),
  INDEX idx_user_unread_new (user_id, is_read, is_new, create_time),
  INDEX idx_user_create_time (user_id, create_time),
  INDEX idx_message_id (message_id)
) COMMENT = '消息接收人明细表';

-- 消息投递任务 / 发送日志（Outbox）
CREATE TABLE message_send_log (
  id varchar(32) NOT NULL COMMENT '主键',
  message_id varchar(32) NOT NULL COMMENT '关联的消息ID',
  receiver_id varchar(32) NOT NULL COMMENT '消息接收人记录ID',
  user_id varchar(32) NOT NULL COMMENT '接收用户ID',
  channel varchar(32) NOT NULL COMMENT '发送渠道：inbox/sms/email/wxwork/dingtalk',
  status varchar(16) NOT NULL DEFAULT 'pending' COMMENT '投递状态：pending/sending/success/failed',
  provider varchar(32) NULL COMMENT '供应商/实现标识：inbox/smtp/generic-http/wxwork',
  provider_message_id varchar(128) NULL COMMENT '供应商返回的消息ID',
  receipt_status varchar(16) DEFAULT 'unknown' COMMENT '回执状态（预留）：unknown/delivered/failed',
  receipt_time datetime NULL COMMENT '回执时间（预留）',
  error_msg varchar(1000) COMMENT '失败原因',
  retry_count int DEFAULT 0 COMMENT '重试次数',
  max_retry int DEFAULT 3 COMMENT '最大重试次数',
  send_time datetime COMMENT '本次发送时间',
  last_attempt_time datetime NULL COMMENT '最近一次尝试时间',
  next_retry_time datetime COMMENT '下次重试时间',
  lock_owner varchar(64) NULL COMMENT '抢占租约持有者',
  locked_until datetime NULL COMMENT '租约到期时间',
  tenant_code varchar(20) comment '租户编码（统一等于消息租户）',
  creator_id varchar(10) COMMENT '创建人id',
  creator_name varchar(10) COMMENT '创建人名称',
  modifier_id varchar(10) COMMENT '修改人Id',
  modifier_name varchar(10) COMMENT '修改人名称',
  create_time datetime COMMENT '创建时间',
  modified_time datetime COMMENT '修改日期',
  is_deleted bit DEFAULT b'0' COMMENT '删除标记',
  PRIMARY KEY (id),
  UNIQUE KEY uk_msg_receiver_channel (message_id, receiver_id, channel),
  INDEX idx_message_id (message_id),
  INDEX idx_status_retry (status, next_retry_time),
  INDEX idx_receiver_channel (receiver_id, channel),
  INDEX idx_user_channel (user_id, channel)
) COMMENT = '消息投递任务（发送日志）';

-- 消息模板（新增）
CREATE TABLE message_template (
  id varchar(32) NOT NULL COMMENT '主键',
  tenant_code varchar(20) COMMENT '租户编码',
  code varchar(64) NOT NULL COMMENT '模板编码',
  channel varchar(32) NOT NULL COMMENT '渠道：inbox/sms/email/wxwork/dingtalk',
  name varchar(100) NOT NULL COMMENT '模板名称',
  title_template varchar(500) DEFAULT '' COMMENT '标题模板（支持 {{var}}）',
  content_template TEXT NOT NULL COMMENT '正文模板（支持 {{var}}）',
  content_type varchar(16) NOT NULL DEFAULT 'TEXT' COMMENT '正文格式：仅 email 支持 TEXT/HTML',
  provider_template_id varchar(128) NULL COMMENT '供应商模板ID（仅 sms）',
  sign_name varchar(64) NULL COMMENT '短信签名（仅 sms，缺省取渠道配置）',
  variable_schema JSON NULL COMMENT '变量定义JSON：[{"name":"applicant","required":true,"maxLength":50}]',
  status varchar(16) NOT NULL DEFAULT 'enabled' COMMENT '状态：enabled/disabled',
  creator_id varchar(10) COMMENT '创建人id',
  creator_name varchar(10) COMMENT '创建人名称',
  modifier_id varchar(10) COMMENT '修改人Id',
  modifier_name varchar(10) COMMENT '修改人名称',
  create_time datetime COMMENT '创建时间',
  modified_time datetime COMMENT '修改日期',
  is_deleted bit DEFAULT b'0' COMMENT '删除标记',
  PRIMARY KEY (id),
  UNIQUE KEY uk_template_tenant_code_channel (tenant_code, code, channel)
) COMMENT = '消息模板';
