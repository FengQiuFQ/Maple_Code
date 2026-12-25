# 文本转义 / Text Escape / 文字跳脫

可直接导入 Maple Code 的原创原生插件。无需 npm install、网络访问、网页或额外运行依赖。

1. 在 Maple Code 的插件页导入 `Maple-Text-Escape-1.0.0.tgz` 并启用。
2. 在聊天输入框写入原文，点输入框上方的「文本转义」。该入口读取实际草稿并打开面板。
3. 也可在插件功能入口打开面板，点「编辑原文」使用宿主原生输入弹窗。
4. 选择 JSON 字符串、HTML 实体或 URL 组件的编码/解码，检查结果后点「复制结果」或「插入结果到草稿」。转换本身只更新预览。

每项操作独占一行，使用宿主的通栏原生按钮。面板按会话隔离，重载插件后清空进程内文本。英文、简体中文、繁体中文随宿主语言切换。

## 转换约定

- JSON 编码返回包含首尾双引号的 JSON 字符串；解码仅接受 JSON 字符串，不接受对象或数组。
- HTML 编码处理 `& < > " '`；解码支持 2,125 个带分号的 HTML5 命名实体及十进制/十六进制数字实体。只解码一层；未知名称保持原样；无效的 Unicode 数字实体返回错误。
- URL 使用 `encodeURIComponent` / `decodeURIComponent` 的组件语义。`+` 不当作空格，完整网址的分隔符也会编码。
- 输入最多 500 个 Unicode 字符，与原协议输入弹窗上限一致。超限不截断、不替换已有原文和结果。
- 插入最多 2,000 个 Unicode 字符，较长结果可完整复制。500 字输入的最坏 URL 编码结果为 6,000 字，仍在 8,000 字复制上限内。
- 原生文本效果会规范化回车并删除部分控制字符；若结果会因此改变，插件返回具体错误并保留原文与之前的结果。换行 LF、制表符与 Unicode 文本正常处理。
- 输入弹窗要求非空文本。只含空白的文本可从输入框草稿读取。空字符串解码可预览，原协议复制/插入要求至少一个字符。
- 转换失败保留原文及最近一次成功结果。复制和插入独立触发，转换不会自动覆盖系统剪贴板或发送消息。

## 原协议

`package.json` 声明 `dshGo.v: 1`，补丁由 `dsh.bundle.patch` 指向。
通过 `ctx.inject(['dshGo'], ...)` 注册 `on('read-draft')` 与 `panel('escape')`。
视图使用 `stack`、`text`、`metric`、`actions`；数据通过绑定、`patch` 和真实 feed 刷新。
宿主协商了 v2 `codeBlock` 组件时，视图返回 v2，原文和结果使用显式 `spans` 保留星号、反引号与链接等文本的字面量。否则返回 v1 文本视图。
结果拆成最多三段，每段不超过 2,000 个 UTF-16 单元，拆分保留完整 Unicode 字符；完整复制与原文数据保持不变。
编辑使用宿主协商的原生 `prompt` 扩展（NA v1.5）。未协商该能力的宿主显示从草稿更新原文的操作说明，其余转换、复制、插入仍可使用。

## 开发验证

从仓库根目录执行：

```sh
node --test tools/tests/plugin_escape.test.mjs
```

测试复制插件到临时目录，启动 Maple Code 实际 `plugin_host/host.mjs`，覆盖真实清单、回调、输入弹窗 continuation、六种转换、错误恢复、复制、插入与 feed 版本。
设置 `MAPLE_ESCAPE_PACKAGE_DIR` 为压缩包解压后的 `package` 目录，可对实际分发包运行同一套测试。

读取面板时发送 JSONL 请求：

```json
{"id":1,"op":"init","params":{"locale":"zh-Hans"}}
{"id":2,"op":"invoke","params":{"id":"read-draft","surface":"composer.actions","scope":{"sessionId":"demo"},"context":{"draft":"🍁 & \"text\"\n"},"userGesture":true}}
{"id":3,"op":"view","params":{"id":"escape","scope":{"sessionId":"demo"},"locale":"zh-Hans"}}
{"id":4,"op":"invoke","params":{"id":"escape","surface":"panel","scope":{"sessionId":"demo"},"action":"json-encode","userGesture":true}}
```

第 3 个响应的 `result.view` 是原生视图，`result.data` 是真实原文及结果状态；第 4 个响应返回实际 `patch`，后续 `feed` 的 `rev` 变化后得到同一状态。无需模型输出或模拟网页。
