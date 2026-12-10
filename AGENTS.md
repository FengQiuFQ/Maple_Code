# Maple_Code 开发约束

本文件是 Maple_Code 的工程约束，对人和 Agent 同样生效。改代码前先读完。

## 工程基底

- Maple_Code 基于 Eta 4.0.0（GPL-3.0）。分支首个提交 `chore: import Eta 4.0.0 …` 是 Eta 源码快照的原样导入，其后的提交都是 Maple_Code 的改动。
- Kotlin 包名与源码目录保持 `io.github.mangi.eta`，便于对照 Eta 源码；`applicationId` 是 `dev.mapleai.code`。
- 运行链路不动：Compose／MIUIX 界面 → UI 状态层 → `AgentRuntimeService` → 本地 Agent Loop → 模型协议与工具执行。界面改动复用现有 Store、Repository 和服务调用，不另建一套状态或业务逻辑。
- 已有功能入口只增不减。页面可以重排、合并分组，但每个原有入口都必须还能到达。
- 新功能并入已有的页面、分组和交互模式，不另起一套平行的页面、状态或确认流程；同一类设置只在一处出现，同一种操作在各处的叫法、图标和反馈一致。

## 品牌与文案

- 产品可见文案只出现 **Maple Code** 和 **Maple_AI**。名称与服务地址的唯一来源是 `core/MapleBrand.kt` 和 `strings_maple_common.xml` 的 `maple_brand_*`。
- 文案写真实状态和可执行动作：发生了什么、现在是什么状态、点了会做什么。失败时直接给出服务端或系统返回的原因。
- 不写泛化的免责声明、风险提示、劝阻或"请谨慎"类句子，不写来源介绍。
- 不出现"中转、中转站、上游、渠道、通道、relay、upstream"这类词。Maple_AI 就是模型服务本身，说"模型服务""服务商""分组"；服务端错误码换成本地文案，不原样展示。代码注释与文档同样适用。
- 许可证正文与第三方版权声明保留在 `LICENSE`、`app/src/main/assets/licenses/` 和应用内"开源许可"页，这是 GPL-3.0 的要求，不属于产品文案。
- 所有用户可见字符串放在资源里，`values`（英文）、`values-b+zh+Hans`、`values-b+zh+Hant` 三份齐全；Lint 开了 `abortOnError`，缺翻译会让 CI 失败。新文案按模块放进各自的 `strings_maple_<模块>.xml`。

## 界面

- 只用 Jetpack Compose + MIUIX 实际组件（`top.yukonga.miuix.kmp.*`），不做网页前端，不引入 Material 组件做页面骨架。
- 二级页一律用 `ScaffoldPage`／`PageScaffold`：折叠大标题、返回键、玻璃顶栏、越界回弹都由它提供，页面不自己画标题栏。
- 分组用 `settingsGroup { … }` 或 `SmallTitle + SettingsGroupCard`；间距、图标、按钮尺寸取 `MapleDimens`，不在页面里另写数值。
- 行组件用 MIUIX 的 `ArrowPreference`／`SwitchPreference`／`BasicComponent`／`SliderPreference`，行首图标用 `SettingsIcon`，行尾状态用 `StatusText` + `MapleTone`。
- 弹窗用 `GlassDialog` + `DialogActions`，面板用 `GlassBottomSheet`，下拉用 `GlassDropdownPreference`。
- 有序的少量选项（如思考强度）用 `SteppedSliderPreference` 拉条，不用下拉。
- 每个会等待或会失败的页面都要有加载态和错误态：`MapleLoadingState`、`MapleErrorState`（带重试）、`MapleInlineError`、`ListEmptyState`。状态必须绑定真实结果，不用固定进度或成功占位。
- 深色与浅色都要成立：颜色只取 `MiuixTheme.colorScheme` 与 `MapleTone`；需要按明暗选位图时读 `LocalMapleDarkTheme`。
- 品牌 Banner 用 `MapleBanner`，位图由 `tools/render_brand_banners.py` 按家族规范渲染，不在应用内重画。

## 触感与动效

- 触感走 `rememberMapleHaptics()`／`rememberHapticClick()`，语义见 `MapleHaptics` 的注释。MIUIX 的 `Switch`、`Slider` 自带触感，不重复触发。外观设置里的触感开关在根主题统一生效。
- 动效规格只取 `MapleMotion`：显隐用 `MapleExpand`，同位内容切换用 `MapleCrossfade`，进度用 `animateMapleProgress`，Lazy 条目用 `mapleAnimateItem()`，尺寸变化用 `mapleAnimateContentSize()`。状态变化不允许硬切。
- 空间量（尺寸、位移、缩放、圆角、进度）用 `MapleMotion.spatial()` 这类阻尼弹簧：可被打断、速度连续，连点或目标连续变化时不顿挫。透明度与颜色用 `standard()`／`fast()`／`exit()` 短缓动。按压用 `maplePressScale` 或 MIUIX `Card` 的 `pressFeedbackType`。
- 不用 `LinearEasing` 和 `snap()` 做界面过渡；匀速只留给循环型指示（加载转圈、扫光）。

## Maple_AI 账户与模型

- 账户会话与推理密钥分开保存、分开使用：会话只打账户接口，推理密钥写入模型服务商后走原有 Provider 链路。
- 界面只通过 `data/account/MapleAccountRepository` 读状态和发起动作，不直接发账户请求，不持有凭据明文。
- 服务端接口需求集中记录在 `docs/MAPLE_AI_BACKEND.md`，新增需求追加到那里，一次沟通。

## 依赖安装

- 每个安装目标都要能表达：未安装、安装中（真实阶段与进度）、已安装、失败（原因）、重试、日志。
- 安装任务由应用级 Store 持有，离开页面不中断、不丢状态；日志来自安装过程的真实输出。

## 构建

- JDK 25、Android SDK 37.2、Gradle Wrapper。提交前至少通过 `./gradlew :app:compileDebugKotlin`；CI 跑 `lintDebug`、`testDebugUnitTest`、`assembleDebug`。
