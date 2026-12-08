# Maple_AI 服务端接口需求

本文件记录 Maple_Code 客户端对 Maple_AI 服务端的接口依赖与需求，作为与后端沟通的唯一清单。新增需求追加到对应章节。

- 账户接口：`https://mapleai.dev`；推理接口：`https://api.mapleai.dev/v1`（OpenAI 兼容）。
- 客户端实现：`app/src/main/kotlin/io/github/mangi/eta/data/account/`。
- 核对时服务端版本：baseline-v1.0.0-rc.52。

状态标记：

- **实测**：已对线上公开接口实际请求并核对字段。
- **协议**：按服务端当前版本的接口协议实现，尚未用真实账户端到端验证。
- **假定**：按通用约定实现，需要后端确认（见第 2 节）。

## 开发顺序

| 优先级 | 内容 | 原因 |
| --- | --- | --- |
| P0 | 第 2 节问题答复；4.3 测试账户 | 客户端已经按这些接口实现，只差确认与实测 |
| P1 | 3.2 幂等获取推理密钥；3.6 失败码；第 2 节 26–30（支付回跳、第三方登录回调、订单状态、Cyber 错误码保留、Retry-After） | 直接减少登录、接入模型、充值时的失败 |
| P2 | 3.1 浏览器设备授权登录；3.3 模型能力元数据；3.4 用量汇总 | 体验提升，客户端已有兜底实现 |
| P3 | 3.7 会话分享链接；3.8 云同步；3.5 版本接口；4.4 下载镜像 | 新功能，客户端在服务端就绪后接入 |

## 通用约定

- 响应包统一为 `{"success": bool, "message": string, "data": any}`。客户端以 `success` 判断成败，失败时把 `message` 原文展示给用户。
- 所有请求带 `User-Agent: Maple_Code`、`Accept: application/json`、`Accept-Language: <设备语言>`、`Origin: https://mapleai.dev`。
- 登录后的账户请求带：
  - `Authorization: Bearer <access_token>`（服务端未签发访问令牌时省略）；
  - `New-Api-User: <用户 ID>`；
  - `X-Auth-Session: <session.sid>`；
  - 服务端下发的 Cookie 原样回传。Cookie 随会话以 Android Keystore AES/GCM 加密保存在本机。
- 失败归类：
  - HTTP 401：会话失效。客户端先调用续期接口，成功后重试一次；续期被拒绝时退回未登录，已写入模型服务商的推理密钥保留。
  - 其余 4xx：拒绝。展示 `message` 原文；429 且无 `message` 时展示限流提示。
  - 5xx、2xx 但不是 JSON：服务端故障。
  - 2xx 且 `success=false`：拒绝，展示 `message` 原文。
  - 网络不可达或超时：网络失败。
- 账户请求不跟随重定向；单次请求 30 秒超时；响应体上限 2 MiB。
- 自动重试只用于只读请求：`GET /api/status`、`/api/user/self`、`/api/user/self/groups`、`/api/user/models`、`/api/token/search`、`/api/log/self`、`GET /api/user/checkin`、`/api/user/topup/info`、`/api/user/topup/self`、登录加密公钥。网络失败或超时、HTTP 502 / 503 / 504 时约 1 秒后重试一次，仍失败才报告。所有 POST（登录、注册、创建密钥、兑换、下单、签到）与 `GET /api/oauth/{provider}`（会消耗 state）从不自动重试。
- 登录后的推理接入（搜索 → 创建 → 取回密钥 → 同步模型）失败后由用户点“重试”，从失败的那一步继续，已经创建或取回的密钥不会重复创建。
- 客户端不保存口令。会话凭据只发往账户接口；推理密钥只写入内置的 Maple_AI 模型服务商，走推理链路。

## 1. 客户端已对接的接口

### 1.1 公开接口（无需登录）

