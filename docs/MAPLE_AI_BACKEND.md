# Maple_AI 服务端接口合同

本文件是 Maple_Code 与 Maple_AI 的接口合同及新增需求清单。核对日期：**2026-12-08**。

- 账户接口：`https://mapleai.dev`；推理接口：`https://api.mapleai.dev/v1`（OpenAI 兼容）。应用内地址的唯一来源保持为 `core/MapleBrand.kt`。
- 本次合同对应已交付服务的业务版本 `1802af8893e3fe64c713f51b271683aed5a19280`，发布标识 `20261208T002837Z-1802af8893e3`；依据该次发布记录及相应源码合同核对。
- 设备登录、应用密钥、模型目录、用量汇总、会话分享、加密云同步均已提供。网站发布后台为可选能力，应用更新使用 GitHub Releases。
- 本文记录服务端行为。**客户端接线、编译、测试和真实设备验收状态，由本轮主 Agent 在复核结束后统一填写**；服务部署状态与客户端验收状态分别记录。
- 新增服务端需求集中追加到第 4.4 节；文档中仅保留公开接口、协议字段及脱敏示例。

## 通用约定

- 通常响应为 `{"success":true|false,"message":"...","data":...}`，失败可带 `code`。部分历史接口仍以 HTTP 200 返回 `success=false`，需同时检查 HTTP 状态、`success`、`code` 和挑战字段。
- 服务端错误码用于分支判断，界面映射到本地资源文案；有明确原因时显示对应原因与可执行动作。禁止把内部代码直接当用户文案。
- 请求带 `User-Agent: Maple_Code`、`Accept: application/json`、`Accept-Language: <设备语言>`；需要 Cookie 来源校验的请求带当前可信账户站点的 `Origin`。
- 账户业务使用登录签发的 `Authorization: Bearer <access_token>`，以及 `New-Api-User: <用户 ID>`；`X-Auth-Session: <session.sid>` 表达预期会话身份。账户会话与推理密钥分开保存、分开使用。
- Cookie 按实际域名、Path、Secure 和失效时间收发。刷新凭据只发送到匹配的账户路径。Cookie 与会话以 Android Keystore AES/GCM 加密保存。
- `/api/app/token/ensure`、`/api/app/models`、`/api/app/usage/summary`、分享及同步接口要求真实登录会话；个人访问令牌、推理密钥及派生机器会话均不满足该要求。拒绝个人访问令牌时为 HTTP 403 / `AUTH_SESSION_REQUIRED`。
- 所有 `expires_at`、`access_expires_at`、`created_at`、`updated_at` 时间戳按各接口定义使用 **Unix 秒**。
- 普通账户响应体读取限额为 **2 MiB**；所有 `/api/app/sync` 响应单独使用 **8 MiB**，包含状态、写入、校验块与冲突响应。
- 自动续期及重试必须绑定发起请求时的账户与会话。切换账户或退出后，旧请求的结果、401、重试和回执不得写入新账户状态。一次性 proof 操作、支付下单和消耗 state 的 OAuth exchange 按各自协议处理。
- 服务端返回 `Retry-After` 时按实际秒数或 HTTP 日期解释；通用限流通常使用 HTTP 429，存在等待时间时写秒数。各专项拒绝分支的字段以实际响应为准。

## 1. 账户、支付与推理接口

### 1.1 公开状态、注册与人机验证

| 方法与路径 | 请求与返回 |
| --- | --- |
| `GET /api/status` | 公开功能开关、额度展示设置、注册与登录设置、支付与 OAuth 公开配置。按实际返回读取 `quota_per_unit`、`quota_display_type`、汇率及功能开关。 |
| `GET /api/user/login/encryption-key` | 返回 `data.kid`、`data.public_key`（PEM）及实际加密状态，供登录与密码安全验证共用。 |
| `GET /api/verification?email=` | 发送注册邮箱验证码；按实际 `success/code` 判断。 |
| `POST /api/user/register` | 接收 `username/password/email/verification_code`；推广邀请人为 `aff_code`；开启注册邀请策略时另需 `invitation_code`。注册成功后再按登录流程创建会话。 |

- 注册继续接收 TLS 传输的 `password` 字段，登录加密开关不为注册增加 `password_encrypted/encryption_key_id` 解密分支。
- 当前所属站点关闭邮箱验证时接受空 email；输入非空时验证格式。其他注册开关及邀请策略独立生效。
- 邮箱码为 `[0-9a-f]{6}`，默认有效 10 分钟，最多 5 次错误，消费即失效。发送限流为同 IP 30 秒最多 2 次；没有固定同邮箱 60 秒合同。已注册邮箱返回一致成功响应，但不新签码。
- Turnstile 使用 `X-Turnstile-Token`（兼容 query `turnstile`），Cap 使用 `X-Cap-Token`。缺失、失败、服务不可用分别为 `HUMAN_CHECK_REQUIRED/FAILED/UNAVAILABLE`，现有分支保留 HTTP 200 失败响应。
- 原生登录、注册与邮箱验证码表单始终保留；需要人机验证时在应用内打开专用验证面板，协议见 4.5。GitHub 入口使用应用内 OAuth 页；账户页不展示设备登录或其他登录方式入口。3.1 保留设备登录协议记录与账户层回归。

### 1.2 登录、挑战与会话续期

| 方法与路径 | 请求 | 返回 |
| --- | --- | --- |
| `POST /api/user/login` | `username/password`；开启密码加密时使用 `username/password_encrypted/encryption_key_id` | 成功返回 `user/access_token/access_expires_at/token_type/session`；需要验证时返回挑战。 |
| `POST /api/user/login/verify` | `flow_token/method:"2fa"/code` | 完成当前登录挑战，成功返回会话。 |
| `POST /api/user/login/2fa` | 既有 2FA 入口，携带当前挑战要求的字段 | TOTP 与备用码走同一验证逻辑。 |
| `POST /api/user/auth/refresh` | 真实刷新 Cookie，允许的 `Origin`；可带预期 `X-Auth-Session` | 轮换 Cookie，返回新的 `access_token/access_expires_at/token_type/session/user`。 |
| `POST /api/user/auth/logout` | 当前刷新 Cookie，允许的 `Origin`；可带预期 SID | 撤销会话并清除 Cookie。 |

登录挑战包含 `require_verification:true`、`flow_token`、`expires_at`、`methods:[{method,available,...}]`。`AUTH_VERIFICATION_REQUIRED` 可与 `success=true` 一起返回；只有收到真实会话后才进入已登录状态。

- Access JWT 有效期 **15 分钟**；登录挑战 **5 分钟**。令牌过期为 HTTP 401 / `AUTH_TOKEN_EXPIRED`。
- 错误 MFA 仍可能为 HTTP 200 / `success=false` / `SECURITY_VERIFICATION_FAILED`；锁定为 `SECURITY_VERIFICATION_LOCKED`。因子连续失败到 5 次锁定 300 秒；错误输入不消费 flow，挑战期限不顺延。无效、过期、消费或失配为 `AUTH_FLOW_INVALID`。
- 备用码成功验证与会话创建在同一事务消费，单次有效。
- 刷新凭据为 **`new_api_refresh`** Cookie：host-only、`Path=/api/user/auth`、HttpOnly、SameSite=Strict，生产安全 Cookie 使用 Secure；总期限沿实际会话失效时间，默认 **30 天**。`X-Auth-Session` 本身不是凭据。
- 安全 Cookie 模式校验允许的 Origin/Referer；缺少允许来源为 HTTP 403 / `AUTH_ORIGIN_FORBIDDEN`。
- Refresh 轮换 secret，不增加 session version，旧 Access JWT 仍按原失效时间或实际撤销状态判断。前一刷新凭据有 **30 秒**协调窗口，窗口之后重放会撤销会话族。
- 无效或撤销为 HTTP 401（`AUTH_UNAUTHORIZED` / `AUTH_SESSION_REVOKED`）；SID 失配及刷新竞争为 HTTP 409（`AUTH_SESSION_MISMATCH` / `AUTH_REFRESH_RACE`）；存储故障保留 HTTP 500。
- 普通业务读取不轮换刷新 Cookie。安全设置变更可能返回新的 JWT/session version，客户端应用真实会话轮换回执。

