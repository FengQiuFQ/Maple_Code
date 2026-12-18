# Maple_Code

**简体中文** | [English](README_EN.md)

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/banner-dark.png">
    <source media="(prefers-color-scheme: light)" srcset="assets/banner-light.png">
    <img src="assets/banner-light.png" alt="Maple_Code" width="100%">
  </picture>
</p>

![minSdk 33](https://img.shields.io/badge/minSdk-33-3DDC84?logo=android&logoColor=white)
![ABI arm64-v8a](https://img.shields.io/badge/ABI-arm64--v8a-3DDC84)
[![GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue)](LICENSE)

**Maple_Code 是运行在 Android 手机上的 AI Agent。** Agent Loop 在本机运行：它能对话、读写文件、在终端与 Linux 环境里写代码和跑命令，也能操作手机界面、调用系统能力。模型默认由 [Maple_AI](https://mapleai.dev) 提供，也可以接入你自己的模型服务。

支持 Android 13 及以上的 ARM64 设备，基础功能不需要 Root；授予 Root 或启用 LSPosed 后可用后台虚拟屏、更深的个人数据检索和系统入口增强。

## 功能

### Agent 与编程

- **本地 Agent Runtime**：模型回合、工具调用与增量对话记录都在本机完成；支持运行中排队与实时插话（Steer）、对话分支、上下文压缩和断线恢复。
- **文件与终端**：读写文件、代码编辑、搜索与命令执行；Android Shell（普通身份或 Root）与触控 PTY 控制台，支持后台常驻任务。
- **Linux 环境**：Alpine 或 Debian，免 Root 使用 PRoot，Root 设备可用 chroot；安装进度、日志与重试都在应用内完成。
- **并发 Subagent**：在独立上下文中并行运行子任务，内置 `explore`、`coder`、`plan` 模板，也可自定义，并可单独指定模型。
- **定时任务**：单次、周期与 Cron 计划，在后台运行，只在有变化时通知；可以直接在对话里让 Maple_Code 创建和管理。

### 手机操作

- **界面操作**：通过无障碍服务观察屏幕、点击、长按、输入与滑动；Root 或 LSPosed 设备上，跨应用任务可在后台虚拟屏中运行，并可随时预览和接管。
- **系统能力**：日历日程、闹钟与计时器、便签、亮度、音量、勿扰、Wi-Fi、蓝牙、应用冻结等。
- **个人上下文**：按需检索通知历史、日历、位置、短信验证码、通话与通讯录、相册、剪贴板等，按授权分层开放。
- **系统入口**：设为默认数字助理后长按电源键唤起全屏助理浮窗；Android 16+ 支持实时活动；LSPosed 适配机型支持电源键路由与识屏搜索增强。

### 扩展

- **网页**：网页搜索、正文读取，以及可随时接管的内置 Agent 浏览器。
- **AI 生图**：文生图与图生图，结果直接显示在对话中并归档到画廊。
- **记忆、Skills 与 MCP**：`MEMORY.md` 长期记忆；从 GitHub 或 ZIP 安装 Skills；连接 Streamable HTTP、SSE 或本地 stdio MCP 工具，也可将手机工具作为 MCP 服务供电脑调用（[配置说明](docs/MCP.md)）。
- **角色**：创建或导入 PNG / JSON 角色卡，支持用户人设、世界书与独立剧情记忆。
- **语音**：聊天语音输入与回答朗读，识别和播报服务分别配置。
- **数据**：整库备份与恢复、对话导出为 Markdown；界面支持简体中文、繁体中文与英文，深色与浅色主题。

## Maple_AI

- 在应用内登录 Maple_AI 账户后，Maple_Code 会自动创建推理密钥、拉取可用模型并写入「Maple_AI」模型服务商，登录完成即可开始对话。
- 账户会话与推理密钥分开保存：会话只用于账户接口，推理请求走模型服务商链路。
- 不登录也可以使用：在「模型服务商」中添加任意 OpenAI 兼容、Anthropic 或 Gemini 协议的服务商，填写地址与 API Key 即可。

服务地址：<https://mapleai.dev>

## 构建

环境要求：

- JDK 25
- Android SDK 37.2（`platforms;android-37.2`）
- 使用仓库自带的 Gradle Wrapper

```bash
./gradlew :app:assembleDebug
```

产物位于 `app/build/outputs/apk/debug/`。Release 构建从环境变量读取签名配置，流程见 [.github/RELEASING.md](.github/RELEASING.md)。

提交前至少通过 `./gradlew :app:compileDebugKotlin`；CI 运行 `lintDebug`、`testDebugUnitTest` 与 `assembleDebug`。

## 技术文档

- [设备支持与权限边界](docs/ROOTLESS_SUPPORT.md)：免 Root / Root / LSPosed 能力范围与后台运行
- [技术实现](docs/TECHNICAL.md)：设备工具、个人数据检索、浏览器、终端与系统集成
- [Agent Runtime](docs/AGENT_RUNTIME.md)：Agent Loop、Provider、Steer、文件工具与断线恢复
- [语音配置](docs/VOICE.md)：语音识别与语音播报
- [角色功能](docs/CHARACTERS.md)：角色卡兼容、世界书与独立记忆
- [HyperOS 系统入口](docs/HYPEROS_SYSTEM_ENTRY.md)：电源键与识屏搜索适配
- [终端原生组件](docs/TERMINAL_NATIVE.md)：PTY 与 PRoot 原生组件构建
- [界面组件](docs/UI_COMPONENTS.md)：设置与管理页面组件

## 许可证

Maple_Code 以 [GPL-3.0](LICENSE) 发布。

本项目基于开源项目 [Eta](https://github.com/Mangi-11/Eta)（Copyright © 2026 蛮吉 (Mangi-11)，GPL-3.0）开发，Eta 的版权声明与许可证保持不变。许可证全文见 [LICENSE](LICENSE)，第三方组件的版权与许可见 [docs/THIRD_PARTY_NOTICES.md](docs/THIRD_PARTY_NOTICES.md)，应用内「开源许可」页面也可查看。
