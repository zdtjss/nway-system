# nway-system JWKS 对接说明（关联系统）

> 版本：v1.0  
> 日期：2026-12-04  
> 适用：nway-workflow、nway-app-oa、eccp-bff-service，以及后续接入的 wform / ECCP 其他服务

## 1. 公钥端点

| 端点 | 用途 |
| --- | --- |
| `GET {nway-system}/.well-known/jwks.json` | 用户 Token（`scope=USER`） |
| `GET {nway-system}/.well-known/jwks-open.json` | 开放平台 Token（`scope=OPEN`） |

- 匿名可访问，无需携带 Token。
- 响应头带 `Cache-Control: public, max-age=300` 与 `ETag`，建议支持 `If-None-Match`。
- 内容只含 `PREPARED / ACTIVE / PREVIOUS` 公钥，不含私钥。
- 按 IP 分钟级限流（`nway.jwt.jwks.rate-limit-per-minute`，默认 600/min），超限返回 429；限流在 nway-system 应用内执行，多实例按实例分别计数，网关可再叠加全局限流。

示例：

```json
{
  "keys": [
    {
      "kty": "RSA",
      "use": "sig",
      "alg": "RS256",
      "kid": "RFC7638-thumbprint",
      "n": "base64url",
      "e": "AQAB"
    }
  ]
}
```

## 2. 验签流程（必须按此顺序）

1. 解析 JWT header，取 `alg` 与 `kid`。
2. `alg` 白名单：
   - 迁移期：`HS256/HS384/HS512`（legacy，共享密钥）与 `RS256/ES256`（JWKS）；
   - 明确拒绝 `none` 及其他算法。
3. 非对称 Token：
   - `kid` 必填；按 `kid` 从 JWKS 取公钥；
   - 公钥类型必须与 `alg` 匹配（RS256→RSA，ES256→EC P-256），防止算法混淆；
   - 未知 `kid`：立即刷新一次 JWKS（限频，建议最小刷新间隔 5s）后仍未命中则拒绝；
   - 验签时允许 60s 时钟偏移。
4. 对称 Token：
   - 仅用于 legacy 兼容；按“当前 secret → previous-secrets（新到旧）”逐个尝试；
   - `legacy-hs256-enabled=false` 且签发方已切 RS256 后，可关闭 HS 验签。

## 3. 缓存与失败策略

| 场景 | 行为 |
| --- | --- |
| 正常 | 缓存 `kid -> PublicKey` 300s（默认；调高会扩大轮换窗口，需同步增大 `propagation-wait-seconds`，建议加 ±10% 抖动） |
| 未知 kid | 触发一次限频刷新；仍未知则拒绝 |
| 刷新失败但缓存未过期 | 继续使用缓存 |
| 缓存已过期且刷新失败 | **fail-closed**，拒绝该 Token |
| JWKS 从未加载成功 | 拒绝所有非对称 Token（不要回退到共享密钥验签） |

补充：

- 未知 `kid` 的刷新应做 single-flight + 最小间隔（建议 5s），避免攻击者用随机 `kid` 放大 JWKS 请求。
- 刷新失败但缓存未过期时继续用缓存；缓存过期后必须 fail-closed，禁止使用过期公钥放行。
- 启动时 JWKS 拉取失败不阻塞应用启动，但非对称 Token 一律拒绝，直到首次成功加载。
- 轮换传播窗口必须满足：nway-system 的 `propagation-wait-seconds` ≥ 验签方 `jwks-cache-seconds` × 1.1 + nway-system 密钥轮询间隔（60s）。默认 390s = 330s + 60s。

## 4. 迁移期配置

| 系统 | 配置项 |
| --- | --- |
| nway-workflow | `workflow.security.host-jwt.previous-secrets`、`jwks-url`、`jwks-cache-seconds`、`jwks-min-refresh-seconds` |
| nway-app-oa | `nway.host-jwt.previous-secrets`、`jwks-url`、`jwks-cache-seconds`、`jwks-min-refresh-seconds` |
| eccp-bff | `nway.auth.previous-secrets`、`jwks-url`、`jwks-cache-seconds`、`jwks-min-refresh-seconds` |

迁移步骤：

1. nway-system 保持 `signing-alg=HS256`，先发布 JWKS（不改变签发行为）。
2. 各验签方升级为“HS 多密钥 + RS256/ES256 JWKS”双验，并配置 `jwks-url`。
3. nway-system 执行 `POST /security/jwt/keys/prepare` → 等待传播 → `activate`，确认 JWKS 已下发新 `kid`。
4. nway-system 切换 `signing-alg=RS256`，新 Token 带 `kid`。
5. 观察 401/未知 kid 指标，待旧 Token 过期（≥ 最大会话时长）后再关闭 legacy HS。

## 5. legacy HS 兼容窗口与 `previous-secrets` 移除

| 阶段 | nway-system | 验签方 | 操作 |
| --- | --- | --- | --- |
| 切 RS256 前 | `signing-alg=HS*`，`legacy-hs256-enabled=true` | 配置当前 secret + `previous-secrets`，并配置 `jwks-url` | 先发布 JWKS 与双验能力 |
| 切 RS256 后 | `signing-alg=RS256`，legacy 仍开启 | 双验运行 | 等所有 HS Token 自然过期（≥ `nway.jwt.expire-millis` + 60s） |
| 关闭 legacy | `legacy-hs256-enabled=false` | HS 验签可保留但不会再收到 HS Token | 确认无旧 Token 后，从各验签方移除 `previous-secrets` |
| 收尾 | 可移除 `legacy-hs256-secrets` | 仅保留 JWKS 验签 | 观察 401 与未知 kid 指标 |

注意：

- `previous-secrets` 必须按「新到旧」排列；移除前确认对应 Token 已全部过期。
- 关闭 legacy HS 后，旧 HS Token 立即 401；回滚只需把 `legacy-hs256-enabled` 改回 `true`（热更）。
- RS256 私钥轮换/应急轮换不影响验签方配置，JWKS 会自动出现新 `kid`；未知 kid 刷新策略见第 2、3 节。

## 6. 注意事项

- 不要缓存私钥；不要记录完整 Token。
- ES256 签名为 JOSE 的 `r||s`（P1363），Java 8 使用 `SHA256withECDSA` 时需 DER 转换，Java 15+ 可直接用 `SHA256withECDSAinP1363Format`。
- JWKS 地址应使用内网 HTTPS（如 `https://nway.top/nway-system/.well-known/jwks.json`），并校验服务端证书；仓库自签证书需导入验签方信任库。
- 多集群部署时确认各集群指向同一 nway-system JWKS。
