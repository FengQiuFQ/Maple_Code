# 第三方声明

## 插件图标

AndroidSVG 1.4，Copyright 2013 Paul LeBeau, Cave Rock Software Ltd.，采用 [Apache License 2.0](./AndroidSVG-Apache-2.0.txt)。

## Eta 上游改编

Maple Code 基于 [Mangi-11/Eta](https://github.com/Mangi-11/Eta)，保留 Eta 作者及贡献者的版权声明，按 GNU General Public License v3.0 分发。2026-12-16 合入的浏览器、手机手势、Linux 终端与模型兼容改动以提交 `2e2b81f55d920a92bc48d6b99aa6991eeaefd9ac` 为追踪基准；具体来源提交和 Maple 适配记录见仓库 `docs/ETA_UPSTREAM_20261216.md`。GPL-3.0 全文随应用保留，完整对应源码在应用关于页的源码链接公开。

## Artseek 应用运行时透视

应用随附 [std-microblock/artseek](https://github.com/std-microblock/artseek) v0.1.2 的 Android ARM64 独立可执行程序，版权为 `Copyright (c) 2026 artseek contributors`，采用 MIT License。感谢 std-microblock 及 Artseek 贡献者。

原始发布程序不作修改，以 `lib/arm64-v8a/libartseek_exec.so` 打包并由独立 Root 子进程运行；其 SHA-256 为 `f74f2de9b7c7c5098e4f69a2902e6a631f6892de277a9cc70d2ce16203574aef`。对应源码提交为 `04e5b62b3f5c6ffaf999c40b89c02f33f98dd3db`。完整版权和 MIT 许可全文保留在本目录 `artseek-0.1.2-MIT.txt`，并可在应用内“开源许可”查看。

## 内置技能

内置技能的独立版权与许可记录见本目录 `BUILTIN_SKILL_NOTICES.md`。离线 HAR 工具的 MIT 许可全文保留在 `builtin-har-MIT.txt` 及对应 Skill 包内。

## 终端原生组件

Eta 的免 Root Linux 后端以独立进程运行 [PRoot](https://github.com/termux/proot)，并静态链接 [talloc](https://talloc.samba.org/) 与 [libandroid-shmem](https://github.com/termux/libandroid-shmem)。PRoot 源码采用 GPL-2.0-or-later；talloc 采用 LGPL-3.0-or-later；libandroid-shmem 采用 BSD-3-Clause。附带的组合 PRoot 可执行程序按 GPL-3.0-or-later 分发，各组件版权与许可证保留。

APK 的 `assets/native-sources` 附带校验过的原始源码，以及从实际构建入口自动生成的脚本、PTY 源码和补丁包；`assets/licenses` 附带许可证全文。构建脚本与说明位于 [终端原生组件](TERMINAL_NATIVE.md)。这些独立第三方程序继续适用各自许可证。

## models.dev 模型目录

Eta 的离线模型目录快照来自 [models.dev](https://models.dev/api.json)，由 `scripts/update-models-dev-catalog.py` 获取原始 JSON 并压缩后随 APK 分发。models.dev 的目录数据和源码采用 [MIT License](https://github.com/anomalyco/models.dev/blob/dev/LICENSE)，版权归 © 2025 models.dev。版权与许可全文随 APK 保存在 [`assets/licenses/models-dev-MIT.txt`](../app/src/main/assets/licenses/models-dev-MIT.txt)。

## 网页正文解析

Eta 使用 [jsoup](https://jsoup.org/) 在本机解析已经下载的 HTML。jsoup 采用 MIT License，版权归 Jonathan Hedley；许可全文随 APK 保存在 [`assets/licenses/jsoup-MIT.txt`](../app/src/main/assets/licenses/jsoup-MIT.txt)。依赖版本以 `gradle/libs.versions.toml` 为准。

Android 标准库兼容使用 [desugar_jdk_libs](https://github.com/google/desugar_jdk_libs) 的 NIO 规格，按 GNU GPL v2 with Classpath Exception 分发，许可全文保存在 [`assets/licenses/desugar-jdk-libs-LICENSE.txt`](../app/src/main/assets/licenses/desugar-jdk-libs-LICENSE.txt)。这些组件保留各自许可证权利。

## 账号身份验证

Eta 使用 [Nimbus JOSE + JWT](https://connect2id.com/products/nimbus-jose-jwt) 校验 OAuth 登录的签名和身份声明。该库由 Connect2id Ltd. 维护，采用 Apache License 2.0；许可全文随 APK 保存在 [`assets/licenses/nimbus-jose-jwt-Apache-2.0.txt`](../app/src/main/assets/licenses/nimbus-jose-jwt-Apache-2.0.txt)。依赖版本以 `gradle/libs.versions.toml` 为准。

## Miuix

Eta 的应用界面使用 [Miuix](https://github.com/compose-miuix-ui/miuix)（采用 [Apache License 2.0](https://github.com/compose-miuix-ui/miuix/blob/main/LICENSE)）。依赖版本以 `gradle/libs.versions.toml` 为准。

## DexKit

Eta 使用 [DexKit](https://github.com/LuckyPray/DexKit) 解析系统应用的 DEX 特征，定位经过混淆的 Hook 目标。依赖版本以 `gradle/libs.versions.toml` 为准，官方发布记录见 [Releases](https://github.com/LuckyPray/DexKit/releases)。

DexKit 的 JVM 接口等非 `Core/` 代码采用 [Apache License 2.0](https://github.com/LuckyPray/DexKit/blob/2.2.0/LICENSE)，`Core/` 原生解析代码采用 [GNU LGPL v3](https://github.com/LuckyPray/DexKit/blob/2.2.0/Core/LICENSE)。Eta 通过官方 AAR 使用其独立原生动态库；上游源码、构建配置与版权声明可在 [官方源码](https://github.com/LuckyPray/DexKit/tree/2.2.0) 获取。这些第三方组件继续适用各自许可证。

## JetBrains Mono

终端界面使用 [JetBrains Mono](https://github.com/JetBrains/JetBrainsMono) 2.304 的无连字版本（Regular、Bold），以字体资源随 APK 分发。该字体采用 SIL Open Font License 1.1，版权归 The JetBrains Mono Project Authors；许可全文随 APK 保存在 [`assets/licenses/jetbrains-mono-OFL.txt`](../app/src/main/assets/licenses/jetbrains-mono-OFL.txt)。

## Material Icons

Eta 的功能图标使用 AndroidX Compose Material Icons 的 Rounded 系列，通过 `material-icons-extended` 依赖提供。图标及其 AndroidX 实现采用 [Apache License 2.0](https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt)，来源见 [Material Design Icons](https://github.com/google/material-design-icons)。

## 应用图标

Eta 的应用图标取材自 Google [AI Edge Gallery](https://github.com/google-ai-edge/gallery) 的应用图标，转换为 VectorDrawable 并保留安全留白，通知图标为其单色变体。AI Edge Gallery 采用 [Apache License 2.0](https://github.com/google-ai-edge/gallery/blob/main/LICENSE)。

## Lucide Atom

思考图标使用 [Lucide Atom](https://github.com/lucide-icons/lucide/blob/main/icons/atom.svg)，以本地 VectorDrawable 资源保存，不依赖 Lucide 图标库。该图标采用 ISC License：

```text
ISC License

Copyright (c) 2026 Lucide Icons and Contributors

Permission to use, copy, modify, and/or distribute this software for any
purpose with or without fee is hereby granted, provided that the above
copyright notice and this permission notice appear in all copies.

THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES
WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF
MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR
ANY SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES
WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN
ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF
OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE.
```

## Android Hidden API Bypass

Eta 使用 [Android Hidden API Bypass](https://github.com/LSPosed/AndroidHiddenApiBypass) 应用用户选择的预测性返回设置。该库采用 [Apache License 2.0](https://github.com/LSPosed/AndroidHiddenApiBypass/blob/main/LICENSE)。

## Lobe Icons

模型与提供商品牌图标来自
[Lobe Icons](https://github.com/lobehub/lobe-icons) 的
`@lobehub/icons-static-avatar` 1.13.0。原始 1280×1280 WebP 素材在不改变颜色和比例的前提下，无损缩放为 128×128 后随 Eta 本地打包。

| Eta 资源 | Lobe Icons Avatar |
| --- | --- |
| `provider_logo_openai.webp` | `openai.webp` |
| `provider_logo_anthropic.webp` | `anthropic.webp` |
| `provider_logo_bailian.webp` | `bailian.webp` |
| `provider_logo_deepseek.webp` | `deepseek.webp` |
| `provider_logo_kimi.webp` | `kimi.webp` |
| `provider_logo_mimo.webp` | `xiaomimimo.webp` |
| `provider_logo_minimax.webp` | `minimax.webp` |
| `provider_logo_stepfun.webp` | `stepfun.webp` |
| `provider_logo_siliconflow.webp` | `siliconcloud.webp` |
| `provider_logo_openrouter.webp` | `openrouter.webp` |
| `model_logo_claude.webp` | `claude.webp` |
| `model_logo_qwen.webp` | `qwen.webp` |
| `model_logo_zai.webp` | `zai.webp` |
| `model_logo_chatglm.webp` | `chatglm.webp` |
| `model_logo_gemini.webp` | `gemini.webp` |
| `model_logo_gemma.webp` | `gemma.webp` |
| `model_logo_grok.webp` | `grok.webp` |
| `model_logo_meta.webp` | `meta.webp` |
| `model_logo_mistral.webp` | `mistral.webp` |
| `model_logo_doubao.webp` | `doubao.webp` |
| `model_logo_hunyuan.webp` | `hunyuan.webp` |
| `model_logo_yi.webp` | `yi.webp` |

Lobe Icons 使用 MIT License：

```text
MIT License

Copyright (c) 2023 LobeHub

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

OpenAI、Anthropic、Claude、阿里云百炼、Qwen、DeepSeek、Kimi、Xiaomi MiMo、MiniMax、StepFun、Z.ai、ChatGLM、Gemini、Gemma、Grok、Meta、Mistral、豆包、混元、Yi、硅基流动和 OpenRouter 的名称、图标及其他品牌标识归各自权利人所有。Eta 展示这些图标仅用于准确标识用户正在配置的模型服务，不表示这些厂商对 Eta 的赞助、认可或合作关系。OpenAI 图标的使用还应遵循其[品牌规范](https://openai.com/brand/)。

## 可选语言运行时

Eta 不把 uv 或 Node.js 打包进 APK。用户主动安装对应 profile 时，Eta 下载当前固定的最新正式版制品；Debian 使用 Node.js 官方 Linux glibc 发行包，Alpine 使用其稳定仓库中的 `nodejs-current`，uv 按所选发行版下载官方 glibc 或 musl 制品。

| 工具 | 来源 | 许可证 |
| --- | --- | --- |
| uv / uvx | [astral-sh/uv](https://github.com/astral-sh/uv) | Apache License 2.0 / MIT |
| Node.js / npm / npx | [nodejs/node](https://github.com/nodejs/node) | MIT 及发行包内第三方许可证 |

## 可选 APK 分析工具

Maple_Code 在“APK 分析”安装档案中提供下列工具；Java 制品从固定官方 Release 下载并校验大小与 SHA-256，原生命令和 Python 依赖由当前发行版安装，保留各自许可证：

| 工具 | 来源 | 许可证 |
| --- | --- | --- |
| JADX | [skylot/jadx](https://github.com/skylot/jadx) | Apache License 2.0 |
| Apktool | [iBotPeaches/Apktool](https://github.com/iBotPeaches/Apktool) | Apache License 2.0 |
| APKEditor | [REAndroid/APKEditor](https://github.com/REAndroid/APKEditor) | Apache License 2.0 |
| Capstone / cstool | [capstone-engine/capstone](https://github.com/capstone-engine/capstone) | BSD 及项目内第三方许可证 |
| smali / baksmali | [google/smali](https://github.com/google/smali) | BSD 3-Clause License |

JADX 的发行包许可证随所需 CLI 文件一并保留；Apktool、smali 与 baksmali 的许可证和第三方声明保留在各自 JAR 制品中，APKEditor 的许可证另存于 `licenses/APKEditor-LICENSE` 并随工具安装。Capstone 在 Debian 使用原生 cstool，在 Alpine 使用 Python 绑定及应用维护的命令入口。发行版安装的 Android 工具、binutils、Python 与 Capstone 继续保留各包的版权与许可文件。Maple_Code 不对这些工具重新授权。

GitHub 的实际制品域名不可达或较慢时，安装器可能通过 `gh-proxy.com` 请求同一个公开 Release URL；Node.js 制品可能先通过 `cdn.npmmirror.com` 请求。下载入口会获知用户的网络地址及所请求的公开制品；Eta 不向其发送账号、Cookie、API Key 或其他 Eta 数据，并在落盘前继续校验内置的官方制品大小与 SHA-256。不希望使用下载入口的用户可以不安装对应可选档案。

## 内置本地分析运行时

Maple_Code 可在用户选定的 Linux 环境中安装并运行 REA 6.10.1 与 JADX headless MCP 0.7.1。REA 的 MIT 许可证、完整第三方声明与 `licenses/` 目录随运行时归档保留；JADX headless MCP 的 Apache-2.0 许可证随已校验的 JAR 制品保留。运行时归档只使用已固定 SHA-256 的制品，不执行归档中的安装脚本。

## 设备标识接口

Android_CN_OAID 4.2.17 用于读取厂商开放设备标识，按 Mulan PSL v2 分发；许可证全文随应用保存在 `Android_CN_OAID-MulanPSL-2.0.txt`。固定 AAR 的 SHA-256 为 `505a052f4aa7cafa669e6655a3cf2f540981fccaed22628f74b05cdc49978e26`。

该接口所需的厂商配套组件保留官方 AAR 原始内容及版权声明，各组件适用其官方 SDK 条款：

| 组件 | 官方制品 | SHA-256 |
| --- | --- | --- |
| Huawei ads-identifier 3.4.62.300 | [Huawei Maven](https://developer.huawei.com/repo/com/huawei/hms/ads-identifier/3.4.62.300/ads-identifier-3.4.62.300.aar) | `12f9dce5b3f7449069c24a75944c0f2e873c19cf35e9b400665bd79abceaac7d` |
| Honor ads-identifier 1.0.2.301 | [Honor Maven](https://developer.hihonor.com/repo/com/hihonor/mcs/ads-identifier/1.0.2.301/ads-identifier-1.0.2.301.aar) | `545a423c9eff6e113262a2e4219ee7797d0bfdbd7fdfda5391615b2e42a9d529` |

## 原生插件协议与宿主

原生插件清单、回调与文件选择使用 dsh-Go v2.3.3 的 Bridge 0.5.0 原生协议模块，适配为独立进程。协议及视图实现参考其 plugin-kit。版权归 DSH-TUI (ccch1mneyyy)，两份 MIT 许可正文随应用提供：`dsh-go-bridge.txt`、`dsh-go-plugin-kit-MIT.txt`。插件包本身由用户安装，版权和许可见各包声明。

## 主题包格式

Maple_Code 的主题商店读取 FinaSU 与 SukiSU Nova 的主题包和主题目录，相关代码改编自下列项目，适用 GNU General Public License v3.0：

| 项目 | 改编内容 | 许可证 |
| --- | --- | --- |
| [LyraVoid/FinaSU](https://github.com/LyraVoid/FinaSU) | `.fpt` 主题包容器（AES-CBC 加密的平铺 ZIP）、theme.json 字段语义与导入默认值、主题目录字段与地址改写规则 | [GPL-3.0](https://github.com/LyraVoid/FinaSU/blob/master/LICENSE) |
| [SukiSU-Nova/SukiSU-Nova](https://github.com/SukiSU-Nova/SukiSU-Nova) | `.sukisu` 主题包容器（`SKTH` + AES-GCM）、格式 1–6 的 theme.json 字段语义、`catalog.json` 目录与匿名设备访问协议 | [GPL-3.0](https://github.com/SukiSU-Nova/SukiSU-Nova/blob/main/LICENSE) |

改编代码位于 `app/src/main/kotlin/io/github/mangi/eta/data/theme/`，各文件开头注明来源。两种容器格式中的密钥是公开的文件格式常量。主题包本身的版权归各自作者所有，按商店条目标注的许可证使用。