| 方法与路径 | 请求字段 | 客户端读取的响应字段 | 状态 |
| --- | --- | --- | --- |
| `GET /api/status` | 无 | `quota_per_unit`、`quota_display_type`（USD / CNY / CUSTOM / TOKENS）、`display_in_currency`、`usd_exchange_rate`、`custom_currency_symbol`、`register_enabled`、`password_register_enabled`、`email_verification`、`checkin_enabled`、`turnstile_check`、`cap_check`、`default_use_auto_group`、`password_login_encryption_enabled` | 实测 |
| 同上 | 无 | `custom_currency_exchange_rate`、`password_login_enabled` | 假定 |
| `GET /api/user/login/encryption-key` | 无 | `enabled`、`kid`、`public_key`（PEM）；HTTP 404 视为未开启加密登录 | 协议 |
| `GET /api/verification?email=` | `email` | 只看 `success` | 协议 |
| `POST /api/user/register` | `username`、`password`、`email`、`verification_code`；有邀请码时加 `aff_code` | 只看 `success`；成功后不自动登录 | 协议；`aff_code` 假定 |

### 1.2 登录与会话

| 方法与路径 | 鉴权 | 请求字段 | 客户端读取的响应字段 | 状态 |
| --- | --- | --- | --- | --- |
| `POST /api/user/login` | 无 | `username` + `password`；开启加密登录时改为 `username` + `encryption_key_id` + `password_encrypted` | 见下方“登录响应” | 协议 |
| `POST /api/user/login/verify` | Cookie | `flow_token`、`method: "2fa"`、`code` | 同登录响应 | 协议 |
| `POST /api/user/login/2fa` | Cookie | 同上（登录响应只给 `require_2fa` 时使用） | 同登录响应 | 协议 |
| `POST /api/user/auth/refresh` | `X-Auth-Session` + Cookie，不带 `Authorization` | `{}` | `access_token`、`access_expires_at`、`session.sid`、`user.id`；省略的字段沿用旧值 | 协议 |
| `POST /api/user/auth/logout` | 会话 | `{}` | 只看 `success`；失败不影响本机退出 | 协议 |
| `GET /api/user/logout` | 会话 | 无 | 上一接口返回 404/405 时使用 | 假定 |

登录响应（登录、两步验证、续期共用）：

- 需要两步验证：`require_verification: true`、`methods: [{method, available}]`、`flow_token`、`expires_at`。只有 `method == "2fa"` 且 `available == true` 时客户端在应用内完成验证；其他方式提示用户到网站登录。
- 需要两步验证（只有 Cookie 会话的情况）：`require_2fa: true`。
- 登录成功：`user.id`（或 `data` 上平铺的 `id`）、`access_token`、`access_expires_at`、`session.sid`。既没有 `access_token` 也没有下发 Cookie 时，客户端判定为“已接受登录但没有签发会话”。

加密口令格式 `password_encrypted`：

- 格式为 `v2.<包裹后的 AES 密钥>.<IV>.<密文>`，各段为标准 Base64。
- 每次登录生成一次性 AES-256 密钥，用 AES-GCM 加密口令（IV 12 字节，标签 128 位，附加数据 `password-v2:<kid>`）。
- AES 密钥用服务端 RSA 公钥包裹：OAEP，SHA-256 / MGF1-SHA-256，标签 `password-v2`。

### 1.3 账户信息与推理接入

| 方法与路径 | 请求字段 | 客户端读取的响应字段 | 状态 |
| --- | --- | --- | --- |
| `GET /api/user/self` | 无 | `id`、`username`、`display_name`、`email`、`group`、`quota`、`used_quota`、`request_count` | 协议 |
| `GET /api/user/self/groups` | 无 | `data` 为“分组名 → `{desc, ratio}`”；`ratio` 为数值或数值字符串，是文字时视为自动路由分组 | 协议 |
| `GET /api/user/models?group=` | `group` | `data` 为模型名数组 | 协议 |
| `GET /api/token/search?keyword=&p=1&page_size=100` | `keyword` 为密钥名称 | `data.items[]`：`id`、`name`、`group`、`status`、`expired_time`、`key`（脱敏值不使用）；兼容 `data` 直接为数组 | 协议；数组形式假定 |
| `POST /api/token/` | `name`、`group`、`expired_time: -1`、`unlimited_quota: true`、`remain_quota: 0`、`model_limits_enabled: false`、`model_limits: ""`、`allow_ips: ""` | `data` 回传记录时直接使用，否则重新搜索 | 协议 |
| `POST /api/token/{id}/key` | `{}` | `data.key`（或 `data` 为字符串）；含 `*` 或空白时视为不可用；缺少 `sk-` 前缀时客户端补齐 | 协议 |

