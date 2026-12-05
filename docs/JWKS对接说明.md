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
2. `alg` 白名单：仅 `RS256/ES256`；明确拒绝 `none`、`HS256/HS384/HS512` 及其他算法。
3. 验签：
   - `kid` 必填；按 `kid` 从 JWKS 取公钥；
   - 公钥类型必须与 `alg` 匹配（RS256→RSA，ES256→EC P-256），防止算法混淆；
   - 未知 `kid`：立即刷新一次 JWKS（限频，建议最小刷新间隔 5s）后仍未命中则拒绝；
   - 验签时允许 60s 时钟偏移。

## 3. 缓存与失败策略

| 场景 | 行为 |
| --- | --- |
| 正常 | 缓存 `kid -> PublicKey` 300s（默认；调高会扩大轮换窗口，需同步增大 `propagation-wait-seconds`，建议加 ±10% 抖动） |
| 未知 kid | 触发一次限频刷新；仍未知则拒绝 |
| 刷新失败但缓存未过期 | 继续使用缓存 |
| 缓存已过期且刷新失败 | **fail-closed**，拒绝该 Token |
| JWKS 从未加载成功 | 拒绝所有 Token，不得回退到任何共享密钥 |

补充：

- 未知 `kid` 的刷新应做 single-flight + 最小间隔（建议 5s），避免攻击者用随机 `kid` 放大 JWKS 请求。
- 刷新失败但缓存未过期时继续用缓存；缓存过期后必须 fail-closed，禁止使用过期公钥放行。
- 启动时 JWKS 拉取失败不阻塞应用启动，但非对称 Token 一律拒绝，直到首次成功加载。
- 轮换传播窗口必须满足：nway-system 的 `propagation-wait-seconds` ≥ 验签方 `jwks-cache-seconds` × 1.1 + nway-system 密钥轮询间隔（60s）。默认 390s = 330s + 60s。

## 4. 对接配置

| 系统 | 配置项 |
| --- | --- |
| nway-workflow | `jwks-url`、`jwks-cache-seconds`、`jwks-min-refresh-seconds` |
| nway-app-oa | `jwks-url`、`jwks-cache-seconds`、`jwks-min-refresh-seconds` |
| eccp-bff | `jwks-url`、`jwks-cache-seconds`、`jwks-min-refresh-seconds` |

接入步骤：

1. 各验签方配置 `jwks-url`，实现按 `kid` 取公钥验签；不再需要任何 HMAC 共享密钥。
2. nway-system 的 USER / OPEN 密钥由 `signing-alg`（RS256/ES256）签发，首次启动无 ACTIVE 密钥时自动生成，后续通过 `prepare/activate/retire` 轮换。
3. 验签方无需重启即可通过 JWKS 获取新公钥；未知 `kid` 触发限频刷新。
4. 直接观察 401 与未知 kid 指标即可，无 HS 兼容窗口。

## 5. 无 legacy HS 窗口

nway-system 已移除 HMAC JWT 的签发与验签，不再存在 `previous-secrets`、`legacy-hs256-enabled` 等迁移配置：

- Token 一律为 `RS256/ES256` 且带 `kid`；验签方仅需 JWKS。
- 私钥轮换/应急轮换不影响验签方配置，JWKS 会自动出现新 `kid`；未知 kid 刷新策略见第 2、3 节。
- 若对接方自身仍保留 HS 验签分支，仅用于其他签发方，不属于本对接范围。

## 6. 注意事项

- 不要缓存私钥；不要记录完整 Token。
- ES256 签名为 JOSE 的 `r||s`（P1363），Java 8 使用 `SHA256withECDSA` 时需 DER 转换，Java 15+ 可直接用 `SHA256withECDSAinP1363Format`。
- JWKS 地址应使用内网 HTTPS（如 `https://nway.top/nway-system/.well-known/jwks.json`），并校验服务端证书；仓库自签证书需导入验签方信任库。
- 多集群部署时确认各集群指向同一 nway-system JWKS。
