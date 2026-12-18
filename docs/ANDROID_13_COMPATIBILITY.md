# Android 13 兼容

最低安装版本调整为 API 33，继续使用同一个 ARM64 APK。compileSdk 37.2、targetSdk 37、MIUIX 版本、数据库结构、Agent Loop 和模型工具协议保持现有配置。适配集中于系统调用，不新增运行引擎或原生库副本。

## 系统边界

| 链路 | Android 13 | Android 14 及以上 |
| --- | --- | --- |
| 执行、MCP、本地对话前台服务 | 无类型前台服务，保留通知和停止入口 | 保留 specialUse 类型 |
| 返回对话 | 系统原有 PendingIntent 交接 | 保留按系统版本选择的显式后台启动模式 |
| 图片、历史、结果 IPC | AndroidX BundleCompat，避开 API 33 的 Parcelable 类型读取缺陷 | 由同一兼容入口调用系统接口 |
| 主屏截图 | 临时隐藏自有浮层，等待两帧后整屏捕获，完成或异常后恢复透明度 | 保留逐窗口排除与合图 |
| 排除入口窗口 | 尚未离开的入口窗口不交给整屏截图 | 保留窗口级排除 |
| 无障碍保护控制 | signature 权限 + immutable PendingIntent 的系统创建者 UID/包名 + 协议校验 | 保留广播发送者身份校验 |
| 受信任虚拟屏 | 旧版 DisplayManager 创建接口，保留触摸、独立显示组、常解锁、键盘隐藏 | 保留 VirtualDisplayConfig、独立焦点和不抢焦点标志 |
| 框架虚拟屏焦点 | 在已有 system_server Hook 内，仅对本应用登记的虚拟屏保持各自焦点，遍历完成后只发布用户屏幕的最终顶层焦点 | 不安装旧版焦点兼容 Hook |
| MCP 设置页 | 保留现有无障碍注入触摸拦截；节点敏感标记按系统能力调用 | 保留数据敏感标记与触摸拦截 |
| 浏览器、UI、Skill/MCP 协议 | 沿用现有实现和 WebView 能力检测 | 沿用现有实现 |

Android 13 的系统没有 Android 14 的独立焦点标志。API 33 后台屏现改走应用内创建及实际启用的 system_server 焦点 Hook：创建时校验 Hook 安装结果和 ROM 焦点遍历结构，仅 Root／shell 的路径不再仅凭 TRUSTED 标志被接纳为已隔离画布。普通主屏操控保留；Android 14+ 的 Root、Shizuku、内置无线调试和框架路径继续校验完整焦点标志。此处修正的是准入与隔离逻辑，未给 Android 13 宣称具备原生独立焦点。接入流程与待验收项见 `VIRTUAL_DISPLAY.md`。

旧版框架焦点遍历依据 AOSP Android 13 `RootWindowContainer.updateFocusedWindowLocked` 的更新顺序：保留非本应用显示器的原生优先级与按进程登记，只对本应用的显示器单独取得窗口焦点，最终只发布一次顶层焦点；不先执行原生整轮再恢复，从而避免把临时 Agent 焦点先发送给输入系统、策略和无障碍控制器。ROM 所需字段/方法会在状态变化前解析，缺失时保留原生遍历。对照源码：`https://android.googlesource.com/platform/frameworks/base/+/android-13.0.0_r1/services/core/java/com/android/server/wm/RootWindowContainer.java`。

## 原生与安装包

沿用现有 PTY、PRoot、loader 和 Artseek，不打包第二份程序。2026-12-17，以 NDK 29 的 API 33 系统库检查已打包文件的强引用动态符号（含符号版本）：Artseek 150、PTY 32、PRoot 153、loader 0，全部存在对应导出。这项检查验证链接依赖，不替代执行、内核及 ART 自检。

复核命令（不进行编译）：

```sh
python3 -B scripts/check-native-compatibility.py --ndk "$ANDROID_NDK_HOME" --api 33
```

保持现有 arm64-v8a 过滤、Release R8 与资源收缩。没有新增生产依赖或大型资源；最终 APK 体积以云端签名包对比为准。

## 回归与验收

测试通过现有服务、截图、IPC 和启动入口执行；系统矩阵以 API 33/34/36 为主，启动交接另覆盖 API 35。

- `TaskForegroundServiceTest`：真实 Service 的前台通知、系统版本对应的类型。
- `McpServerForegroundServiceTest`：本地服务端口、专属前台宿主、停止及凭据不进入通知。
- `MainActivityLaunchRequestsTest`：PendingIntent 返回正确会话及启动模式。
- `AccessibilityScreenshotRoutingTest`：截图接口选择、转换后的像素交付、转换异常与空位图的真实错误码、取消后的晚到位图回收、原始错误、入口窗口排除与回调释放。
- `AgentScreenshotOverlaysTest`：捕获期间透明度、完成/异常恢复、准备超时不截图、中断标志保留、失败后再次捕获、新版系统不隐藏。
- `AccessibilityControlIdentityTest`：真实 PendingIntent 的创建者校验，拒绝缺失、可变和其他应用凭据。
- `VirtualDisplayPlatformTest` / `CanvasRoutingPolicyTest`：真实虚拟屏创建/回收、几何与 Surface 保留、平台标志与新版严格校验。
- `LegacyVirtualDisplayFocusTest`：执行实际遍历适配器，检查窗口焦点、各系统焦点路由的完整发布记录、通知失败时令缓存失效并重新发布（包括回到原显示器）、按进程登记、其他显示器优先级、无关/不支持布局保留原生路径。
- `AgentRuntimeScreenOnTest`：运行、暂停、继续、取消与 WakeLock 释放。
- `AgentRuntimeSteeringWireTest`：纯图片插话、嵌套描述符所有权、事件及恢复。
- `AgentApprovalGatePhoneExecutionTest`：锁屏后继续、手机总开关关闭时停止。

2026-12-17：已完成源码和测试编写，静态原生符号检查通过。按照当前工作安排，尚未启动 Gradle、本地/云端构建或 Android 设备回归；没有将这些项目记作验证通过。

同日复核修正整屏截图转换异常及空位图的回调边界、浮层等待超时/中断的真实失败语义，并去掉旧版焦点处理中“先切走再恢复”的中间副作用；焦点通知失败时令缓存失效，避免原生回退或下次遍历跳过尚未完成的路由通知。Kotlin 语法解析器已检查全部 1602 个源码/测试文件，零语法错误；该项只解析语法，不包含类型检查或执行测试。

收到构建通知后，CI 执行 `:app:compileDebugKotlin :app:lintDebug :app:testDebugUnitTest :app:assembleDebug`。设备至少检查 API 33 和一个新版系统：冷启动/恢复、语言/主题、图片与插话、Browser Use、Rootless GUI 截图/手势、Root 与框架各自的虚拟屏焦点/键盘/锁屏、Linux/PTY、MCP 入站/出站、语音和 Artseek 自检。