推理接入流程（登录成功后在后台自动执行，可由界面重试）：

1. 选分组：用户选过的分组优先。否则在 `default_use_auto_group` 为 true 且账户可用 `auto` 时选 `auto`，再否则用账户自身分组。
2. 查找密钥：密钥名称为 `Maple_Code / <设备型号>`，截断到 30 个字符。按名称搜索后，只取名称与分组都完全相同的记录。
   - 找到可用记录（`status == 1`，且未过期）：直接复用，取回完整密钥。
   - 同名记录已停用或过期：不另建，把原因展示给用户。
   - 没有记录：创建新密钥。
3. 写入密钥：完整密钥写入内置 Maple_AI 模型服务商（地址 `https://api.mapleai.dev/v1`）。
4. 同步模型：用这把密钥请求 `GET /v1/models` 读取模型目录；读取失败时退回 `GET /api/user/models?group=`。客户端按模型名前缀识别厂商，补齐上下文窗口、视觉、思考、工具调用等能力。
5. 选择模型：用户当前没有可用的模型选择时，自动选中 Maple_AI 下的默认模型。

### 1.4 余额、签到与用量

| 方法与路径 | 请求字段 | 客户端读取的响应字段 | 状态 |
| --- | --- | --- | --- |
| `POST /api/user/topup` | `key`（兑换码） | `data` 为到账额度（原始单位） | 协议 |
| `GET /api/user/checkin?month=YYYY-MM` | `month`（按设备本地时区计算） | `checked_in_today`、`total_checkins` 或 `checkin_count`、`total_quota`；可位于 `data.stats` 或直接在 `data` 上 | 假定 |
| `POST /api/user/checkin` | `{}` | `quota_awarded` 或 `quota`，或 `data` 直接为数值 | 假定 |
| `GET /api/log/self?p=&page_size=&type=0` | `p` 从 1 开始；`page_size` 最大 100 | `items[]`：`id`、`created_at`、`type`、`model_name`、`token_name`、`prompt_tokens`、`completion_tokens`、`quota`；`total`、`page`、`page_size` | 协议 |
| 同上 | 同上 | `type=0` 表示全部类型；`type` 取值 1 充值、2 消费、3 管理、4 系统、5 错误；`group`、`use_time`、`is_stream`、`content` | 假定 |

额度展示：`quota / quota_per_unit × 汇率`，金额小于 1 时保留 4 位小数，否则保留 2 位；`quota_display_type` 为 TOKENS 时直接展示原始额度。

### 1.5 在线充值、订单与第三方登录

客户端按服务端现有接口实现，不需要新增接口。服务端源码位置以 `mapleai-new-api` 为准。

在线充值（账户页“充值”一行打开充值面板；`/api/user/topup/info` 显示没有可用的在线支付时，该行直接打开网站钱包，兑换码始终在余额卡片里）：