登录及密码安全验证的 `password_encrypted` 共用格式：

```text
v2.<标准Base64 RSA包裹AES密钥>.<标准Base64 nonce>.<标准Base64 ciphertext+tag>
```

每次生成 AES-256 密钥，nonce 12 字节、GCM tag 16 字节，AAD 为 `password-v2:<kid>`。RSA-OAEP 使用 SHA-256、MGF1-SHA-256、label=`password-v2`；完整封装最多 4096 字节。安全验证的加密开关取 `/api/verify/methods` 返回的 `password_encryption_enabled`，公钥仍取同一登录加密公钥接口。

### 1.3 账户、分组与应用推理接入

| 方法与路径 | 合同 |
| --- | --- |
| `GET /api/user/self` | 当前账户的 `id/username/display_name/email/group/quota/used_quota/request_count` 等字段。 |
| `GET /api/user/self/groups` | 当前账户可选分组及描述、倍率；自动分组按实际配置处理。 |
| `GET /api/user/models?group=` | 返回模型名数组；`auto` 为当前账户可用自动分组的启用模型去重结果。 |
| `POST /api/app/token/ensure` | 应用密钥的正式获取入口，详见 3.2。 |
| `GET /api/app/models?group=` | 实际可达的模型目录和定价，详见 3.3。 |
| `GET /v1/models` | 使用推理密钥读取推理模型目录。 |

应用生成并保存稳定 `device_id`，按所选分组调用 ensure。获得的 key 写入现有 Maple_AI Provider，后续推理继续走原 Provider 链路。默认分组结合用户选择、实际可用 `auto` 与账户自身分组决定。

兼容接口的准确行为：

- `GET /api/token/search?keyword=&p=1&page_size=100` 返回分页 `data.items`；无 `%` 为精确匹配，`abc%` 为前缀、`%abc%` 为包含。软删除记录被排除。此搜索不用于按名称认领应用密钥。
- `POST /api/token/` 成功返回新记录及 `id`；真实 key 在首发响应交付。幂等 receipt 重放返回脱敏记录，顶层为 `created_from_replay:true`。
- `POST /api/token/{id}/key` 是绑定 token、凭据版本、action 与 body 的一次性旧密钥领取；已有普通密钥另有客户端密封协议。应用新接入使用 ensure。
- 密钥名称 trim 后非空，最多 **50 UTF-8 字节**；按字节预算截断。状态 1/2/3/4 分别为启用/停用/过期/耗尽；鉴权还检查真实时间与额度。
- 模型名称、厂商与图标仅用于展示。上下文、视觉、思考、工具等能力以真实配置为准，缺少能力字段时保留未知状态。

### 1.4 余额、签到、日志与用量

| 方法与路径 | 合同 |
| --- | --- |
| `POST /api/user/topup` | 请求 `key`；成功 `data` 为到账的原始 quota。 |
| `GET /api/user/checkin?month=YYYY-MM` | `data={enabled,min_quota,max_quota,stats:{total_quota,total_checkins,checkin_count,checked_in_today,records:[{checkin_date,quota_awarded}]}}`。 |
| `POST /api/user/checkin` | 成功 `data={quota_awarded,checkin_date}`；可能要求当前人机验证。 |
| `GET /api/log/self?p=&page_size=&type=` | 按服务端类型过滤、计数及分页，返回 `data.items/total/page/page_size`；支持模型、密钥、分组、request_id 和时间范围过滤。 |
| `GET /api/app/usage/summary` | 指定日期范围汇总，详见 3.4。 |

- 签到的今天和默认月份使用服务器本地时区。`total_checkins/total_quota` 为历史累计；`checkin_count/records` 属查询月份，本月额度汇总该月 `records.quota_awarded`。
- 日志 `type=0` 为全部，1/2/3/4/5/6/7 分别为充值/消费/管理/系统/错误/退款/登录。`group/use_time/is_stream/content` 可为零值，用户响应经过公开字段投影。`id` 是分页显示序号，不作为持久游标。
- 额度展示根据 `quota_per_unit`、`quota_display_type` 与对应汇率解释；TOKENS 使用原始额度。

### 1.5 支付、订单与第三方登录

| 方法与路径 | 请求与返回 |
| --- | --- |
| `GET /api/user/topup/info` | 支付开关、`pay_methods[].name/type/min_topup`、金额选项、折扣及其他支付公开配置。`name` 为后台配置的展示名称。 |
| `POST /api/user/amount` | 请求 `amount/payment_method`，返回应付金额。 |
| `POST /api/user/stripe/amount`、`/api/user/waffo/amount`、`/api/user/waffo-pancake/amount` | 请求 `amount`，返回对应方式金额。 |
| `POST /api/user/pay` | 请求 `amount/payment_method`，按实际返回的订单与支付方式完成付款。 |
| `POST /api/user/stripe/pay` | 请求 `amount/payment_method:"stripe"`，返回 `data.pay_link`。 |
| `POST /api/user/waffo/pay` | 请求 `amount/pay_method_index`，返回 `data.payment_url`。 |
| `POST /api/user/waffo-pancake/pay` | 请求 `amount`，返回 `data.checkout_url`。 |
| `POST /api/user/creem/pay` | 请求 `product_id/payment_method:"creem"`，返回 `data.checkout_url`。 |
| `GET /api/user/topup/self?p=&page_size=` | 认证读取订单记录；包含 `trade_no/amount/money/payment_method/status/create_time/complete_time` 等字段。 |
| `POST /api/oauth/state` | `provider/intent:"login"`；返回 `flow_token/expires_at`，优先使用实际返回的授权地址。 |
| `GET /api/oauth/{provider}?code=&state=` | 消耗当前授权 state；返回登录会话或 MFA 挑战。 |

- 充值与订阅支付完成页为当前站点 `/app/payment-done?trade_no=<订单标识>`。回跳只触发刷新；付款状态与到账以认证查询订单、余额的真实结果为准。
- 订单状态为 `pending/success/expired/failed`。当前支付路径的 `epay_pending_expires_in:null` 表示没有发布固定自动过期时长；15 分钟支付视图票据与订单时效分别处理。
- 下单失败为 `payment_request_failed`；网关结果未决为 `payment_creation_unresolved`，保留原 pending 订单并查询该单；支付视图配置错误为 `payment_view_unavailable`。界面显示本地对应原因。
- 历史订单 `amount`、到账 quota 和实付金额分别解释。TOKENS 下输入原始 quota，历史数量为 `floor(input/quota_per_unit)`，到账再乘 `quota_per_unit`；非 TOKENS 保留输入整数。`money` 与原生订单投影的 `amount` 为计价、分组倍率和折扣后的 CNY，原生投影带 `currency:CNY`。
- OAuth state 的 `expires_at` 为 Unix 秒，TTL **10 分钟**；旧错配/过期分支可能只有 HTTP 403 与 message。
- OAuth 回调可经当前站点、自有提供方或主站后再次回到当前站点；没有统一应用登录完成 URL。应用设备登录以 `/api/app/device/token` 成功作为完成条件。
- 当前 `/api/status` 没有企业 SSO 多域导航允许清单。第三方登录使用系统浏览器设备流程，另需内嵌导航能力时集中追加合同需求。

### 1.6 推理失败

