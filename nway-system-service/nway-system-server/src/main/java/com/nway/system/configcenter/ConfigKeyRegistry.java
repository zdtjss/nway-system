package com.nway.system.configcenter;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 配置中心配置项注册表（唯一白名单，也是运行期配置默认值的唯一来源）。
 * <p>
 * 配置只有两类：
 * <ul>
 *   <li>启动配置（{@link ConfigScope#STARTUP}）：只从配置文件 / 环境变量读取，管理页只读；</li>
 *   <li>运行期配置（{@link ConfigScope#RUNTIME}）：只从 DB / Nacos / Apollo 读取，未配置时回退注册表默认值。</li>
 * </ul>
 * 敏感项落库 AES-GCM 加密、接口掩码返回。
 *
 * @author nway
 */
public final class ConfigKeyRegistry {

    public static final String GROUP_STARTUP = "startup";
    public static final String GROUP_JWT = "jwt";
    public static final String GROUP_LOGIN = "login";
    public static final String GROUP_FILE = "file";
    public static final String GROUP_AI = "ai";
    public static final String GROUP_MESSAGE = "message";
    public static final String GROUP_SECURITY = "security";

    /** 允许列表类型值使用的分隔符 */
    public static final String LIST_SEPARATOR = ",";

    private static final List<ConfigKeyDefinition> ALL = List.of(
            // ==================== 启动配置（只读配置文件，运行期不可改） ====================
            startup("server.port", "服务端口", ConfigValueType.INT, null, false, "启动端口，修改需重启"),
            startup("server.servlet.context-path", "服务上下文路径", ConfigValueType.STRING, null, false, "Web 上下文路径，修改需重启"),
            startup("spring.datasource.druid.url", "数据库连接地址", ConfigValueType.STRING, null, false, "启动绑定，修改需重启"),
            startup("spring.datasource.druid.username", "数据库账号", ConfigValueType.STRING, null, false, "启动绑定，修改需重启"),
            startup("spring.datasource.druid.password", "数据库密码", ConfigValueType.STRING, null, true, "启动绑定，修改需重启"),
            startup("spring.data.redis.host", "Redis 主机", ConfigValueType.STRING, null, false, "启动绑定，修改需重启"),
            startup("spring.data.redis.port", "Redis 端口", ConfigValueType.INT, null, false, "启动绑定，修改需重启"),
            startup("spring.data.redis.password", "Redis 密码", ConfigValueType.STRING, null, true, "启动绑定，修改需重启"),
            startup("spring.data.redis.database", "Redis 数据库序号", ConfigValueType.INT, null, false, "启动绑定，修改需重启"),
            startup("spring.servlet.multipart.max-file-size", "上传文件上限", ConfigValueType.STRING, null, false, "Multipart 上限，修改需重启"),
            startup("spring.servlet.multipart.max-request-size", "上传请求上限", ConfigValueType.STRING, null, false, "Multipart 上限，修改需重启"),
            startup("management.endpoints.web.exposure.include", "Actuator 暴露端点", ConfigValueType.STRING, null, false, "启动绑定，修改需重启"),
            startup("logging.level.root", "根日志级别", ConfigValueType.STRING, null, false, "启动绑定，修改需重启"),
            startup("url.anonymous", "匿名路径", ConfigValueType.LIST, null, false, "拦截器启动期注册，修改需重启"),
            startup("nway.async.message-max-concurrent", "消息异步并发上限", ConfigValueType.INT, "200", false, "线程池启动绑定"),
            startup("nway.file.local.root", "本地文件根目录", ConfigValueType.STRING, null, false, "存储初始化绑定，修改需重启"),
            startup("nway.file.s3.enabled", "S3 存储开关", ConfigValueType.BOOLEAN, "false", false, "存储初始化绑定"),
            startup("nway.file.s3.endpoint", "S3 Endpoint", ConfigValueType.STRING, null, false, "存储初始化绑定"),
            startup("nway.file.s3.bucket", "S3 Bucket", ConfigValueType.STRING, null, false, "存储初始化绑定"),
            startup("nway.file.s3.access-key", "S3 AccessKey", ConfigValueType.STRING, null, true, "存储初始化绑定"),
            startup("nway.file.s3.secret-key", "S3 SecretKey", ConfigValueType.STRING, null, true, "存储初始化绑定"),
            startup("nway.file.cors-allowed-origins", "文件跨域白名单", ConfigValueType.STRING, null, false, "CORS 启动注册，修改需重启"),
            startup("spring.mail.host", "SMTP 主机", ConfigValueType.STRING, null, false, "渠道 Bean 条件，修改需重启"),
            startup("spring.mail.port", "SMTP 端口", ConfigValueType.INT, null, false, "渠道 Bean 条件，修改需重启"),
            startup("spring.mail.username", "SMTP 账号", ConfigValueType.STRING, null, false, "渠道 Bean 条件，修改需重启"),
            startup("spring.mail.password", "SMTP 密码", ConfigValueType.STRING, null, true, "渠道 Bean 条件，修改需重启"),
            startup("nway.ai.crypto-key", "AI 密钥加密主密钥", ConfigValueType.STRING, null, true, "启动绑定，修改需重启"),
            startup("nway.ai.workspace", "AI 工作目录", ConfigValueType.STRING, null, false, "启动绑定，修改需重启"),
            startup("nway.ai.redis-key-prefix", "AI Redis 键前缀", ConfigValueType.STRING, null, false, "启动绑定，修改需重启"),
            startup("nway.internal.service.secret", "内部服务密钥", ConfigValueType.STRING, null, true, "启动绑定，修改需重启"),
            startup("nway.security.trusted-proxies", "可信代理地址", ConfigValueType.STRING, null, false, "启动绑定，修改需重启"),
            startup("nway.security.actuator-token", "Actuator 访问令牌", ConfigValueType.STRING, null, true, "启动绑定，修改需重启"),
            startup("nway.tenant.allow-default-fallback", "允许默认租户回退", ConfigValueType.BOOLEAN, "false", false, "启动绑定，修改需重启"),
            startup("nway.authz.catalog-sync", "资源目录启动同步", ConfigValueType.BOOLEAN, "true", false, "启动绑定，修改需重启"),
            startup("nway.authz.catalog-check", "资源目录校验策略", ConfigValueType.STRING, "FAIL_FAST", false, "启动绑定，修改需重启"),
            startup("nway.ai.permission.reconcile", "AI 权限启动对账", ConfigValueType.BOOLEAN, "true", false, "启动绑定，修改需重启"),
            startup("nway.jwt.crypto-key", "JWT 私钥加密主密钥", ConfigValueType.STRING, null, true, "JWT 密钥阶段使用，修改需重启"),
            startup("nway.jwt.key-source", "JWT 密钥来源", ConfigValueType.STRING, null, false, "JWT 密钥阶段使用，修改需重启"),
            startup("nway.jwt.key-set", "JWT 环境密钥集（JSON）", ConfigValueType.STRING, null, true,
                    "env 密钥源的非对称密钥集，含私钥，修改需重启"),
            startup("nway.jwt.local-cache-file", "JWT 本地缓存快照路径", ConfigValueType.STRING,
                    "./data/jwt-key-cache.json", false, "allow-local-cache 启用时的密钥快照文件，修改需重启"),
            startup("nway.jwt.allow-local-cache", "JWT 密钥源不可用时允许本地缓存", ConfigValueType.BOOLEAN, "false", false,
                    "启动绑定；非对称签发下关闭表示密钥源不可用拒绝启动"),
            startup("nway.config.source", "配置中心默认配置源", ConfigValueType.STRING, "db", false,
                    "db / apollo / nacos，修改需重启"),
            startup("nway.config.crypto-key", "配置值加密主密钥", ConfigValueType.STRING, null, true, "敏感配置 AES-GCM 主密钥，修改需重启"),
            startup("nway.config.apollo.meta", "Apollo Meta Server", ConfigValueType.STRING, null, false, "启动绑定，修改需重启"),
            startup("nway.config.apollo.app-id", "Apollo AppId", ConfigValueType.STRING, null, false, "启动绑定，修改需重启"),
            startup("nway.config.apollo.cluster", "Apollo Cluster", ConfigValueType.STRING, "default", false, "启动绑定，修改需重启"),
            startup("nway.config.apollo.namespace", "Apollo Namespace", ConfigValueType.STRING, "application", false, "启动绑定，修改需重启"),
            startup("nway.config.nacos.server-addr", "Nacos 地址", ConfigValueType.STRING, null, false, "启动绑定，修改需重启"),
            startup("nway.config.nacos.namespace", "Nacos 命名空间", ConfigValueType.STRING, null, false, "启动绑定，修改需重启"),
            startup("nway.config.nacos.group", "Nacos Group", ConfigValueType.STRING, "NWAY", false, "启动绑定，修改需重启"),
            startup("nway.config.nacos.data-id", "Nacos DataId", ConfigValueType.STRING, "nway-system.properties", false, "启动绑定，修改需重启"),
            startup("nway.config.nacos.username", "Nacos 用户名", ConfigValueType.STRING, null, false, "启动绑定，修改需重启"),
            startup("nway.config.nacos.password", "Nacos 密码", ConfigValueType.STRING, null, true, "启动绑定，修改需重启"),

            // ==================== 运行期配置（DB / Nacos / Apollo） ====================
            // -------------------- JWT --------------------
            runtime("nway.jwt.signing-alg", "JWT 签发算法", GROUP_JWT, ConfigValueType.STRING, "RS256",
                    "RS256/ES256；切换前必须先为目标算法 prepare 并 activate 密钥"),
            runtime("nway.jwt.rotation.grace-hours", "密钥轮换宽限期（小时）", GROUP_JWT, ConfigValueType.INT, "26",
                    "旧密钥停止签发后仍可验签的时长"),
            runtime("nway.jwt.rotation.propagation-wait-seconds", "公钥传播等待（秒）", GROUP_JWT, ConfigValueType.INT,
                    "390", "默认 390s = JWKS 缓存 300 × 1.1 + 轮询 60"),
            runtime("nway.jwt.rotation.auto-retire", "允许自动退役", GROUP_JWT, ConfigValueType.BOOLEAN, "true",
                    "宽限期到达后自动把 PREVIOUS 置为 RETIRED"),
            runtime("nway.jwt.rotation.retired-display-days", "退役密钥展示保留（天）", GROUP_JWT, ConfigValueType.INT, "3",
                    "退役超过该天数的密钥不再出现在密钥状态列表；数据库记录保留"),
            runtime("nway.jwt.jwks.cache-seconds", "JWKS 缓存时间（秒）", GROUP_JWT, ConfigValueType.INT, "300",
                    "响应头 Cache-Control max-age；默认 300s，调高需同步增大 propagation-wait"),
            runtime("nway.jwt.jwks.rate-limit-per-minute", "JWKS 每分钟限流", GROUP_JWT, ConfigValueType.INT, "600",
                    "应用内按 IP 分钟窗口限流；多实例按实例分别计数，<=0 表示不限"),
            runtime("nway.jwt.expire-millis", "Token 有效期（毫秒）", GROUP_JWT, ConfigValueType.LONG, "86400000", "新登录与续期使用当前值，存量 Token 的 exp 不变"),
            runtime("nway.jwt.refresh-threshold-millis", "续期阈值（毫秒）", GROUP_JWT, ConfigValueType.LONG, "300000", "剩余不足该时长可续期"),
            runtime("nway.jwt.max-refresh-count", "最大续期次数", GROUP_JWT, ConfigValueType.INT, "30", "调小后存量会话下次续期会被拒绝"),

            // -------------------- 登录 / 外部认证 --------------------
            runtime("nway.login.external.enabled", "启用外部身份认证", GROUP_LOGIN, ConfigValueType.BOOLEAN, "false", "关闭后使用平台本地密码认证"),
            runtime("nway.login.external.base-url", "外部认证服务地址", GROUP_LOGIN, ConfigValueType.STRING,
                    "http://localhost:8085/eccp-portal2", "含 context-path"),
            runtime("nway.login.external.login-path", "外部登录路径", GROUP_LOGIN, ConfigValueType.STRING,
                    "/portal/user/login", null),
            runtime("nway.login.external.change-password-path", "外部改密路径", GROUP_LOGIN, ConfigValueType.STRING,
                    "/portal/user/nwayChangePassword", null),
            runtimeSensitive("nway.login.external.token", "外部认证内部凭据", GROUP_LOGIN, ConfigValueType.STRING,
                    "请求头 X-Nway-Token 的内部调用凭据"),
            runtime("nway.login.external.tenant-code", "外部用户归属租户", GROUP_LOGIN, ConfigValueType.STRING, "OA", null),
            runtime("nway.login.external.auto-provision", "自动补建影子账号", GROUP_LOGIN, ConfigValueType.BOOLEAN, "true", null),
            runtime("nway.login.external.local-fallback", "外部账号不存在时本地回退", GROUP_LOGIN, ConfigValueType.BOOLEAN,
                    "true", "保留平台管理员登录入口"),
            runtime("nway.login.external.connect-timeout-millis", "外部认证连接超时", GROUP_LOGIN, ConfigValueType.INT,
                    "3000", "变更后重建 HttpClient"),
            runtime("nway.login.external.read-timeout-millis", "外部认证读取超时", GROUP_LOGIN, ConfigValueType.INT,
                    "30000", null),

            // -------------------- 文件 --------------------
            runtime("nway.file.storage-type", "默认存储引擎", GROUP_FILE, ConfigValueType.STRING, "local",
                    "local / s3，保存时校验引擎已注册"),
            runtime("nway.file.max-size", "业务上传上限（字节）", GROUP_FILE, ConfigValueType.LONG, "209715200",
                    "不得大于 spring.servlet.multipart.max-file-size"),
            runtime("nway.file.allowed-extensions", "允许的扩展名", GROUP_FILE, ConfigValueType.LIST,
                    "jpg,jpeg,png,gif,webp,bmp,mp4,webm,ogg,pdf,doc,docx,xls,xlsx,ppt,pptx,txt,csv,zip,rar,7z",
                    "逗号分隔，不带点"),
            runtime("nway.file.ticket-ttl-seconds", "文件票据有效期（秒）", GROUP_FILE, ConfigValueType.LONG, "600", null),

            // -------------------- AI --------------------
            runtime("nway.ai.search.llm-routing-enabled", "启用大模型语义路由", GROUP_AI, ConfigValueType.BOOLEAN, "true", null),
            runtime("nway.ai.search.llm-routing-timeout-ms", "语义路由超时（毫秒）", GROUP_AI, ConfigValueType.LONG, "3000", null),
            runtime("nway.ai.search.routing-model", "语义路由模型", GROUP_AI, ConfigValueType.STRING, "", "为空时使用默认模型"),
            runtime("nway.ai.tools.lookup-options-enabled", "启用候选值查询工具", GROUP_AI, ConfigValueType.BOOLEAN, "false", null),
            runtime("nway.ai.tools.read-file-enabled", "启用附件读取工具", GROUP_AI, ConfigValueType.BOOLEAN, "true", null),
            runtime("nway.ai.tools.query-batch-enabled", "启用批量只读查询", GROUP_AI, ConfigValueType.BOOLEAN, "true",
                    "关闭后回退单次 query_interface"),
            runtime("nway.ai.tools.query-batch-max-calls", "批量查询最大接口数", GROUP_AI, ConfigValueType.INT, "5", null),
            runtime("nway.ai.tools.conversation-export-enabled", "启用会话导出", GROUP_AI, ConfigValueType.BOOLEAN, "true", null),
            runtime("nway.ai.limits.display-max-rows", "展示最大行数", GROUP_AI, ConfigValueType.INT, "200", null),
            runtime("nway.ai.limits.display-max-chars", "展示最大字符数", GROUP_AI, ConfigValueType.INT, "200000", null),
            runtime("nway.ai.limits.analysis-max-chars", "分析最大字符数", GROUP_AI, ConfigValueType.INT, "8000", null),
            runtime("nway.ai.limits.analysis-max-rows", "分析最大行数", GROUP_AI, ConfigValueType.INT, "100", null),
            runtime("nway.ai.limits.analysis-max-total", "分析最大总数", GROUP_AI, ConfigValueType.INT, "200", null),
            runtime("nway.ai.limits.turn-analysis-max-chars", "单轮分析最大字符数", GROUP_AI, ConfigValueType.INT, "24000", null),
            runtime("nway.ai.export.data-page-size", "导出分页大小", GROUP_AI, ConfigValueType.INT, "200", null),
            runtime("nway.ai.export.data-max-rows", "导出最大行数", GROUP_AI, ConfigValueType.INT, "200000", null),
            runtime("nway.ai.export.data-max-pages", "导出最大页数", GROUP_AI, ConfigValueType.INT, "1000", null),
            runtime("nway.ai.export.data-max-bytes", "导出文件最大字节数", GROUP_AI, ConfigValueType.LONG, "209715200", null),
            runtime("nway.ai.export.docx-max-rows", "docx 导出最大行数", GROUP_AI, ConfigValueType.INT, "2000", null),
            runtime("nway.ai.export.conversation-max-messages", "会话导出最大消息数", GROUP_AI, ConfigValueType.INT, "2000", null),
            runtime("nway.ai.export.conversation-max-chars", "会话导出最大字符数", GROUP_AI, ConfigValueType.INT, "500000", null),
            runtime("nway.ai.file.admin-cross-user-read", "允许管理员跨用户读取附件", GROUP_AI, ConfigValueType.BOOLEAN,
                    "false", "开启后仍须持有 ai_chat:read_any"),
            runtime("nway.ai.group.max-user-fields", "接口组用户填写字段阈值", GROUP_AI, ConfigValueType.INT, "10",
                    "目标接口完全由用户填写时，超过该字段数给出提示"),

            // -------------------- 消息 --------------------
            runtime("nway.message.mail.from", "邮件发送方", GROUP_MESSAGE, ConfigValueType.STRING, "", null),
            runtime("nway.message.mail.reply-to", "邮件回复地址", GROUP_MESSAGE, ConfigValueType.STRING, "",
                    "可选，Reply-To 地址"),
            runtime("nway.message.email.enabled", "启用邮件渠道", GROUP_MESSAGE, ConfigValueType.BOOLEAN, "true",
                    "需同时配置 spring.mail.host 才可用"),
            runtime("nway.message.wxwork.corpid", "企业微信 CorpId", GROUP_MESSAGE, ConfigValueType.STRING, "", null),
            runtimeSensitive("nway.message.wxwork.corpsecret", "企业微信 CorpSecret", GROUP_MESSAGE, ConfigValueType.STRING, null),
            runtime("nway.message.wxwork.agentid", "企业微信 AgentId", GROUP_MESSAGE, ConfigValueType.INT, "0", null),
            runtime("nway.message.dingtalk.app-key", "钉钉 AppKey", GROUP_MESSAGE, ConfigValueType.STRING, "", null),
            runtimeSensitive("nway.message.dingtalk.app-secret", "钉钉 AppSecret", GROUP_MESSAGE, ConfigValueType.STRING, null),
            runtime("nway.message.dingtalk.agentid", "钉钉 AgentId", GROUP_MESSAGE, ConfigValueType.INT, "0", null),
            runtime("nway.message.sms.enabled", "启用短信渠道", GROUP_MESSAGE, ConfigValueType.BOOLEAN, "false",
                    "需同时配置 endpoint 等凭据才可用"),
            runtime("nway.message.sms.provider", "短信供应商实现", GROUP_MESSAGE, ConfigValueType.STRING, "generic-http",
                    "供应商 SPI 标识，首个实现 generic-http"),
            runtime("nway.message.sms.endpoint", "短信供应商接口地址", GROUP_MESSAGE, ConfigValueType.STRING, "",
                    "http/https URL"),
            runtime("nway.message.sms.access-key-id", "短信 AccessKeyId", GROUP_MESSAGE, ConfigValueType.STRING, "", null),
            runtimeSensitive("nway.message.sms.access-key-secret", "短信 AccessKeySecret", GROUP_MESSAGE, ConfigValueType.STRING, null),
            runtime("nway.message.sms.sign-name", "默认短信签名", GROUP_MESSAGE, ConfigValueType.STRING, "", null),
            runtime("nway.message.sms.phone-pattern", "手机号校验正则", GROUP_MESSAGE, ConfigValueType.STRING,
                    "^(?:1[3-9]\\d{9}|\\+?[1-9]\\d{6,14})$", "默认支持中国大陆 11 位手机号与 E.164"),
            runtime("nway.message.sms.rate-limit-per-minute", "单租户每分钟短信上限", GROUP_MESSAGE, ConfigValueType.INT,
                    "60", "防刷与费用控制，<=0 表示不限制"),
            runtime("nway.message.sms.daily-limit", "单租户每日短信上限", GROUP_MESSAGE, ConfigValueType.INT, "1000",
                    "<=0 表示不限制"),
            runtime("nway.message.retry.max-retry", "投递最大重试次数", GROUP_MESSAGE, ConfigValueType.INT, "3", null),
            runtime("nway.message.retry.backoff-seconds", "投递重试退避间隔（秒）", GROUP_MESSAGE, ConfigValueType.LIST,
                    "60,300,900", "逗号分隔，按重试次数依次取用"),
            runtime("nway.message.send.max-recipients", "单次接收人数上限", GROUP_MESSAGE, ConfigValueType.INT, "5000",
                    null),
            runtime("nway.message.send.max-title-length", "消息标题长度上限", GROUP_MESSAGE, ConfigValueType.INT, "200",
                    null),
            runtime("nway.message.send.max-content-length", "消息正文长度上限", GROUP_MESSAGE, ConfigValueType.INT,
                    "20000", null),
            runtime("nway.message.dispatch.lease-seconds", "投递抢占租约时长（秒）", GROUP_MESSAGE, ConfigValueType.INT,
                    "300", "租约过期后其他实例可回收 sending 任务"),

            // -------------------- 安全 / 其他 --------------------
            runtime("nway.tenant.quota.internal-qps", "单租户内部接口 QPS", GROUP_SECURITY, ConfigValueType.INT, "1000",
                    "≤0 表示不限制；按调用实时读取"),
            runtime("nway.audit.exclude-paths", "审计排除路径", GROUP_SECURITY, ConfigValueType.LIST,
                    "/message/polling,/login/refresh,/open/token,/configCenter", "逗号分隔；命中后不写审计"),
            runtime("nway.internal.service.allowed-issuers", "内部服务允许签发方", GROUP_SECURITY, ConfigValueType.LIST,
                    "workflow", "逗号分隔"),
            runtime("nway.internal.service.audience", "内部服务受众", GROUP_SECURITY, ConfigValueType.STRING,
                    "nway-system", null),
            runtime("nway.internal.service.required-scope", "内部服务要求 scope", GROUP_SECURITY, ConfigValueType.STRING,
                    "msg:send", null),
            runtime("nway.internal.service.allowed-channels", "内部服务允许渠道", GROUP_SECURITY, ConfigValueType.LIST,
                    "inbox,sms,email", "逗号分隔；支持 * 表示全部渠道（wxwork 默认不放开）"),
            runtime("nway.open.sso.allow-http-redirect", "允许 http 回调", GROUP_SECURITY, ConfigValueType.BOOLEAN,
                    "false", "仅本地联调开启，生产默认拒绝")
    );

    private static final Map<String, ConfigKeyDefinition> BY_KEY;

    static {
        Map<String, ConfigKeyDefinition> map = new LinkedHashMap<>();
        for (ConfigKeyDefinition definition : ALL) {
            ConfigKeyDefinition previous = map.putIfAbsent(definition.key(), definition);
            if (previous != null) {
                throw new IllegalStateException("配置 key 重复注册：" + definition.key());
            }
        }
        BY_KEY = Map.copyOf(map);
    }

    private ConfigKeyRegistry() {
    }

    public static List<ConfigKeyDefinition> all() {
        return ALL;
    }

    /** 按分组读取注册表定义。 */
    public static List<ConfigKeyDefinition> byGroup(String group) {
        return ALL.stream().filter(definition -> definition.group().equals(group)).toList();
    }

    public static ConfigKeyDefinition get(String key) {
        return BY_KEY.get(key);
    }

    public static boolean contains(String key) {
        return BY_KEY.containsKey(key);
    }

    /** 是否运行期配置（允许 DB / Nacos / Apollo 覆盖）。 */
    public static boolean isRuntime(String key) {
        ConfigKeyDefinition definition = BY_KEY.get(key);
        return definition != null && definition.runtime();
    }

    private static ConfigKeyDefinition startup(String key, String name, ConfigValueType type, String defaultValue,
                                               boolean sensitive, String remark) {
        return new ConfigKeyDefinition(key, name, GROUP_STARTUP, type, defaultValue, sensitive,
                ConfigScope.STARTUP, remark);
    }

    private static ConfigKeyDefinition runtime(String key, String name, String group, ConfigValueType type,
                                               String defaultValue, String remark) {
        return new ConfigKeyDefinition(key, name, group, type, defaultValue, false, ConfigScope.RUNTIME, remark);
    }

    private static ConfigKeyDefinition runtimeSensitive(String key, String name, String group, ConfigValueType type,
                                                        String remark) {
        return new ConfigKeyDefinition(key, name, group, type, "", true, ConfigScope.RUNTIME, remark);
    }

}