| 方法与路径 | 请求字段 | 客户端读取的响应字段 | 服务端位置 | 状态 |
| --- | --- | --- | --- | --- |
| `GET /api/user/topup/info` | 无 | `enable_online_topup`、`enable_stripe_topup`、`enable_creem_topup`、`enable_waffo_topup`、`enable_waffo_pancake_topup`、`enable_redemption`、`pay_methods[]`（`name`、`type`、`min_topup`）、`waffo_pay_methods[]`、`creem_products[]`、`amount_options[]`、`discount`、`min_topup`、`stripe_min_topup`、`waffo_min_topup`、`topup_link` | `router/api-router.go` L124；`controller/topup.go` L27 `GetTopUpInfo` | 协议 |
| `POST /api/user/amount` | `amount`、`payment_method` | `data` 为应付金额字符串 | L128；`topup.go` L529 `RequestAmount` | 协议 |
| `POST /api/user/stripe/amount`、`/waffo/amount`、`/waffo-pancake/amount` | `amount` | 同上 | L130、L132、L134；`topup_stripe.go` L144、`topup_waffo.go` L114、`topup_waffo_pancake.go` L25 | 协议 |
| `POST /api/user/pay` | `amount`、`payment_method` | `message == "success"` 时 `url`（网关地址）与 `data`（表单字段），客户端在应用内网页 POST 该表单 | L127；`topup.go` L306 `RequestEpay` | 协议 |
| `POST /api/user/stripe/pay` | `amount`、`payment_method: "stripe"` | `data.pay_link`，在浏览器打开 | L129；`topup_stripe.go` L154 | 协议 |
| `POST /api/user/waffo/pay` | `amount`、`pay_method_index` | `data.payment_url` | L133；`topup_waffo.go` L147 | 协议 |
| `POST /api/user/waffo-pancake/pay` | `amount` | `data.checkout_url` | L135；`topup_waffo_pancake.go` L342 | 协议 |
| `POST /api/user/creem/pay` | `product_id`、`payment_method: "creem"` | `data.checkout_url` | L131；`topup_creem.go` L153 | 协议 |
| `GET /api/user/topup/self?p=&page_size=` | `p` 从 1 开始 | `items[]`：`id`、`trade_no`、`amount`、`money`、`payment_method`、`status`（`pending` / `success` / `failed` / `expired`）、`create_time`、`complete_time`；`total` | L125；`topup.go` L558；状态常量 `common/constants.go` L298–301 | 协议 |

- 下单失败时服务端把原因放在 `data`（字符串）或 `message`；形如 `xxx_failed` 的内部代码不展示，客户端换成本地文案。
- 应用内支付页（易支付表单）在网关把页面带回 Maple_AI 站点（`server_address` 或 `https://mapleai.dev`）时结束；其余方式在浏览器完成。回到应用时客户端刷新余额并读取最近一笔订单（`p=1&page_size=1`），状态以服务端为准。

第三方登录（`/api/status` 里开启的提供方才显示；在应用内网页完成授权）：

| 方法与路径 | 请求字段 | 客户端读取的响应字段 | 服务端位置 | 状态 |
| --- | --- | --- | --- | --- |
| `GET /api/status` | 无 | `github_oauth` + `github_client_id`、`discord_oauth` + `discord_client_id`、`linuxdo_oauth` + `linuxdo_client_id`、`oidc_enabled` + `oidc_client_id` + `oidc_authorization_endpoint`、`custom_oauth_providers[]`（`slug`、`name`、`client_id`、`authorization_endpoint`、`scopes`）、`server_address` | `controller/misc.go` | 协议 |
| `POST /api/oauth/state` | `provider`、`intent: "login"` | `flow_token`（作为授权页的 `state`）、`expires_at`（秒） | L52；`controller/oauth.go` L46 `GenerateOAuthCode` | 协议 |
| 提供方授权页 | `client_id`、`state`；除 GitHub 外带 `response_type=code`；Discord / OIDC / 自定义提供方带 `redirect_uri=<server_address>/oauth/<provider>` 与 `scope` | 回调 `<站点>/oauth/<provider>?code=&state=`（或 `error`、`error_description`） | 构造方式同 `web/src/lib/oauth.ts` | 协议 |
| `GET /api/oauth/{provider}?code=&state=` | 回调参数原样转发 | 与密码登录相同的登录响应（可能要求两步验证） | L63；`controller/oauth.go` L146 `HandleOAuth` | 协议 |

- 客户端在网页导航到回调地址时拦下，不加载回调页，用同一个 Cookie 会话调用 `GET /api/oauth/{provider}`；state 不一致、授权被拒绝、state 过期都在本地给出原因。
- 网页只允许停留在授权页所在的站点（及其子域名）与 Maple_AI 站点；证书错误一律中止。
- 微信与 Telegram 登录需要扫码或站外小部件，客户端不提供。