- 推理使用既有 Provider 链路。真实可重试的网络、HTTP 408/429/5xx 及响应流中断按运行时既有次数和等待策略处理；`Retry-After` 同时支持秒数与 HTTP 日期。
- 余额不足、明确停用或耗尽、模型不存在、内容策略和 Cyber 拒绝分别识别，避免重复同一无效请求。
- 原生余额标记：Claude `/v1/messages` 保留 `permission_error`，以 `error.code:"INSUFFICIENT_BALANCE"` 分类；Gemini 保留数值 `error.code:403` 与 `PERMISSION_DENIED`，读取 `error.details[]` 中 `@type:"type.googleapis.com/google.rpc.ErrorInfo"`、`reason:"INSUFFICIENT_BALANCE"`、`domain:"mapleai.dev"`。JSON 和 SSE 的错误对象字段一致，已开始的 SSE 仍为 HTTP 200。Key 预扣不足继续按 `token quota insufficient` 区分；其他权限错误、`RESOURCE_EXHAUSTED` 和服务故障按原有分类处理。服务端交付版本为 `39076eacebb9bac19787b679da7af778610a2072`。
- 服务保留符合公开分类格式的 Cyber 代码及 Responses `incomplete_details.reason`、`stop_details.category` 分类；公开响应按实际字段判断。
- 尚未发出响应的 HTTP 429/503 优先保留有效 `Retry-After`，否则默认 1 秒；SSE 开始后不再重写 HTTP 头。
- 界面使用本地资源文案，不原样回显可能含请求内容的推理错误正文。

## 2. 已确认的合同差异

原第 2 节 37 项问题已归入上述合同及第 3 节，接线时重点核对以下差异：

| 旧假设 | 已部署合同 |
| --- | --- |
| 只凭 Cookie 与 SID 即可刷新 | 真实刷新 Cookie 加允许的 Origin；SID 只是身份校验。 |
| HTTP 200 即成功 | MFA、人机验证等仍有 `success=false` 分支；挑战响应也未签发会话。 |
| 登录密文同时用于注册 | 注册使用 `password`；密码登录及安全验证才有对应解密分支。 |
| 30 个字符总在密钥名称限制内 | 名称最多 50 UTF-8 字节。 |
| 按名称搜索并反复读取普通密钥 | 使用按设备与分组绑定的 ensure；旧普通密钥领取为一次性精确 proof 操作。 |
| 设备登录确认同时完成发钥验证 | 设备审批和发钥属于不同 scope、不同操作及不同会话。 |
| 按型号猜测模型能力 | 无真实能力字段时保留未知；动态价格不显示统一静态价格。 |
| 签到累计值就是本月 | 历史总累计与本月 records/count 分开使用。 |
| 日志 id 可当增量游标 | id 是分页显示序号。 |
| 支付回到网站即完成 | 按实际订单和到账结果判断；未决下单查原单。 |
| 所有账户响应最多 2 MiB | 同步全部响应读取限额单独为 8 MiB。 |
| 分享与同步等待新增后端 | 两者已提供，按 3.7/3.8 接线。 |
| 应用更新依赖网站发布后台 | 应用使用 GitHub Releases，网站发布后台可选。 |

## 3. 已部署的应用接口

### 3.1 浏览器设备授权登录

```http
POST /api/app/device/code
Content-Type: application/json

{"client":"maple_code","device_name":"Pixel 9"}
```

`client` 仅接受 `maple_code`，设备名 trim 后非空、最多 128 UTF-8 字节。成功 `data`：

```json
{
  "device_code": "<设备票据>",
  "user_code": "ABCD-EFGH",
  "verification_uri": "https://mapleai.dev/device",
  "verification_uri_complete": "https://mapleai.dev/device?code=ABCD-EFGH",
  "expires_in": 600,
  "interval": 5
}
```

应用在系统浏览器打开服务返回的可信验证地址，以当前 interval 轮询：

```http
POST /api/app/device/token
Content-Type: application/json

{"device_code":"<设备票据>"}
```

- 等待与终止分支为 `success=false`，`data.error` 取 `authorization_pending/slow_down/expired_token/access_denied`，同时读取实际 `data.interval`。过快轮询每次把 interval 增加 5 秒。
- 数据库、会话限额或签发错误保留实际 HTTP/code，按对应原因处理。
- 成功 `data={user,access_token,access_expires_at,token_type,session}`，同时下发独立应用刷新 Cookie，`login_method=device`。浏览器原会话保留，设备票据消费后失效。
- 网站审批接口为 `GET /api/app/device/authorization?code=`、`POST /api/app/device/approve`、`POST /api/app/device/deny`；后两项请求 `request_id`。审批仅接受真实网页登录会话，scope 为 **`app.device.authorize`**，context 仅含服务返回的 64 位小写十六进制 `request_id`。
- 网站按该操作申请安全验证 proof，应用按独立会话继续后续业务。应用发钥还需遵守 3.2 的验证策略。

### 3.2 幂等获取应用推理密钥与精确验证

```http
POST /api/app/token/ensure
Content-Type: application/json

{"device_id":"<稳定设备ID>","name":"Maple_Code / Pixel 9","group":"auto"}
```

请求体最多 4096 字节；`device_id` 非空、最多 128 字节；`name` trim 后非空、最多 50 UTF-8 字节；`group` 为非空有效 UTF-8、最多 64 个 Unicode 字符，且属于当前账户可选分组。此中文长度规则已随 2026-12-11 生产提交 `ee1d105fa362` 上线。成功响应字段在 `data` **平铺**：

```json
{
  "success": true,
  "message": "",
  "data": {
    "id": 42,
    "name": "Maple_Code / Pixel 9",
    "group": "auto",
    "status": 1,
    "key": "sk-<推理密钥>",
    "created": false
  }
}
```

- 绑定键为可信站点租户、用户、`device_id` 摘要与分组；仅管理该接口创建的应用绑定。相同绑定返回同一实际 key，`created=false`；改名后返回当前真实名称。
- 停用、过期、额度耗尽和数量上限分别为 `token_disabled/token_expired/insufficient_quota/token_limit_reached`，均不重建。失败响应省略 `key`。
- 仅用户主动同步或切组收到 HTTP 409、`token_deleted` 或 `token_credential_changed` 且 `data.recovery_id` 为 64 位小写十六进制字符串，才对原 `device_id/name/group` 追加顶层 `recovery_id`。新请求体由 `prepare-create` 和带 proof 的 `ensure` 逐字节复用。现有验证页说明重建用途，用户完成验证即确认。取消、切组、退出、`token_recovery_stale` 后丢弃内存中的恢复请求，不自动重复创建。缺少恢复标识的旧响应只提示原因。
- key 保证以 `sk-` 开头。首次签发与后续获取均遵守当前发钥验证偏好。
- 缺少精确 proof 时为 `SECURITY_PROOF_REQUIRED`，响应头 `X-Security-Prepare: /api/token/prepare-create`。客户端保存这一次 ensure 的完整序列化字符串，准备与重试复用相同字节。

精确验证顺序：

1. `POST /api/token/prepare-create`，请求体为上述同一 ensure JSON；返回 `data.state` 与 `data.operation`。
2. `GET /api/verify/methods?scope=token.create`，读取实际可用方法及密码加密开关。
3. 使用所选可用因子完成对应验证，scope/context 原样取 prepare 回执。
4. `POST /api/app/token/ensure`，重放同一请求体并携带 `X-Security-Proof: <proof_token>`。

Prepare 返回示例：

```json
{
  "state": {
    "mode": "on",
    "version": 1,
    "factors": {"password":true,"two_fa":false,"passkey":false,"two_fa_locked":false},
    "required": true,
    "configurable": true
  },
  "operation": {
    "scope": "token.create",
    "context": {
      "action": "create",
      "digest": "<原始请求体SHA256，64位小写十六进制>",
      "preference_version": 1,
      "token_ids": [],
      "credential_versions": []
    }
  }
}
```

方法响应为 `data={scope,methods:[{method,available,reason?}],oauth_providers,password_encryption_enabled}`。`token.create` 当前方法为 `password/2fa/passkey` 中账户实际可用项。密码和 2FA 请求如下：

```http
POST /api/verify
Content-Type: application/json

{"method":"password","scope":"token.create","context":<prepare.operation.context>,"password_encrypted":"<加密封装>","encryption_key_id":"<kid>"}
```

加密关闭时使用 `password` 字段；2FA 使用 `method:"2fa"` 与 `code`，其余 scope/context 相同。成功 `data={proof_token,expires_at,method,scope}`。Passkey 走已有 `/api/user/passkey/verify/begin` 与 `/finish` 断言流程。

