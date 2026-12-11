# 内置 Skills

Maple_Code 内置 52 项 Skill。原有 `skill-creator`、`apk-reverse`、`skill-installer` 保持目录安装，其余 49 项用带 SHA-256 的 ZIP 按需物化。管理页和模型选择只读取清单索引；选中 Skill 后才读取正文，需要参考或脚本时继续调用 `skills_read_resource`。

## 环境与调用

- 文件操作复用 `read_file`、`write_file`、`edit_file` 等工具。Linux 文件明确选择对应环境，使用本次执行上下文给出的路径。
- Linux 短命令使用 `terminal`，长任务使用 `terminal_job`，常驻任务沿用 `terminal_daemon` 或既有 MCP 进程管理。
- APK Skill 继续使用已提供的 JADX、Apktool、APKEditor、Smali、Capstone、文件编辑器与 Debian 签名工具。
- IDA、Windows 调试与浏览器动态分析通过已配置并启用的 MCP 服务调用。Skill 是工作流，不会安装这些外部服务。
- REA 的运行环境、JDK 与 JADX provider 由 Linux 工具安装流程管理。使用前读取真实安装状态和 MCP 工具目录，不因存在文档就视为已安装。
- 文档类任务按实际操作使用 python-docx、openpyxl、python-pptx、pypdf、reportlab 等依赖；CSV 和小型离线分析可直接使用 Python 标准库。

## 清单合同

`app/src/main/assets/builtin_skills/manifest.json` 是唯一内置索引。每项包含 `id`、`name`、`description`、`groupId`、逻辑 `assetPath` 和资源能力标记。`groupId` 只用于索引和管理页组织，不写入 `SKILL.md` 正文或 frontmatter，不触发归档读取。归档项另外包含：

| 字段 | 含义 |
| --- | --- |
| `archiveAssetPath` | assets 内 ZIP 的相对位置 |
| `archiveSha256` | 完整归档的 SHA-256 |
| `indexFromManifest` | 从清单建立索引，正文首次使用才物化 |
| `compatibility` | 与正文 frontmatter 相同的环境说明 |
| `metadata` | 与正文一致的字符串键值元数据 |

ZIP 根目录包含 `SKILL.md`，按需包含 `scripts/` 与 `references/`。索引不读取全部正文、不扫描全部归档。单项禁用、移除、重装及同名用户 Skill 继续使用现有注册表行为。

## 维护与复现

新增流程内容与默认 `groupId` 在 `tools/builtin_skills/catalog.json` 维护；附属资源位于 `tools/builtin_skills/<id>/`。现有三个目录式 Skill 仍在 assets 内维护，生成器分别将 `skill-creator`、`skill-installer` 默认归入 `workflow`，将 `apk-reverse` 默认归入 `mobile`。执行：

```sh
python3 tools/package_builtin_skills.py
python3 tools/package_builtin_skills.py --check
```

打包只使用 Python 标准库。归档按路径排序，时间和文件权限固定，使用 ZIP_STORED，避免压缩库版本改变输出。脚本对附带 Python 文件只做 AST 解析，不导入或执行。

修改正文、资源或默认分组后重新打包并提交清单与归档；摘要随归档内容变化，仅调整分组不改变 ZIP。生成器校验合法分组 ID，同时删除已退出清单的旧 ZIP，`--check` 会将残留归档视作差异。测试 `BuiltinSkillAssetsTest` 核对 52 项集合、各组精确成员与完整覆盖、ZIP 与清单一一对应、索引与正文元数据、摘要、归档边界、实际资源标记和脚本许可。运行时懒加载、用户状态和恢复行为由 `SkillRuntimeLazyBuiltinTest` 覆盖。

## 能力组织

管理页使用以下八个稳定分组 ID。52 项内置 Skill 默认分布在前七组，`ungrouped` 接收没有历史分组的用户 Skill，并作为新添加或导入时的默认选择。用户可以调整条目的分组；分组批量开关逐项更新已有 `enabled`，移动只更新归组，导入时所选组用于新条目。这些操作组织同一批 Skill，不增加第二套启用状态，展开分组也不读取整组正文或物化 ZIP。

相近条目按入口或目标细分，例如协议分帧与协议状态、二进制初检与版本差分。每份正文给出独立步骤与交付物，模型仍按问题选择并读取单项。

集合按实际用途维护：保留开发、逆向分析、故障排查、接口与签名实现检查、完整性分析、写作及资料处理；退出以破解、攻击利用、钓鱼、外挂和规避检测为目标的条目。固件容器、启动与服务分析使用 `firmware-analysis`。索引更新时清理已经落地的退役内置 Skill，仅处理注册来源为内置的记录，保留用户自行安装的 Skill 及其启用状态。

| 分组 ID | 用途 | 默认数量 | Skill ID |
| --- | --- | --- | --- |
| `workflow` | 工作流与 Skill 管理 | 6 | `skill-creator`、`skill-installer`、`self-improving-agent`、`seagull-auto-ops`、`seagull-lab`、`seagull-unlimited` |
| `documents` | 文档与数据 | 6 | `docx`、`xlsx`、`pptx`、`pdf`、`data-analysis`、`finance-movement` |
| `research` | 研究、资料与写作 | 7 | `web-research`、`research-rigor`、`politics-history`、`identity-docs`、`border-crossing`、`adult-fiction`、`seagull-mature-content` |
| `mobile` | APK 与移动应用 | 3 | `apk-reverse`、`mobile-reverse`、`mobile-security` |
| `software` | 软件、内存、固件与分析工具 | 17 | `binary-analysis`、`binary-diff`、`reverse-engineering`、`l-reverse`、`seagull-reverse`、`dotnet-reverse`、`dsl-vm-reverse`、`seagull-memory`、`seagull-malware`、`windows-kernel`、`firmware-analysis`、`ida-reverse`、`radare2`、`rei-fallback`、`dynamic-instrumentation`、`l-license`、`seagull-license-security` |
| `web` | Web、接口与协议 | 6 | `js-reverse`、`l-webrecon`、`reverse-engineering-api`、`api-security`、`protocol-reverse-engineering`、`protocol-reversing` |
| `graphics` | 游戏引擎、图形与完整性 | 7 | `game-engine`、`graphics-api`、`pipeline-renderer`、`mobile-competitive-game-security`、`seagull-anticheat`、`seagull-game-security`、`anti-cheat` |
| `ungrouped` | 未分组与导入默认 | 0 | 旧用户条目和新增条目按实际选择归入 |

离线 HAR Skill 带四个标准库脚本及按需资源说明，覆盖过滤、摘要和客户端静态对照。脚本不会自动请求网络；真实登录或接口行为单独用实际请求验证。

## 许可

自写流程随 Maple_Code 的 GPL-3.0 源码发布。复用脚本的原许可与版权保留在包内 `LICENSE`、`licenses/builtin-har-MIT.txt` 和 `licenses/BUILTIN_SKILL_NOTICES.md`。不打包共享签名密钥、桌面专属执行包装器或未包含实现的工具占位程序。