### 1.6 推理接口

推理走 `https://api.mapleai.dev/v1`（OpenAI 兼容）。客户端对推理失败的处理：

- 可重试：网络中断、超时、响应流中途断开，HTTP 408 / 429 / 5xx。最多重试 4 次（2、4、8、16 秒）。响应带 `Retry-After` 时至少等到它指定的时间，最长 60 秒。
- 不重试：余额或额度不足（`insufficient_user_quota`、`pre_consume_token_quota_failed`）、模型不存在（`model_not_found`）、内容策略拒绝、Cyber 拦截。
- Cyber 拦截：错误体的 `code` / `type` 含 `cyber`（如 `cyber_policy_violation`），或 Responses 接口 `incomplete_details.reason` 含 `cyber`，或拒答详情 `stop_details.category` 为 `cyber`。界面显示“提示词触发服务商 Cyber，当前对话或已被封禁。”
- 界面只显示本地文案，不回显错误体的 `message` 原文（其中可能带有提示词内容）。完整的错误码对照见客户端 `agent/model/provider/AgentModelFailure.kt`。

## 2. 需要后端确认的行为

1. `access_token` 的有效期是多久？过期时是否统一返回 HTTP 401，而不是 200 加 `success=false`？
2. `/api/user/auth/refresh` 只带 `X-Auth-Session` 与 Cookie 是否足够？续期是否依赖某个 Cookie，它的有效期和作用域是什么？
3. 续期成功后，旧 `access_token` 是否立即作废？续期被拒绝时返回什么状态码？
4. 两步验证的 `expires_at` 与 `access_expires_at` 的单位是秒还是毫秒？
5. 两步验证码错误时返回什么状态码？`flow_token` 允许重试几次，失效后返回什么？
6. 开启加密登录后，注册接口是否也要求加密口令？
7. 密钥名称的长度上限是多少（客户端按 30 个字符截断）？
8. `POST /api/token/` 成功时能否回传新密钥的 `id`？
9. `/api/token/search` 的 `keyword` 是前缀匹配还是包含匹配？结果是否包含已删除的密钥？
10. 密钥 `status` 的取值是否只有 1 启用、2 停用、3 过期、4 额度耗尽？
11. `/api/token/{id}/key` 是否有频率限制？返回值是否始终不带 `sk-` 前缀？
12. `/api/user/models?group=auto` 返回的是 auto 能路由到的全部模型吗？
13. `/api/log/self` 的 `type=0` 是否表示全部类型？`group`、`use_time`、`is_stream`、`content` 是否稳定返回？
14. 签到接口的路径、方法、`month` 格式与计算时区是什么？响应字段名是什么？
15. 注册时邀请码的字段名是否为 `aff_code`？
16. 兑换接口的 `data` 是否就是到账额度（原始单位）？
17. 开启人机验证（`turnstile_check` / `cap_check`）后，应用内登录与注册是否一律被拒绝？
18. 429 响应是否带 `Retry-After`？
19. 账户被封禁或删除后，`/api/user/self` 返回什么状态码与 `message`？
20. 服务端是否会在登录、续期以外的请求里轮换 Cookie？
21. `/api/log/self` 能否按 `type` 在服务端过滤并分页？目前客户端只能在已加载的记录里本地筛选。
22. 签到状态里的累计天数与累计额度是否就是所请求月份的数据？界面标注为“本月”。
23. 邮箱验证码的格式（是否只含字母数字）与重发冷却时间是多少？客户端按 60 秒倒计时。
24. 关闭邮箱验证时，注册请求的 `email` 为空是否被接受？
25. 两步验证是否接受备用码，且走同一个验证接口？
26. 支付完成后的回跳地址能否配置成固定页面（如 `https://mapleai.dev/app/payment-done?trade_no=…`）？客户端在回到应用时据此刷新订单与余额。
27. 第三方登录在应用内网页中完成时，回调最终落在哪个地址、会话 Cookie 如何下发？客户端需要一个稳定的“登录完成”地址来结束网页流程。
28. 充值订单 `status` 的取值有哪些（待支付 / 成功 / 过期 / 失败）？待支付订单多久过期？
29. 推理接口遇到 Cyber 拦截时，能否原样保留模型服务返回的 `code`（如 `cyber_policy_violation`）与 Responses 的 `incomplete_details.reason`？客户端靠它们识别拦截。
30. 推理接口的 429 / 503 能否带 `Retry-After`？
31. 易支付付款完成后，网关把页面带回 `server_address + "/usage-logs"`（`controller/topup.go` L339 `paymentReturnPath`）。能否改为第 26 条的固定完成页？客户端目前以“回到 Maple_AI 站点”判断付款流程结束。
32. `/api/user/topup/info` 的 `pay_methods[].name` 会原样显示给用户；能否由后台配置面向用户的名称（例如“支付宝”“银行卡”），而不是网关的产品名？
33. 下单失败时 `data` 里的内部代码（形如 `xxx_failed`）能否改为面向用户的 `message`，或按 3.6 节给出稳定的 `code`？
34. `POST /api/oauth/state` 返回的 `expires_at` 是秒级时间戳吗？state 的有效期是多久，过期后 `GET /api/oauth/{provider}` 返回什么？
35. 第三方登录回调（`/oauth/{provider}`）是否总是落在 `server_address` 所在的站点？Discord、OIDC 与自定义提供方的 `redirect_uri` 是否必须与后台配置完全一致？
36. 自定义 OAuth 提供方的授权页如果再跳转到其他域名（例如企业单点登录），客户端会拦下；是否需要一个可配置的允许域名列表随 `/api/status` 下发？
37. 充值订单的 `amount` 与充值面板输入的数量是否同一单位（`display_in_currency` 为 true 时是货币单位，否则是原始额度）？