- Proof 绑定账户、当前会话、操作内容与偏好版本，单次消费；重复发送已消费 proof 返回失败。状态变化时重新 prepare。
- `mode` 为 `auto/on/off`。auto 下账户有 2FA 或 Passkey 时要求验证；仅密码时可以不要求额外验证。以返回的 `required` 为准。
- `session` 和 OAuth 不属于 `token.create` 可用因子。设备登录时间及 login_method 也不替代精确 proof。

#### 3.2.1 系统浏览器发钥验证

客户端已按以下合同接线；服务端代码已完成，正式部署状态与客户端实际验收分别记录在 4.3。密码、2FA 直接验证保持可用；纯 Passkey 账户使用系统浏览器完成验证。

| 方法与路径 | 请求与响应 |
| --- | --- |
| `POST /api/app/token/proof/start` | 请求 `{operation:<prepare.operation>}`；成功 `data={request_id,verification_uri,poll_uri,expires_at,interval}`。 |
| `POST /api/app/token/proof/poll` | 请求 `{request_id}`；成功 `data={proof_token,expires_at,method,scope:"token.create"}`。 |
| `POST /api/app/token/proof/cancel` | 请求 `{request_id}`；取消原应用会话发起且尚未领取的申请。 |

- 全部应用请求使用原登录会话；浏览器地址只包含申请标识，不携带 JWT、proof 或推理密钥。
- `request_id` 为 43 位 Base64URL 字符；`verification_uri` 为固定账户 HTTPS origin 的 `/app-token-proof?request_id=…`；`poll_uri` 必须为 `/api/app/token/proof/poll`。初始有效期 600 秒，按实际返回的 Unix 秒截止时间与 interval（至少 5 秒）轮询。
- 等待或终止回执为 HTTP 200 / `success:false`，读取 `data.error`：`authorization_pending/slow_down/access_denied/expired_token/cancelled`。`slow_down` 的间隔至少增加 5 秒。
- 浏览器必须显示当前同账户身份并明确审批，验证 scope 为 `app.token.create.approve`；该验证与设备登录审批均不直接交给 ensure。应用只消费最终领取的 `token.create` proof。
- 申请绑定租户、用户、原应用会话、完整 prepare operation 与偏好版本。换账户、换分组、重新接入、退出及取消均隔离旧轮次回执；浏览器等待不占用账户锁。
- 成功领取只进行一次；丢失成功回执时重新发起明确审批，不重复领取。proof 有效期不超过原浏览器验证期限与普通 proof 的 60 秒期限。
- 最终 ensure 复用最初保存的原始 JSON 字节和 `X-Security-Proof`，不重新序列化、不改变 device/name/group；明文 proof 只在当前内存流程使用。

### 3.3 分组模型与定价元数据

```http
GET /api/app/models?group=auto
```

返回 `data` 模型数组，包含实际 `id/display_name`、可得 `vendor`、`pricing`、`group_ratios/request_group_ratios`。只列当前账户、可信站点和可选分组实际可达的启用模型。

- 无真实结构化来源的 `context_window/max_output_tokens/vision/tool_call` 等能力字段省略；省略表示未知。
- `pricing` 保留实际计费来源及其可达分组；有分组表达式但无全局倍率的模型仍可返回。
- 静态 `input/output` 为应用分组倍率之前的 **USD/百万 tokens**，需应用当前 `group_ratio`。`unit` 为 `1M tokens`。
- auto、表达式、variant 或可变按次规则标记 `dynamic:true`，省略误导的统一 `input/output/group_ratio`。表达式保留实际配置，客户端按真实计费方式展示。

#### 3.3.1 对话内生图与高级生图连接

- 登录与恢复 Maple_AI 会话后，若没有用户主动保存的生图设置或独立凭据，自动读取可用分组中名称或展示名含“生图”的渠道目录，只在实际返回的启用图片模型中按数字版本选新版本。同版本优先较低倍率的渠道；不从普通聊天渠道猜测或补入模型，不更改聊天渠道、Key 和默认模型。自动配置单独记录来源，后续登录仍可更新；一旦用户保存或关闭生图，切换为用户配置，不再自动覆盖。
- 自动接入沿用现有账户、设备与分组绑定的推理密钥流程，凭据仍走生图配置的加密、原子保存。保存锁内再次检查本地配置；手动关闭、保存过默认值、自定义生图服务或请求期间刚保存的设置都优先。退出登录、切换身份和超时取消旧自动任务。需要额外验证时保留现有手动接入入口，不自行弹出验证页面或生成图片。未新增后端接口。
- Maple_AI DeepSeek 对话中的网页搜索与 Fetch，未保存过网页工具配置时按本轮模型快照复用 Maple_AI 的推理地址和 Key；保存过内置或自定义后尊重原选择。用户接受默认配置后，通过服务商 ID 保留关联，不把 Maple_AI Key 发往 DeepSeek 官方地址，也不更改语音的 DeepSeek 凭据回退规则。

- 主入口使用现有对话顶部的模型与分组选择器。普通模型目录保留聊天与图片输出模型；选择生图分组沿用 3.2 节的 `token/ensure`、`prepare-create` 和精确 proof 流程，更新现有 Provider，设备标识保持原值，无新增后端字段。标题、子代理等辅助聊天用途排除图片模型。
- 账户目录的图片端点事实位于每项 `pricing.supported_endpoint_types`（也兼容顶层同名字段）；顶层 `output_modalities` 缺失或为空时，仅明确的 `image-generation` 映射为图片输出。普通 `openai` 不代表图片输出，非空显式模态保持原值，未知输出在本地数据库往返后仍保持未知。
- 选择图片模型后，运行配置冻结该 Provider 的模型、地址、推理密钥和自定义请求头，直接调用现有生图客户端，不经过聊天模型规划，不要求先在生图设置页启用或单独配置。切回聊天模型恢复原聊天链路；生图结果不触发额外标题生成请求。
- 高级生图设置仍可通过同一个账户会话调用 `GET /api/app/models?group=<所选分组>`，单独投影图片输出模型。该可选连接仅在内存中用 `MapleInferencePurpose.IMAGE` 区分验证落点，验证成功后写入现有加密生图凭据与 OpenAI 兼容生图配置；不覆盖主选择器的 Provider、默认模型和账户分组，也不是对话内生图的前置条件。
- 生图模型与 Key 的 URL 使用同一配置快照；保存失败回滚，运行时读取与保存互斥，避免并发时把一个来源的 Key 发送到另一个来源。
- 生成走 `POST /v1/images/generations`，改图走 `POST /v1/images/edits`。结果由现有 `ImageGenClient` 解析并交给本地生成图片存储和聊天卡片，不把图片内容作为模型目录或账户会话保存。

### 3.4 日期范围用量汇总

```http
GET /api/app/usage/summary?start=2026-12-01&end=2026-12-07&tz=Asia/Shanghai&group_by=day
```

- `start/end` 为包含两端的本地日历日期，格式 `YYYY-MM-DD`；`tz` 使用 IANA 时区，默认 UTC；`group_by` 为 `day/model`。
- 结束日下一天作为排他上界，按日历增量计算，包含夏令时语义。日期范围受日志最大范围设置约束。
- 仅汇总当前用户及可信站点的真实消费日志。成功 `data={quota,requests,prompt_tokens,completion_tokens,buckets:[{key,quota,requests,prompt_tokens,completion_tokens}]}`。

### 3.5 可选网站发布后台

已提供公开 `GET /api/app/release` 与 `GET /api/app/release/manifest.json`。`platform=android`，`channel` 或兼容参数 `track` 取 `stable/beta`；同传且不同值时返回参数错误。

- release 接口返回 `data={latest,min_supported_version_code,force_update}`；只有明确传入的正 `version_code` 小于最低版本时 `force_update=true`。
- manifest 接口返回与 4.1 相同的最小更新 JSON。
- 空配置、关闭或撤回为 HTTP 503 / `release_not_configured`。该配置与注册、登录、分享、同步互相独立。
- 当前 Maple_Code 更新地址使用 GitHub Releases；网站后台保持可选，不作为客户端上线前置。

