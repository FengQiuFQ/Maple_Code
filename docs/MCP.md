# MCP 接入与本机服务

## 手机内接入工具

在「MCP 服务器」添加连接时，选择传输方式：

- **Streamable HTTP**：单个 HTTP 端点，支持 JSON 与 SSE 响应。自动协商已有的现代无状态协议或旧版初始化/会话协议。
- **本地 stdio**：在已有 Linux 环境启动命令，以标准输入输出交换 JSON-RPC；参数、环境变量、工作目录和进程日志使用同一份配置。
- **SSE（兼容）**：兼容旧式 HTTP+SSE 服务器。GET 接收 endpoint 与 message 事件，POST 发送请求，按请求 ID 配对结果。同一连接支持连续调用；有副作用的调用不会自动重发。

三种传输共用工具发现、参数定义、启用开关、执行器和对话内结果显示。SSE endpoint 必须与配置地址同源，连接关闭会取消等待中的请求。

## 对话中的 `/` 引用

- `/skill` → 已启用 Skill 的可搜索二级面板；点击插入 `[skill:精确ID]`。也支持直接输入 `/skill:精确ID` 或 `/Skill名称`（完整单词）。发送时读取正文，只投影到当前模型请求，不覆写草稿或历史。
- `/mcp` → 已启用服务器的二级面板；点击插入 `[mcp:服务器ID]`。运行时按精确 ID 解析被冻结的可用工具，不更改全局服务器/工具开关。所选服务器优先进入本轮工具预算。
- `/tool` → 实际可调用的具体工具（含 MCP 工具），点击插入 `[tool:工具名]`。模型获得真实参数定义并经原执行器调用；选择本身不执行没有参数的空调用。
- `/phone` → 与附件菜单的手机操控按钮共用引用逻辑。菜单不包含设置页路由。

面板保留输入焦点，单行条目高 40dp，整体上限 240dp。位置同时以输入器、系统栏和当前键盘边界约束；显隐只改变透明度和缩放，不在弹窗展开时反复改变窗口高度。

## 把手机作为 MCP 服务

从「MCP 服务器 → 本地 MCP 服务」开启。默认关闭，默认只监听本机；可在同一页开启局域网、修改端口、选择工具分组、复制令牌和客户端配置。只开放本地工具，不转发远程 MCP、模型密钥或账户会话。

电脑可使用 `adb forward tcp:8790 tcp:8790` 连接手机默认端口，再使用页面给出的 Bearer 令牌访问 `http://127.0.0.1:8790/mcp`。若端口被占用，以页面显示的实际端口为准。开启局域网后使用页面显示的局域网地址。

服务端与 ETA 的同源流程一致：Streamable HTTP、初始化会话兼容、工具分组、系统通知确认、前台运行通知、停止按钮和最近 24 小时的调用记录。工具结果支持文本与图片。外部调用和本地对话共用屏幕操作协调器；停止服务取消外部调用并释放它持有的屏幕操作权。

## 对照来源与验证

- 服务端移植依据：[ETA 本地 MCP 服务提交](https://github.com/Mangi-11/Eta/commit/39f42ca2246147d3e066712f13769b0939931573)，并对照后续服务生命周期和配置页实现，适配本项目原有细粒度工具与 MIUIX/Maple 组件。保留仓库 GPL-3.0 许可证与版权声明。
- 传输选项参考：[RikkaHub MCP 配置](https://github.com/rikkahub/rikkahub/blob/master/app/src/main/java/me/rerere/rikkahub/data/ai/mcp/McpConfig.kt)。
- 协议依据：[MCP 传输规范及 SSE 兼容流程](https://modelcontextprotocol.io/specification/2025-11-25/basic/transports)。不把模型 Provider 的聊天 SSE 流当作 MCP 旧式 SSE 传输。

回归入口：`SlashMenuTest`、`SlashCommandsTest`、`AgentPromptProjectionTest`、`McpSseClientTest`、`McpServerDispatcherTest`、`McpServerForegroundServiceTest`、`McpServerToolPolicyTest` 及原有 HTTP/stdio 测试。
