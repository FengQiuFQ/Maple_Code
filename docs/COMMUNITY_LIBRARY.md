# 社区库：提示词库与 Skill 库

Maple Code 的提示词库和 Skill 库各是一个公开 GitHub 仓库，应用内可以浏览、下载、投稿、维护和审核。

| 库 | 仓库 | 应用入口 | 内容协议 |
| --- | --- | --- | --- |
| 提示词库 | [FengQiuFQ/Maple_Prompts](https://github.com/FengQiuFQ/Maple_Prompts) | 设置 → 对话与上下文 → 提示词 | CC0 1.0 |
| Skill 库 | [FengQiuFQ/Maple_Skills](https://github.com/FengQiuFQ/Maple_Skills) | 设置 → 扩展与自动化 → Skills → Skill 库 | 原创 CC0 1.0；第三方按包内 MIT / Apache-2.0 等原许可 |

## Skill 目录与工程工作流

2026-12-15 扩充快照为 82 项，包含 Superpowers 15 个子 Skill、Ponytail 7 个子 Skill，以及开发、文档、数据处理、翻译、学习和手机任务工具。实际列表以远端索引为准；完整用途与直接引用名称见 [Skill 目录](https://github.com/FengQiuFQ/Maple_Skills/blob/main/CATALOG.md)。

- 套件沿用现有 `coding` 场景与可搜索标签，不另建设置页面或业务状态。
- 安装后可以直接输入 `/superpowers`、`/superpowers-tdd`、`/ponytail-review` 等精确 ID，或通过 `/skill` 的二级面板选择。正文由现有 Skill 解析、加载和引用投影链路读取。
- 导入包保留脚本、参考资料、固定来源提交、许可证及改动记录。宿主专属工具映射到 Maple Code 当前可用工具；桌面插件的 hooks、band 和 board 不随 Markdown Skill 包安装。
- 外部账户、API 密钥、浏览器和构建工具链按各条目的真实前提配置；目录兼容性不等于这些外部服务已经运行验收。
- 扩充仅更新独立的 `Maple_Skills` 仓库；应用刷新在线库即可获取，不需要重新打包 APK。

库仓库的 GitHub Actions 在生成线上 `index.json` 前，先校验目录、资源、来源哈希和辅助脚本，再固定检出 3.0.5 正式源码，逐包验证实际元数据解析、ZIP 安装、正文与文本资源读取，以及三种引用输入。检查失败时保持旧索引，不发布未验收列表。

## 应用内结构

- `data/library/`：数据层。
  - `CommunityLibraryStore` 是应用级单例，持有 GitHub 账号、两个库的索引、我的投稿、待审核队列和本地保存的提示词。写操作在它自己的作用域里运行，离开页面不会中断。
  - `LibraryRemote` 负责 GitHub 读写：读索引和文件，fork 后提交并发起合并请求，查询投稿状态和审核队列。
  - `LibraryDocuments` 负责格式：提示词文件的解析、渲染和校验；`SKILL.md` 头信息解析和目录校验。规则与仓库里的 `scripts/library.py` 一致。
  - `GitHubAccount` 实现设备授权（Device Flow）。令牌用 Android Keystore 加密保存。
- `ui/screens/prompts/`：提示词页，分三个分段。
  - 「系统提示词」：编辑方式和记忆页相同（预览 / 编辑）。
  - 「提示词库」：浏览库里的提示词。
  - 「我的」：本地保存的提示词、GitHub 账号、我的投稿、我发布的条目、待审核队列。
- `ui/screens/library/`：Skill 库页面，以及两个库共用的列表、面板和任务卡片。
  - 安装 Skill 时先把下载的文件打成 ZIP，再交给 `AgentSkillsStore.installSkillArchive`。
  - 之后的流程和 Skills 页导入本地 ZIP 完全相同：装入同一个分组，同名 Skill 弹出同一个替换确认，结果用同一个通知。

索引优先通过 GitHub contents API 读取；固定提交的文件在大陆优先走已有公开下载加速，失败后按候选源重试。文件按索引内固定提交下载，逐个核对大小与 SHA-256；验证通过才计入真实下载进度。

## 投稿与审核规则

两个仓库共用同一份 `scripts/library.py`，行为由各自根目录的 `library.json` 决定：

| 字段 | 提示词库 | Skill 库 | 含义 |
| --- | --- | --- | --- |
| `owner_updates` | `auto` | `review` | 作者修改自己的条目时，校验通过后是否自动合并 |
| `issue_submissions` | `true` | `false` | 是否接受 Issue 表单投稿 |

- **新投稿**：先自动校验，通过后加 `needs-review` 标签，等维护者审核；未通过加 `needs-changes`，原因写在自动审核评论里。
- **作者删除自己的条目**：两个库都在校验通过后自动合并。
- **作者修改自己的条目**：提示词库自动合并；Skill 库需要重新审核。
- **退回后修改**：在应用里点「修改后重新提交」，改动推送到原来的分支，合并请求不变，会重新校验。
- **维护者审核**：仓库有 push 权限的账号在「我的」分段会看到「待审核」，可以在应用里通过并合并、退回修改或关闭。退回和关闭必须写说明，说明会作为评论发在 GitHub 上，投稿人在应用里也能看到。

## 配置 GitHub 登录

浏览和下载不需要登录。投稿、维护和审核需要 GitHub OAuth App 的 Client ID：

1. 在 GitHub 的 Settings → Developer settings → OAuth Apps 新建应用，并勾选 **Enable Device Flow**。Callback URL 填仓库主页即可，设备授权用不到它。
2. 把 Client ID 交给构建。Client ID 是公开标识，不是密钥；应用里不放任何写权限令牌。以下三种方式任选：
   - 环境变量 `MAPLE_GITHUB_CLIENT_ID`；
   - 本地构建：仓库根目录的 `maple.local.properties`，内容为 `MAPLE_GITHUB_CLIENT_ID=...`（该文件已在 `.gitignore` 中）；
   - CI：在 GitHub 仓库的 Actions variables 里添加 `MAPLE_GITHUB_CLIENT_ID`，`pr-check` 和 `android-release` 两个工作流会读取它。
3. 没有配置时，账号卡片显示「这个版本没有配置 GitHub 登录」，浏览和下载不受影响。

授权申请的权限范围是 `public_repo`，用于 fork 库仓库、推送分支和发起合并请求。

## 仓库侧设置

为库仓库做一次性设置：

- 创建标签：`owner-update`、`needs-review`、`needs-changes`、`accepted`、`submission`。其中 `accepted` 和 `submission` 只有提示词库用。
- Actions 的默认令牌权限设为只读，每个工作流在文件里声明自己需要的权限。
- 开启合并后自动删除分支（delete branch on merge）。
- 首次推送后手动运行一次 `build-index` 工作流，生成 `index.json`。