### 3.6 机器可读的失败码

| 场景 | 实际代码 |
| --- | --- |
| 登录与会话 | `AUTH_INVALID_CREDENTIALS/AUTH_TOKEN_EXPIRED/AUTH_SESSION_REVOKED/AUTH_UNAUTHORIZED/AUTH_SESSION_REQUIRED` |
| Cookie 来源与刷新竞争 | `AUTH_ORIGIN_FORBIDDEN/AUTH_SESSION_MISMATCH/AUTH_REFRESH_RACE` |
| 登录挑战与因子错误 | `AUTH_VERIFICATION_REQUIRED/AUTH_FLOW_INVALID/SECURITY_VERIFICATION_FAILED/TWOFA_CODE_INVALID/SECURITY_VERIFICATION_LOCKED` |
| 精确操作验证 | `SECURITY_PROOF_REQUIRED/SECURITY_PROOF_INVALID/SECURITY_PROOF_SCOPE_MISMATCH/SECURITY_PROOF_METHOD_MISMATCH/SECURITY_METHOD_UNAVAILABLE/SECURITY_CONTEXT_INVALID` |
| 发钥状态冲突 | `TOKEN_CREATE_VERIFICATION_CONFLICT/TOKEN_CREATE_VERIFICATION_UNAVAILABLE/token_disabled/token_expired/insufficient_quota/token_credential_changed` |
| 人机验证与限流 | `HUMAN_CHECK_REQUIRED/HUMAN_CHECK_FAILED/HUMAN_CHECK_UNAVAILABLE/RATE_LIMITED` |
| 分享 | `invalid_request/request_too_large/share_limit_reached/share_count_limit/share_unavailable/app_content_failed` |
| 同步 | `sync_invalid_request/sync_forbidden/sync_not_enabled/sync_item_too_large/sync_quota_exceeded/sync_conflict/sync_cursor_expired/sync_unavailable` |
| 支付 | `payment_request_failed/payment_creation_unresolved/payment_view_unavailable` |

大写、下划线和具体含义按实际合同保留；客户端做语义映射。HTTP 状态、`success` 和挑战字段共同参与成功判断。

### 3.7 会话分享链接

```http
POST /api/app/share
Content-Type: application/json

{"title":"示例对话","format":"maple_chat_v1","messages":[{"role":"user","content":"你好","created_at":1796688000}],"expires_in":604800}
```

成功 `data={id,url,expires_at}`；另有：

| 方法与路径 | 行为 |
| --- | --- |
| `GET /api/app/share` | 当前用户分享摘要数组，字段为 `id/title/url/created_at/expires_at/views`，不含正文。 |
| `DELETE /api/app/share/{id}` | 撤回所属分享并清除正文；提交成功后链接失效。 |
| `GET /s/{id}` | 当前可信站点的公开只读网页。 |

- 需要真实登录会话，按用户和可信站点隔离。
- 完整创建 JSON 最多 **1 MiB**；顶层仅接收 `title/format/messages/expires_in`。
- `format` 必须为 `maple_chat_v1`；标题非空、最多 **200 Unicode 字符**；消息数量 **1–2000**，仅允许非空 UTF-8 `user/assistant` 文本。`created_at` 可省略或为非负 Unix 秒。
- `expires_in` 仅接受 **0、86400、604800、2592000**。每用户最多 **100** 条未撤回记录（包含已过期）；每分钟最多创建 **10** 条，撤回不清除频率计数。
- 标识包含 192 位随机数。过期、撤回、错站点或不存在时不返回正文。
- URL 基于配置的可信站点生成，异常配置时可能返回 `/s/{id}` 相对路径；客户端以固定可信账户地址解析。
- 页面进行文本转义，使用 no-store/noindex/no-referrer 与 CSP 等响应头，不加载第三方资源。

### 3.8 加密云同步

接口已提供；数据在客户端加密，服务端存储密文并维护配额、修订和分页。

| 方法与路径 | 请求与返回 `data` |
| --- | --- |
| `GET /api/app/sync/state` | `{enabled,quota_bytes,used_bytes,key_check}`。 |
| `PUT /api/app/sync/key-check` | 请求 **`{key_check:"<标准Base64密文>"}`**，成功返回完整同步状态。 |
| `GET /api/app/sync/items?kind=conversation&since=<cursor>&limit=200` | `{items:[{kind,id,rev,deleted,updated_at,size,blob}],cursor,has_more}`。 |
| `PUT /api/app/sync/items/{kind}/{id}` | 请求 `{base_rev,blob,deleted}`，其中 `base_rev` 必填；成功返回完整条目 `{kind,id,rev,deleted,updated_at,size,blob}`。 |
| `DELETE /api/app/sync` | 事务清空 items、校验块及已用配额，禁用同步，返回已清状态。 |

- 全部接口要求真实登录会话，按用户及可信站点隔离。客户端同步密钥、游标、修订和任务必须绑定对应账户；账户切换后旧任务的回执不得应用到新账户。
- 首次启用上传 key-check；相同值重复设置幂等，已有不同值为 HTTP 409 / `sync_conflict`。更换前先 clear。
- 单条及 key-check 上限为 **4,194,304 解码后密文字节（4 MiB）**；每用户与站点配额 **8,388,608 字节（8 MiB）**，包含 key-check 和现存条目。墓碑 payload 为 0。历史超额数据保留，允许删除、等量替换与减量替换，仅限制净增长。
- 密文必须为严格标准带 padding Base64，无空白。PUT 请求读取限额为 `Base64.EncodedLen(4194304) + 1024 = 5593432` 字节，容纳 Base64 膨胀及 JSON。
- **所有同步响应读取限额为 8,388,608 字节（8 MiB）**。状态与冲突同样可能携带完整 4 MiB 密文的 Base64 表达。
- `kind` 可省略以查询全部；支持 `settings/provider/character/memory/conversation/scheduled_task`。`limit` 默认 200，范围 1–200；受响应字节限额影响，返回数量可小于 limit，按 `has_more/cursor` 继续。
- `id` 为 1–128 个 ASCII 字母、数字或 `._:-`，大小写敏感，不同 kind 相互独立。
- `base_rev` 必填，新记录为 0；修改或墓碑使用当前真实 rev。冲突为 HTTP 409 / `sync_conflict`，`data` 返回完整当前项（含 blob）；客户端完成实际合并后再提交新 base_rev。
- `deleted:true` 要求 `blob:""`；服务保留 rev/deleted/size=0/blob 为空的墓碑。
- Cursor 为不透明值，绑定用户、站点、kind 与 clear generation。分页保持 kind；过期返回 HTTP 409 / `sync_cursor_expired`、`data:{reset_required:true}`，从空 cursor 重读。
- DELETE 仅在事务提交后返回成功；旧 cursor 失效，空 cursor 可立即读清空状态。重新设置 key-check 后才能写入。
- Argon2id 派生及 AES-256-GCM 加密由客户端完成；是否把模型服务商密钥放入密文由同步选项决定，附件与图片不在本合同同步范围内。

2026-12-09 客户端同步修正：

- `key_check` 的外层为标准带 padding Base64，解码后是 UTF-8 的版本化 Argon2id 参数与 AES-GCM 校验块 JSON。口令和派生密钥不上传；读取兼容早期直接 JSON 的本地格式。此前客户端直接发送 JSON 字符串，未满足服务端的 Base64 校验，造成 `sync_invalid_request`。
- 列表续页发送 `since=<cursor>`；响应字段仍叫 `cursor`。不再把响应字段名直接用作查询参数。
- 新上传的条目先用 zlib level 9 压缩，再 AES-GCM 加密；压缩后更大时保留旧 JSON 明文格式。压缩封装以字节 `4d 53 59 4e 43 02` 开头，随后为完整 zlib 流，标记与压缩内容一同受 AES-GCM 认证。读取兼容旧未压缩条目；解压后单条限 16 MiB，现有单条密文 4 MiB 与响应 8 MiB 限额保持。
- 客户端总存储预算为 `min(云端配额, 8,388,608)` 字节，按实际密文字节而非 Base64 长度计算，包含校验块。每轮开始重读真实云端用量，成功写入后更新用量；旧基线首次补读条目大小。历史超过 8 MiB 的内容保留，并允许等量替换或压缩缩减。服务端权威配额已同步调整，部署回执见 4.4；客户端设备同步验收单独记录。

