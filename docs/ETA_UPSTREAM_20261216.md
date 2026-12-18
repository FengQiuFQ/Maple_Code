# Eta 上游功能合入记录（2026-12-16）

上游：<https://github.com/Mangi-11/Eta>。本轮追踪基准为 `2e2b81f55d920a92bc48d6b99aa6991eeaefd9ac`。Maple 原样导入的 Eta 快照对应 `33be0314b1cbbfdc93504b26425d48f937b9db80`。代码保留 GPL-3.0 与上游版权，cherry-pick 提交保留 `-x` 来源。

## 来源与适配

| 功能 | Eta 提交 | Maple 处理 |
| --- | --- | --- |
| Bash 优先 | `a37445a0247d21aad1e03587fd2f28a0fb1b766f` | 保留现有工作目录与终端会话模型 |
| 跟底、截断、回到底部 | `e51adc1cb2fc561407b87c7df38a998e41098b9f` | 交互式与块式终端共用跟底逻辑，保留块列表独立状态投影 |
| Linux 启动挂载与诊断 | `d9102fcb3be3692dd739e04d664329e91bc6e170` | 保留真实安装日志与失败状态 |
| 图片空间校验 | `94c61060fa1fe3229b54a1e9f60179afb2b91544` | 用 Long 解析空间，保留路径策略与敏感结果合同 |
| 语义浏览、原生输入、实时预览 | `ec8d78c5838e1862a5df1f1f610654dde2480b4a` | 沿用 BrowserSessionRegistry，接入既有聊天与运行链路 |
| 手机浏览器舞台 | `ba2cb0cdeb1ed691e67597d7c26835be2714049e` | MIUIX 组件，保留问答、Skill、Ultra、Goal 与分享入口 |
| 桌面视口与多轮保留 | `039a13569e2ff577eb9e4d8a7d243bd37fbe2f0c`、`608cb4c7235124d7269ff4f59ecf86797f59e936` | 桌面模式默认，语义引用与页面状态按会话复用 |
| 手机手势动效 | `f7fbef40b70890ca824e5ba428eae2b0ac782045` | 主屏和虚拟屏叠加操作轨迹，保留现有浮窗 |
| 滚动、稳定等待、空树截图 | `43df519606897e97d4830af838474267e27975b2` | 保留手机操控权限、观察 ID 和截图合同 |
| MIUIX rc06 | `0eff710b99b25e0a075ae88bf82d63c11658ae7c` | 迁移已删除的 Glass/Basic 图标，缓存官方 Symbol 向量；适配 backdrop |
| Gemini 工具顺序 | `6d29358462a6532963c4b6d2f2053f684fc7287d` | 在 Maple 的 JSON 消息层移植当轮边界与工具结果排序 |
| Mistral/跨模型切换 | `df63c3f54b9e8fe89619a6e3d3731577ec2f6017` | 9 位调用 ID 与来源绑定的临时 thinking 回放，不覆盖持久会话架构 |
| OpenAI 工具 Schema | `d5d90f320cfacf39896d95c6f8bdf54234b27eb6` | 在 Chat/Responses 请求副本展开顶层简写 union，完整 MCP 引用 Schema 保留 |

Eta 新模型层已经切换为强类型消息，Maple 当前仍采用 `JSONObject/JSONArray`。本轮移植协议行为，保持既有 Store、Repository、Provider 与本地 Agent Loop 的接口。账户、MCP、本地工具、Skill、问答卡片和输入工具引用继续使用原实现。

## Artseek

公开 Eta 主分支在本轮固定提交中没有 Artseek 实现。应用运行时透视直接采用 Artseek 官方 v0.1.2 与原生 NDJSON 协议，接入既有手机工具链；来源、程序摘要、许可证、查询边界与设备验证说明见 [ARTSEEK_RUNTIME.md](ARTSEEK_RUNTIME.md)。

## 验证记录

本轮构建、Lint、单元测试与 APK 打包统一在 GitHub Actions 执行，验证源码提交为 `4c607aa1029845320d3d328a96045f75be5364b3`。

| 检查 | 结果 |
| --- | --- |
| [PR Check 49772647879](https://github.com/FengQiuFQ/Maple_Code/actions/runs/49772647879) | 成功；Lint、全量单测、Debug 编译与 APK 构建通过 |
| 单元测试报告 | 551 个 suite，3793 项测试，0 失败、0 错误、6 跳过 |
| Lint 报告 | 0 Error/Fatal；仍有 717 条非阻断提示，本轮没有扩大清理范围 |
| [打包 49772696612](https://github.com/FengQiuFQ/Maple_Code/actions/runs/49772696612) | 成功；Debug、签名 Release、混淆映射均已保存为 Actions Artifact |
| 问答卡片 | 真实 Compose 测试通过，生成 11 张浅色、深色、长题目、放大字体与多题切换截图 |
| APK 内 Artseek | Debug 与 Release 中程序 SHA-256 均与官方资产一致，4 个 ELF LOAD 段均为 16 KB 对齐 |
| APK 许可 | 完整 Artseek MIT 与上游原文一致；GPL-3.0 和第三方来源声明均在包内 |
| Release 签名 | 验签通过，证书 SHA-256 与现有正式版一致：`30bafb57e3604afe93da13a1285516e043feb82b56a861a157b53ccaa27c3506` |
| 设备安装 | V2505A 覆盖安装成功，系统确认 `versionName=3.0.6`、`versionCode=2026121602` |

交付版本为 **3.0.6**。本次仅打包与设备安装，没有创建版本标签、Release 草稿或正式 Release。现有 `v3.0.5` 的线上附件和更新清单未替换。

Release APK 为 `MapleCode-v3.0.6.apk`，34,317,355 字节，SHA-256：`266c3c1ad6091f9cf1a7845806d5e9b9fc8ee6a62245b8e7fde429e57d0f63dd`。Debug APK 为 `MapleCode-v3.0.6-debug.apk`，SHA-256：`24cd47a7605d6fc20fd27ab3605e889a353a8802f88df3627570a1328f00f53a`。

官方程序在设备上的冷校准、7 项自检、roots、tree 与 query 已通过，详见 Artseek 记录。候选 APK 提取路径中的程序也成功响应 ping。设备后续处于用户前台操作中，故未继续浏览器接管、应用内自检开关和模型网络请求的人工端到端复测；这些交互的自动回归结果不替代该项设备验证。