## 3. 需要后端新增或调整的能力

### 3.1 浏览器设备授权登录

用户在浏览器完成登录（含人机验证、通行密钥、第三方登录），应用不接触口令。

```
POST /api/app/device/code
请求：{"client": "maple_code", "device_name": "Pixel 9"}
响应 data：{"device_code": "…", "user_code": "ABCD-EFGH",
          "verification_uri": "https://mapleai.dev/device",
          "verification_uri_complete": "https://mapleai.dev/device?code=ABCD-EFGH",
          "expires_in": 600, "interval": 5}

POST /api/app/device/token
请求：{"device_code": "…"}
等待中：success=false，data：{"error": "authorization_pending" | "slow_down" | "expired_token" | "access_denied"}
成功：data 与密码登录成功的响应相同：{"user": {…}, "access_token": "…", "access_expires_at": …, "session": {"sid": "…"}}
```

### 3.2 幂等获取或创建应用推理密钥

一次调用取得这台设备在指定分组下的推理密钥，替代“搜索 → 创建 → 再搜索 → 取回”四步。

```
POST /api/app/token/ensure
请求：{"device_id": "<应用生成的稳定 ID>", "name": "Maple_Code / Pixel 9", "group": "auto"}
响应 data：{"id": 42, "name": "Maple_Code / Pixel 9", "group": "auto",
          "status": 1, "key": "sk-…", "created": false}
```

- 以 (用户, `device_id`, `group`) 为幂等键：已有可用密钥时直接返回，`created=false`。
- 密钥已被用户停用：返回 `success=false`，带可展示的 `message` 与 `data.status`，不另建。

### 3.3 分组模型列表含能力元数据

```
GET /api/app/models?group=auto
响应 data：[{
  "id": "claude-opus-5-5", "display_name": "Claude Opus 5.5", "vendor": "anthropic",
  "context_window": 1000000, "max_output_tokens": 64000,
  "input_modalities": ["text", "image"], "output_modalities": ["text"],
  "vision": true, "reasoning": true, "reasoning_efforts": ["low", "medium", "high"],
  "tool_call": true, "structured_output": true,
  "pricing": {"input": 1.5, "output": 7.5, "unit": "1M tokens", "group_ratio": 1.0}
}]
```

### 3.4 指定日期范围的用量汇总