## 4. 发布、验收与集中需求

### 4.1 GitHub Releases 自动更新

当前正式清单地址为 `https://github.com/FengQiuFQ/Maple_Code/releases/latest/download/update.json`。打标签工作流根据签名 APK 生成清单并上传 Release 草稿；发布草稿后生效，流程见 `.github/RELEASING.md`。

最小清单为 UTF-8 JSON，不含 success/data 外壳：

```json
{"version":"1.0.1","url":"https://<发布站点>/MapleCode-v1.0.1.apk","notes":"更新说明","size":52428800,"sha256":"<64位十六进制摘要>"}
```

`version/url` 必填，文件 size/hash、APK 签名和安装结果按真实清单与系统结果校验。发布工作流、仓库可见性及 Release 是否公开可读，在最终客户端验收中分别记录。

### 4.2 稳定网页入口

| 用途 | 路径 |
| --- | --- |
| 模型定价 | `/pricing` |
| 接入指引（需登录） | `/connect` |
| 控制台 | `/dashboard` |
| 钱包与充值 | `/wallet` |
| 关于与支持 | `/about` |
| 设备授权 | `/device` |
| 支付返回 | `/app/payment-done` |

页面地址基于当前可信账户站点构造，应用品牌和地址仍取统一配置。

### 4.3 客户端接线与验收记录

2026-12-08 客户端复核记录，区分源码回归、服务端验证与真实设备操作：

| 范围 | 实际结果 |
| --- | --- |
| Kotlin / APK | JDK 25、SDK 37.2、Gradle Wrapper 下，`compileDebugKotlin` 与 `assembleDebug` 已通过，生成 Debug APK。未执行签名发布或安装升级。 |
| Lint | `lintDebug` 已通过。修正 47 处配置感知资源读取与 1 处源码内 BOM 字符表达，不增加抑制或基线，不调整页面几何。 |
| Windows 定向回归 | `focused-final-04`：265 项，264 通过、0 失败、1 项按默认配置跳过。覆盖账户、设备登录、浏览器 proof、支付、分享同步、安装状态、取消、MCP、本地聊天接口、配置导入、模型目录、无障碍、主题与会话状态。跳过项为需显式输出目录的截图测试，另行执行。另一次 Runtime、恢复、会话及 UI 宿主定向共 167 项全部通过，包含新增的 3 项真实 Messenger 无响应取消回归；各轮覆盖有重叠，不累加为独立测试总数。 |
| Linux 全量 | 基线提交 `bf09268`，Actions `47991462077`：2550 项，2548 通过、0 失败、2 项按配置跳过；Kotlin、Lint 与 Debug APK 通过。已下载并汇总测试 XML。三阶段恢复取消回归使用真实绑定、解绑与 Messenger；标题回归等待数据库选择事务提交，保留原功能断言与期限。原生账户与手机操控补充改动在此基线之后，按新提交单独验收。CI 与本地统一两个工作线程、Kotlin 进程内编译。 |
| 设备登录 / GitHub | code 申请及真实 pending 响应已核对。正式站 GitHub OAuth 凭据已配置启用，独立读取 `/api/status` 确认 `github_oauth=true` 及公开 Client ID 已配置；私密值未写入仓库或构建产物。GitHub 入口使用应用内 OAuth 页及带线性图标的全宽按钮，账户页已移除设备登录与其他登录方式入口；客户端真实 GitHub 往返仍待设备验收。 |
| token.create | 密码、2FA、纯 Passkey 浏览器桥接具有协议回归，验证原始 ensure 请求字节、会话与 proof 绑定。服务端已回传合入、部署及独立真实链路验证；本应用的真实浏览器和认证器往返尚未执行。 |
| 分享 / 同步 | 真实会话传输、续期、分享标题与地址、同步分页、冲突、墓碑、首次恢复及账户隔离已接线并通过协议回归。客户端同步内容仍限模型服务商和长期记忆；未执行真实账户分享与多端同步业务验收。 |
| 支付 | 固定支付返回地址、失败优先级、已创建订单保留、原单精确核对及重复点击防重下单已通过回归；核对结果展示沿用既有结果卡。未执行实际扣款与到账验收；未决订单仍为页面 Store 生命周期，未新增进程级持久化。 |
| 安装 / Runtime | 安装后实际探测、真实阶段、失败与取消隔离，以及 Root / Shizuku 命令取消具有回归。恢复流程在真实 Messenger 查询未回复时的取消完成断言已先失败、后通过；三处查询增加可中断等待，并分别覆盖首次 completed、active、terminal completed 阶段，验证取消后不继续查询。此修复不等同证明 Linux 共享测试状态超时的唯一根因。未在真实 Android Linux、Root 或 Shizuku 环境执行安装与操控。 |
| 界面 | 本轮独立截图任务已生成 28 张明暗截图：原有 11 个页面、原生登录与注册、注册滚动到底的实际折叠标题。两份失败文件均为空，完整视觉复核未发现明确裁切、错位或重叠。截图使用 SDK 36 的软件画布与 MIUIX 自身回退；硬件毛玻璃、阴影、键盘及真机触控尚未验收。 |

本地日志与脱敏报告位于忽略目录 `work/verification/`；Linux 全量报告由 PR Check 上传，保留 7 天。APK 默认输出为 `app/build/outputs/apk/debug/MapleCode-v1.0.0-debug.apk`。源码复核已修正设备登录、浏览器验证和支付反馈问题，未重设计现有 MIUIX 页面或改变按钮尺寸与间距。

测试账户的口令、种子、Cookie、JWT、推理密钥和兑换码保存在仓库外的受控凭据记录；本文件只记录脱敏结果。每项真实账户业务验收按实际执行记录，不由服务端测试或部署状态推导客户端通过。

### 4.4 可选能力与新增需求

以下为尚未交付或需产品选择后明确的可选能力，集中沟通：

1. **固定依赖镜像**：可托管客户端固定版本的 Debian rootfs、uv、jadx、Apktool、smali/baksmali。需确认 HTTPS 地址规则、版本清单、实际文件大小与 SHA-256；Range 能力可另行约定。当前沿已有下载来源与校验，未声明 Maple_AI 镜像已上线。
2. **企业 SSO 内嵌导航**：当前没有统一多域允许清单。若继续提供内嵌 OAuth 网页，需明确公开配置字段、精确允许域及跳转合同；系统浏览器设备登录已有合同。
3. **浏览器发钥验证**：3.2.1 的合同与客户端实现已完成；服务端已回传合入、部署及独立真实验证结果，应用浏览器往返仍待执行。现有设备审批仍只签发独立登录会话。
4. **GitHub 登录**：正式 OAuth App 凭据已配置并启用，回调为 `https://mapleai.dev/oauth/github`。入口使用应用内 OAuth，沿用 `/api/oauth/state` 与原生账户请求交换授权码；回调固定为账户 HTTPS 来源、443 端口、精确路径与本轮唯一 state/code，不使用 `server_address` 扩展信任范围。网站设备登录提示 `provider=github` 仅保留在设备登录协议记录中，不作为客户端身份或审批证据。私密凭据保存在仓库外，未写入源码、文档或构建产物。
5. **云同步配额 8 MiB（已部署）**：账户/站点总密文配额为 8 MiB，含 `key_check`；新旧账户一致返回该配额。保留已存内容，历史超额时允许删除、等量替换与减量替换，仅限制净增长。维持单条 4 MiB、响应 8 MiB、标准 Base64 与 `since` 游标合同。客户端已实施本地预算和压缩。2026-12-09 服务端 PR #67 合并并发布 `20261209T174419Z-7037e2b3edf7`，提交 `7037e2b3edf734f24b35307314197cf049bd3368`；真实会话请求 `/api/app/sync/state` 返回 `quota_bytes=8388608`，三数据库回归与迁移通过，旧数据指纹一致。此回执不代替客户端设备同步验收。
6. **分组展示名与中文标识（2026-12-11）**：`GET /api/user/self/groups` 的对象键作为请求及密钥绑定的稳定标识，`label` 作为展示名；缺省或空白时展示对象键。客户端静默刷新成功后替换并保存新列表，失败保留旧值；改展示名不切换 Key，实际切换分组时按新标识 ensure 并验证返回密钥的 `group`。已复现合法企业分组标识为 78 UTF-8 字节，被 ensure 的旧 64 字节限制拒绝。服务端已随生产提交 `ee1d105fa362` 将其对齐为有效 UTF-8、最多 64 个 Unicode 字符，并回报真实中文分组建 Key、同设备重复复用与切组线上检查均通过；两枚测试 Key 已撤销。客户端读取新 Key 与目录失败时保留已有连接。

