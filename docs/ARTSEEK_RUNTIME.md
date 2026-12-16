# 应用运行时透视

Maple Code 使用 Artseek 的官方原生协议读取 Android 应用的原生 View 树与活跃 ART 对象，入口合入现有“手机操控”和工具目录。工具名为 `runtime_inspect`，通过现有 Agent Loop、手机操作权和观察类审批运行。

## 固定来源

| 项目 | 固定值 |
| --- | --- |
| 上游 | <https://github.com/std-microblock/artseek> |
| Release | `v0.1.2`，2026-12-10 发布 |
| 源码提交 | `04e5b62b3f5c6ffaf999c40b89c02f33f98dd3db` |
| 官方资产 | `artseek-android-arm64`，1,135,760 字节 |
| SHA-256 | `f74f2de9b7c7c5098e4f69a2902e6a631f6892de277a9cc70d2ce16203574aef` |
| APK 路径 | `lib/arm64-v8a/libartseek_exec.so` |
| 版权 | Copyright (c) 2026 artseek contributors |
| 许可证 | MIT，全文见 `app/src/main/assets/licenses/artseek-0.1.2-MIT.txt` |

程序直接采用官方资产，未修改或重新编译。ELF64 的机器类型为 AArch64，所有 LOAD 段均采用 `0x4000`（16 KB）对齐。Gradle 对该文件保留原始符号与字节，APK 使用现有 native library 提取机制；它是独立可执行程序，通过 `su` 启动，不作 JNI 加载。

## 运行链路

- `PhoneControlSettingsStore` 保存开关，默认关闭。手机操控总开关、Root、工具开关共同控制可用性。
- 启用后通过真实 `ping` 和针对 Maple Code 自身进程的 `selfcheck` 检查设备；只有返回 `passed=true` 才显示校准通过。检查状态由应用级 `StateFlow` 持有。
- `ArtseekProtocol` 构造 NDJSON，请求正文经 stdin 输入；命令只包含固定程序与经过引用的应用缓存路径。包名、对象地址和模型提供的查询均不拼接到 shell。
- `BoundedRootCommandExecutor` 为每次调用运行一个有界子进程，写入一行请求后关闭 stdin。该方式使用官方 one-shot 协议；设备校准缓存跨进程保存在 `files/artseek`，进程内对象缓存不跨调用保留。
- 显式设置 `freeze=false` 与 `madvise=false`。支持 `ping/selfcheck/calibrate/roots/tree/instances/dumpobj/whorefs/strsearch/query/batch`；查询步骤与集合投影沿用官方协议。
- 请求上限 128 KiB、原生输出上限 2 MiB、返回模型的 JSON 上限 64,000 字符；超时范围 500–25,000 ms，并给子进程退出留 3 秒。中止运行会关闭原有 Root executor。
- 结果按请求 ID 配对，保留原始 meta 和原生错误原因，错误标题通过三语言资源转换。对象地址失效后由模型重新获取，不自动重放查询。

## 与屏幕观察配合

当 `observe_screen` 需要 UI 树、有效节点少于 8 个且透视功能已开启时，按本次观察的应用包名补充聚焦窗口的原生 View 树。补充数据位于 `runtime_view`，原有节点、`observation_id`、截图和工具结果保持有效。透视错误只进入补充结果，常规观察继续返回。

压缩树保留原生地址、类名、文字、描述、可点/可滚动状态和屏幕边界。原生地址与 `a11yViewId` 不作为无障碍节点 index 使用，返回值显式标记 `accessibility_node_ids=false`、`coordinate_space=screen`。普通 Compose 页面仍可能主要依赖其无障碍语义树，原生 View 查询用于补充。

工具输出沿用敏感手机工具策略，不写入持久会话工具正文；操作记录仅显示本地化工具标题。MCP 服务将其归入现有 PERSONAL 分级，默认关闭，沿用个人数据工具的调用确认及 Root 开关。关于页保留 Artseek 致谢与项目链接，开源许可页枚举完整 MIT 文件，第三方声明另记录版本和资产摘要。

## 升级与验证

升级时先固定官方 tag 的实际源码 SHA，再下载官方 Release 资产，对比 GitHub digest、本地 SHA-256、ELF 架构与 LOAD 段对齐，随后替换程序和许可证，更新本文件中的固定值。构建后重新核对 APK 内二进制与许可证。

自动检查覆盖原生参数保留、目标校验、资源边界、View 树截断、坐标语义、Root/手机总开关/透视开关的能力投影，以及观察类审批。真实设备还需通过自检、原生树查询、开关关闭和普通观察回退验证；本轮验证结果在 `ETA_UPSTREAM_20261216.md` 更新。

2026-12-16，在 V2505A（Android API 37，ARM64，Root）对 Maple Code 自身进程完成官方程序的首次冷校准：7 项自检全部通过，耗时 431 ms；`roots` 返回主 Activity 与 1 个窗口，`tree` 返回 8 个原生 View，`query` 成功读取当前 Activity 引用。测试使用 `freeze=false/madvise=false`，证据保留在工作目录 `work/artseek-release/verify-*.json`。这组结果验证官方程序与设备 ART；应用内开关、APK 内程序路径和模型工具链另以构建后实测为准。

3.0.6 的 Debug 与签名 Release 均已通过包内核对：程序保持上述官方 SHA-256，完整 MIT、GPL 与第三方声明均存在。候选 APK 的 `applicationInfo.nativeLibraryDir` 对应提取路径已实际执行并响应 `ping`；最终 3.0.6 Release 已覆盖安装到同一设备。应用内开关与完整模型调用尚待设备前台空闲后实测，未计作已完成验证。