```
GET /api/app/usage/summary?start=2026-12-01&end=2026-12-07&tz=Asia/Shanghai&group_by=day
group_by 取 day 或 model
响应 data：{"quota": 1250000, "requests": 320, "prompt_tokens": 4100000, "completion_tokens": 380000,
          "buckets": [{"key": "2026-12-01", "quota": 200000, "requests": 41,
                       "prompt_tokens": 600000, "completion_tokens": 52000}]}
```

### 3.5 应用版本清单

```
GET /api/app/release?platform=android&track=stable&version_code=40000
响应 data：{"latest": {"version_name": "1.1.0", "version_code": 40100, "published_at": 1767225600,
                      "notes": "…", "apk": {"url": "https://…", "size": 52428800, "sha256": "…"},
                      "signing_cert_sha256": "…"},
          "min_supported_version_code": 40000, "force_update": false}
```

### 3.6 机器可读的失败码

在响应包中增加可选的 `code` 字段，`message` 保持面向用户的原文。客户端按 `code` 区分处理，不再依赖 HTTP 状态码或文字。

```
{"success": false, "code": "session_expired", "message": "登录已过期"}
建议取值：session_expired、invalid_credentials、two_factor_required、two_factor_invalid、
         token_disabled、insufficient_quota、rate_limited、human_verification_required
```

### 3.7 会话分享链接

用户把一段对话（或选中的几条消息）分享成网页链接。分享内容由客户端在发布前确认，不含工具的原始输出与附件以外的本机数据。

```
POST /api/app/share
请求：{"title": "…", "format": "maple_chat_v1", "messages": [{"role": "user|assistant", "content": "…", "created_at": 1765000000}],
      "expires_in": 604800}
响应 data：{"id": "s_8Kf2…", "url": "https://mapleai.dev/s/s_8Kf2…", "expires_at": 1765604800}

GET  /api/app/share            列出自己发布的分享：[{id, title, url, created_at, expires_at, views}]
DELETE /api/app/share/{id}     撤回分享，链接立即失效
GET  https://mapleai.dev/s/{id}  公开只读网页；过期或撤回时显示“分享已失效”
```

- 需要登录；单个分享正文上限建议 1 MiB，每个用户的分享数量与频率按需限制。
- `expires_in` 取值 1 天 / 7 天 / 30 天 / 永久（0）。

### 3.8 云同步

在多台设备之间同步设置、模型服务商、角色、记忆与会话。数据在客户端加密，服务端只存密文。

```
GET  /api/app/sync/state
响应 data：{"enabled": true, "quota_bytes": 104857600, "used_bytes": 1234567, "key_check": "<加密校验块>"}

GET  /api/app/sync/items?kind=conversation&since=<cursor>&limit=200
响应 data：{"items": [{"kind": "conversation", "id": "…", "rev": 12, "deleted": false,
                       "updated_at": 1765000000, "size": 4096, "blob": "<base64 密文>"}],
          "cursor": "…", "has_more": false}

PUT  /api/app/sync/items/{kind}/{id}
请求：{"base_rev": 11, "blob": "<base64 密文>", "deleted": false}
响应 data：{"rev": 12, "updated_at": 1765000000}
冲突：HTTP 409，data 为服务端当前版本 {rev, updated_at, blob}，客户端合并后带新的 base_rev 重试

PUT  /api/app/sync/key-check    首次开启时上传加密校验块，用于在新设备上验证同步口令
DELETE /api/app/sync            清空云端数据
```

- `kind`：`settings`、`provider`、`character`、`memory`、`conversation`、`scheduled_task`。
- 加密：客户端用用户设置的同步口令派生密钥（Argon2id），AES-256-GCM 加密每个条目；服务端不接触口令与明文。模型服务商的 API Key 只有在用户勾选时才进入同步。
- 单条密文上限建议 4 MiB；附件与图片不同步。

## 4. 其他模块的需求

### 4.1 应用更新清单（已改用 GitHub Releases，不需要后端）