客户端验收（2026-12-11）：已覆盖展示名解析与存储兼容、静默刷新与并发选择、实际切组替换 Key、读取失败保留连接，以及旧版本所选分组与实际连接不一致的启动恢复；账户与面板 239 项定向回归全部通过，`compileDebugKotlin`、`lintDebug` 和优化 Release 3.0.0 构建通过。正式签名与现装证书兼容包均已验签，非签名 APK 内容一致。本轮最新源码再次增量编译并确认 Release 产物一致后，已保留数据覆盖安装到 V2505A，启动成功，设备 APK SHA-256 与本地安装包一致；此处不代替账户切组的真机操作验收。服务端中文长度修复已收到生产提交 `ee1d105fa362` 的正式回执。

后续新增需求追加在本节，注明触发场景、现有接口的实际缺口及期望请求/返回；分享、同步和 GitHub 更新不再列为等待后端新增接口的项目。

### 4.5 原生账户与应用内人机验证

设置第一项为 Maple_AI 账户；服务商列表保留固定 Maple_AI 内置入口，两处都进入同一账户页。注册、登录、邮箱码与两步验证码由原生 MIUIX 表单处理，密码和账户会话不传给网页。登录成功沿用既有本机密钥与模型目录接入流程。

提交登录、注册、发送邮箱码或申请 OAuth state 前读取最新公开配置；需要验证时打开以下固定来源专页，只承载所选验证组件。OAuth state 使用 login scope，授权码交换不再携带这份已消费凭证：

```text
GET https://mapleai.dev/app/human-check?scope=login|register|email&nonce=<32 字节 base64url，无填充，共 43 字符>
```

服务端 `/api/status` 返回所选验证配置：Turnstile 优先于 Cap，同时保存两个开关不代表叠加两轮挑战。专页只读取公开配置，不加载账户资料、登录会话或应用推理密钥。Android 使用 `WebViewCompat.addWebMessageListener`，对象名 `MapleHumanVerification`，允许来源精确为账户 HTTPS 来源，只接收主框架消息。

验证成功的消息格式：

```json
{
  "type": "maple.human.verified",
  "version": 1,
  "nonce": "<本次 nonce>",
  "scope": "login",
  "turnstile_token": "<所选组件 token，未启用时为空>",
  "cap_token": "<所选组件 token，未启用时为空>"
}
```

过期消息使用 `type=maple.human.expired`，保留 `version/nonce/scope` 与两个空 token 字段；失败消息使用 `type=maple.human.error` 并附 `code`，两个 token 同样为空，不携带旧凭证。客户端兼容不含 token 字段的最少形式，拒绝仅出现一个 token 字段或任何非空失败 token。客户端检查来源、主框架、版本、nonce、scope、消息大小与本地 120 秒期限；token 每个最多 8192 个可打印 ASCII 字符，消息最多 32768 UTF-8 字节。

凭证仅在内存中单次消费，通过 `X-Turnstile-Token` 或 `X-Cap-Token` 交给现有登录、注册、邮箱码或 OAuth state 接口；不进入 URL、日志或持久状态。取消、修改字段、切换标签、离开页面与身份变化会结束等待。验证重试重新读取配置并生成新 nonce；已经发出的账户 POST 不自动重放。

本次已集中提交后端配合项：专页与消息合同、Turnstile header/query 冲突处理、GitHub state/code 的无浏览器 Cookie 交换、原生 Passkey 的 RP、证书 origin 与 assetlinks 合同。专页和后端的测试、发布及真实往返结果各自记录；原生 Passkey 需要账户服务接受精确 Android 签名来源并提供对应域名关联，当前客户端尚未接入此能力。

2026-12-08 07:05 UTC 独立读取正式站：`/app/human-check` 返回 HTTP 200、`no-store`、专用验证 CSP 和独立 `human-check` 脚本入口；桌面应用内浏览器实际显示缺少原生桥接时的应用内打开提示，未加载普通账户网站外壳。`/api/status` 确认 GitHub OAuth 与 Turnstile 已启用。此项只证明专页已上线并可加载，未执行真实 Android 验证凭证消费或 GitHub 往返。

本轮最终源码定向回归 `native-auth-final06`：242 项全部通过，覆盖账户传输、原生验证 Store、内置服务商入口、手机技能及暂停状态投影；其中 5 项手机草稿测试包含真实文件写入失败与管理页反馈。`compileDebugKotlin`、`lintDebug` 和 `assembleDebug` 均已通过；新提交的 Linux 全量检查结果以 PR 的实际 Actions 报告记录。

### 4.6 一次性 Android 硬件证明与后台验证

2026-12-08 与 Maple_AI 冻结 v1 合同。公开配置新增 `android_attestation_enabled`，缺省为 `false`。开启后，每个登录、注册、发送邮箱码、申请 OAuth state 动作各获取一份新证明；OAuth state 使用 `login` scope。不开启长期设备登记、设备指纹、生物识别或多轮验证。

```http
POST /api/app/attestation/challenge
Content-Type: application/json

{"version":1,"scope":"login","client_nonce":"<32 字节规范 base64url，无填充>"}
```

成功 `data={version:1,challenge_id,scope,client_nonce,challenge,expires_at}`。`challenge` 是服务端随机 32 字节的规范 base64url 文本；`expires_at` 为 Unix 秒，挑战有效期 60 秒。客户端核对版本、scope、client_nonce、编码与有效期，使用解码后的原始 challenge 调用 Android Keystore `setAttestationChallenge`。

每轮生成一把临时 P-256 签名密钥，仅接受 TEE 或 StrongBox 的 `KeyInfo.securityLevel`。无用户认证弹窗；在独立硬件工作线程完成后删除本轮 alias。使用 `SHA256withECDSA` 签名以下 UTF-8 文本，各行用 LF 分隔，最后一行无尾换行：

```text
maple-code-attestation-v1
<challenge_id>
<scope>
<client_nonce>
<challenge-base64url-text>
```

```http
POST /api/app/attestation/verify
Content-Type: application/json

{"version":1,"challenge_id":"...","scope":"login","client_nonce":"...","certificate_chain":["<leaf-first DER 标准 Base64>"],"signature":"<ECDSA DER 标准 Base64>"}
```

成功 `data={version:1,scope,client_nonce,token,expires_at}`。服务端负责证书链、硬件级别、持钥签名、随机挑战、包名与应用签名校验，以及信任根轮换、吊销与限流。Root 或未锁 bootloader 不直接作为假设备结论，不叠加厂商与补丁版本门槛。证明只表示本轮硬件证据通过，不表示用户身份或真人操作。

`challenge_id`、`client_nonce`、`challenge` 与 `token` 都是 32 字节的规范无填充 base64url，共 43 字符。证书和签名使用规范标准 Base64；链长 2..8，单张 DER 最多 8192 字节，签名 DER 最多 80 字节。challenge 请求最多 1 KiB，verify 请求最多 64 KiB；客户端发送前检查证据大小与编码。首个 verify 尝试即消费 challenge，包括证据校验失败，不重发原挑战。

challenge／verify 各独立限流 10 次／分钟／IP，IPv6 按 /64。失败为 HTTP 400 `ATTESTATION_FAILED`、HTTP 503 `ATTESTATION_UNAVAILABLE` 或 HTTP 429 `ATTESTATION_RATE_LIMITED`（带 `Retry-After`）；限流存储异常为 HTTP 503 `HUMAN_CHECK_UNAVAILABLE`。最终账户 gate 仍使用 HTTP 200 的失败 envelope，返回 `HUMAN_CHECK_FAILED` 或 `HUMAN_CHECK_UNAVAILABLE`，`verifier=android_attestation`。客户端在本轮 TEE 失败时进入组件验证，不把失败转换成账户成功。

`token` 是有效期 60 秒、原子单次消费的不透明凭证，仅通过 `X-Maple-Attestation` 发送给本轮最终账户请求；与 Turnstile、Cap、external token 互斥。不发送客户端自报 debug 或设备属性。证明请求使用独立账户 API 实例，不携带已有账户会话。证书、签名和 proof 不写日志或持久状态。

客户端整个 TEE 交换预算为 4 秒。硬件不支持、超时或服务端拒绝，转入已有验证组件；没有配置可用组件时结束本次动作并展示重试原因，不提交空验证。取消或修改表单后丢弃迟到结果，不自动重放已经提交的账户动作。

CF 专页沿用 4.5 的 v1 协议，增加可选 `presentation=background`。成功、过期与失败消息格式不变，新增唯一非终态消息：

```json
{"type":"maple.human.interaction","version":1,"nonce":"<本轮 nonce>","scope":"login"}
```

该消息必须来自组件真实的 `before-interactive` 回调；客户端执行与终态消息相同的来源、主框架、版本、nonce、scope、期限和字段检查。后台保留非零 WebView 视口，只有要求交互或发生错误时显示原生验证面板。后台到面板交换宿主但保留同一 WebView、DOM 和 nonce，不重新加载挑战。重试才生成新请求；取消、过期与旧请求的消息不提交账户动作。

后台 presentation 仅用于公开 TEE 开关已启用的服务配置；缺少新开关的旧配置保留前台验证，以兼容没有 interaction 消息的旧专页。

本节首先记录已冻结合同，不作为新后端已部署或真机已通过的声明；实际编译、协议回归、生产开关与 Android 设备结果在验收后分别补录。

2026-12-08 客户端独立设备检查：V2505A／Android 17 保留数据覆盖安装 Debug 成功。生产 signer 本地生成硬件材料，链长 5、耗时 149 ms；真实 WebView 的后台视口为 1260×720，转入交互宿主后保持同尺寸、同实例和同一 DOM。该视口检查使用本地合成 HTML，不代表 CF 挑战通过；硬件材料尚未据此宣称生产验链或账户登录通过。

生产发布 `20261208T132838Z-a98347a5dd19`（revision `a98347a5dd19513bc50024fe29e323b776c6af63`）后，客户端独立读取公开开关为 true。首次真机三 scope 交换全部取得真实服务端 proof，login／register／email 分别为 1032／1860／2370 ms。覆盖安装修正版后复测分别为 831／1699／2286 ms，并将本轮 login proof 交给真实 GitHub OAuth state 接口：首次成功，原 proof 重放被业务 gate 拒绝。

单独的 CF 回退设备检查主动令测试注入的硬件 verifier 返回空，随后完全使用生产 Store、原生验证宿主、正式 CF 专页与真实账户请求。收到真实 Turnstile token，OAuth state 接口消费成功，`interaction_shown=false`，该轮后台完成。强制回退仅存在于独立测试 APK，未改变生产判断。以上测试没有执行账户登录、注册、发送邮箱码或支付；“取得并消费 proof”和“账户登录成功”分别记录。

### 4.7 注册数字验证码、签到验证与原生充值

注册发码仍为 `GET /api/verification?email=`，新邮件采用密码学随机的六位 ASCII 数字字符串，保留前导零。有效期、限流和单次消费沿用账户规则；密码重置、邀请码与两步验证的格式不变。原生表单仅在真实发码成功后提示收件地址及检查垃圾箱，输入和粘贴均校验六位数字。

签到使用独立的 `checkin` scope，纳入 4.5、4.6 的验证页、challenge、verify 与最终 `POST /api/user/checkin` gate。账户会话仍必需。每次点击取得本轮凭证后提交；与登录共用 TEE 优先、组件回退的实现，不复用 login proof，不自动重放签到。验证错误按 `HUMAN_CHECK_REQUIRED/FAILED/UNAVAILABLE` 映射为本地动作说明。

在线充值沿用 `GET /api/user/topup/info`、询价、`POST /api/user/pay` 与订单查询。每次打开面板重新获取真实 `amount_options`、`pay_methods`、`custom_amount_max`，不在本机生成金额档位；刷新失败时保留已显示配置及原因，但暂停新下单。只有当前金额及方式的真实询价成功后才允许确认。

新付款响应的 `data` 是订单资料：`order_id/kind/amount/currency/payment_method/status/action/action_expires_at`，以及可选的 `checkout_url/qr_code/usdt`。`checkout_url` 为无需账户页面的订单限定收银台入口，`qr_code` 是原样编码展示的付款内容；USDT 资料包含 `amount/network/address/expires_at`。原生页面直接展示返回资料，浏览器只打开实际支付入口，不打开网站钱包、不把账户凭据传到浏览器、不将收银台网页地址生成冒充付款二维码。已有订单仅核对自身交易号，打开浏览器、展示二维码和返回应用均不代表到账。

本节为本轮配套合同记录；实际后端部署、客户端回归、设备检查及付款到账分别验收，不互相替代。

### 4.8 GPT 思考强度与流式用量

GPT 的原生 `POST /v1/chat/completions` 使用推理密钥鉴权。客户端将所选思考强度放在顶层 `reasoning_effort`；普通模型映射保留该值，未发送时不补默认值。显式模型思考控制、管理员参数覆盖与跨协议转换继续按各自已有设置处理，不新增自动降档逻辑。

流式请求同时发送 `stream_options.include_usage=true`：

```json
{
  "model": "<当前选择的模型 ID>",
  "messages": [{"role": "user", "content": "你好"}],
  "stream": true,
  "reasoning_effort": "high",
  "stream_options": {"include_usage": true}
}
```

模型返回的思考用量保留在 `usage.completion_tokens_details.reasoning_tokens`。最终用量可以在 `finish_reason` 之后、`[DONE]` 之前单独返回，`choices` 为空数组也要先读取 `usage`，不当作空结果丢弃：

```text
data: {"choices":[],"usage":{"prompt_tokens":10,"completion_tokens":40,"total_tokens":50,"completion_tokens_details":{"reasoning_tokens":24}}}

data: [DONE]
```

- `reasoning_tokens` 已包含在 `completion_tokens` 中，不再相加；同一请求的用量快照按累计值更新，不把多个快照重复累加。
- 客户端的“思考中”状态使用本次请求的思考强度和流式进度；最终用量用于速度口径修正。扣除已报告思考用量的计数为 `max(0, completion_tokens - reasoning_tokens)`，与总生成 token 分开保存。
- 没有返回思考用量时保留未知状态，不按强度、耗时或正文长度推算思考 token。取消或中断时保留已收到的真实用量，不把缺少最终用量视为零消耗。
- 该字段不代表思考正文；不要求 GPT 必须同时返回 `delta.reasoning_content`。

2026-12-09 服务端核对：当前已部署 revision `fc3c2a2672518a69b805532ed98729b80eca8e6f` 已包含上述原生请求字段和流式用量字段。本轮使用本地 HTTP 模型服务和实际请求／SSE 处理器验证普通模型映射、两种原生适配路径、强度缺省与七种显式值、零及非零思考用量和格式化输出，共 16 项通过；未以该回归替代生产模型调用或客户端真机显示验收。