关于页的“检查更新”与启动时的更新检查读取 `https://github.com/FengQiuFQ/Maple_Code/releases/latest/download/update.json`（`data/update/AppUpdateChecker.kt` 的 `RELEASE_MANIFEST_URL`）。清单由发版工作流在打标签时从签名后的 APK 自动生成，随 Release 草稿一起上传，维护者发布草稿后生效（见 `.github/RELEASING.md`）。GitHub 不可达时客户端依次改走加速前缀。以下格式说明保留，供以后改用自有地址时参考。

```
GET <清单地址>
请求头：Accept: application/json，User-Agent: Maple_Code
响应（UTF-8 JSON，不套 success/data 外壳）：
{"version": "1.0.1", "url": "https://…/MapleCode-v1.0.1.apk", "notes": "可选的更新说明",
 "size": 52428800, "sha256": "…"}
```

- `version` 与 `url` 必填；`version` 前导的 `v` 会被去掉，按数字逐段比较。`notes` 可选，显示在更新弹窗的“更新内容”里。
- `size`（字节，正整数，可为数字或数字字符串）与 `sha256`（64 位十六进制，大小写均可）可选但建议提供。客户端在应用内下载安装包（显示字节进度，可取消），下载后逐项校验，不一致时删除文件、不安装并显示两边的值。字段存在但格式不对时视为清单错误。
- 安装包下载到应用缓存目录，通过系统 PackageInstaller 会话安装；系统要求确认时打开系统确认页。用户需要在系统设置里允许本应用“安装未知应用”，界面显示这一状态并给出打开设置的入口。
- 安装包的签名必须与已安装的 Maple_Code 一致，否则系统拒绝安装（客户端原样显示系统给出的原因）。
- 启动时发现新版本会弹出更新弹窗，同一天最多一次；检查失败或已是最新不占用当天的机会。
- 安装包下载地址返回 HTML（如登录页、错误页）时客户端判定为“不是安装包”；请让 `url` 直接返回 APK（`application/vnd.android.package-archive` 或 `application/octet-stream`）。
- 非 2xx、JSON 无法解析、缺少必填字段，各自显示对应的错误。
- 静态文件即可满足这一格式。3.5 节是完整版本接口的建议；后端实现 3.5 后，客户端再切换到那一版。

### 4.2 网站页面路径

应用内直接打开以下页面，路径取自网站前端当前路由，请保持稳定；改动时同步告知：

| 用途 | 地址 |
| --- | --- |
| 模型定价 | `https://mapleai.dev/pricing` |
| 接入指引 | `https://mapleai.dev/connect`（需登录） |
| 控制台 | `https://mapleai.dev/dashboard` |
| 钱包与充值 | `https://mapleai.dev/wallet` |
| 联系支持 | `https://mapleai.dev/about` |

“联系支持”目前指向关于页。如果有专门的支持入口（工单页、群组或邮箱），请提供地址。

### 4.3 端到端验证用的测试账户

第 1 节标为“协议”和“假定”的接口都还没有用真实账户请求过。请提供一个测试账户：

- 开启两步验证，并给出验证器种子，用来验证 2FA 流程；
- 有少量余额，并附一个可用的兑换码；
- 账户分组里包含 `auto`。

拿到账户后，客户端按第 1 节逐项实测，把状态标记改为“实测”，第 2 节已经确认的问题随之关闭。

### 4.4 依赖下载镜像（可选）

Linux 环境的部分安装包从 GitHub Releases 下载：Debian rootfs（termux/proot-distro）、uv（astral-sh/uv）以及 APK 分析工具。GitHub 直连不稳定时，客户端依次尝试四个公共加速前缀，每个文件都按固定的大小和 SHA-256 校验，内容被替换会直接失败。

如果 Maple_AI 能托管这些文件的镜像，客户端会把它排在公共前缀之前：

```
GET https://<镜像域名>/github/<owner>/<repo>/releases/download/<tag>/<文件名>
```

- 路径与 GitHub Releases 一一对应，客户端只替换域名前缀；
- 只需提供客户端固定的那几个版本，文件清单可以由客户端提供；
- 不需要鉴权，支持 Range 请求更好（大文件可断点续传）。
