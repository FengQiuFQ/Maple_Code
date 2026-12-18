# 对话内交互图示

`show_widget` 由模型通过现有工具协议发起，在聊天时间线里显示一张可直接操作的图示卡片：机构运动、受力、几何作图、概率、算法步骤这类“动起来才看得懂”的内容。仅交互式聊天运行开放；悬浮窗语音、定时任务和子代理不发布这个工具。

## 模型何时调用

- 工具始终直接声明（`AgentToolDiscovery` 核心工具），不经过 `tool_search`。工具说明要求模型在讲解物理过程、机构运动、受力与几何关系、函数图像、概率与算法时**主动**调用，用户发来物理、数学或工程题的图片也属于这种情况，不需要用户要求。
- 中文工作指引（`AgentWorkGuidance`）在工具可用且不是角色扮演时追加同样的规则：一两句说明 → 调用工具 → 用文字讲解推导与结论；图示按真实约束建模，整个参数范围都要正确。
- 简单问答、纯数据表格、纯代码交付或用户指定只要文字时不用。图中缺少关键条件先问清。工具职责和 HTML 规范分别放在函数说明和 `widget_code` 属性说明中，每段不超过 1,024 字符。
- 用户要求插入媒体、或讲解确实需要图片/视频时，可使用已知公开 HTTPS 直链。不可编造地址、把私人数据放入地址，或依赖外部脚本完成交互。

## 工具参数

```json
{
  "title": "曲柄滑槽机构",
  "widget_code": "<style>…</style>\n<svg viewBox=\"0 0 340 220\">…</svg>\n<input type=\"range\" min=\"0\" max=\"360\">\n<script>…</script>"
}
```

`title`、`widget_code` 均为必填字符串，分别最多 80 和 48,000 字符。内容为 HTML 片段（style → 结构 → script），兼容单层 HTML 代码围栏和完整文档外壳。快照和复制、导出的代码保留原媒体地址，不存媒体本身。

## 外部媒体

- 每张卡片至多 8 个静态地址（含封面与备选源），支持 `img[src]`、SVG `image[href]` / `image[xlink:href]`、`video[src]`、`video[poster]` 和 `video > source[src]`。仅公开域名 HTTPS 443 直链；网页地址、iframe 播放器、外部 JS/CSS、动态远程地址、srcset 和需要凭据的链接不在支持范围。视频格式由系统 WebView 决定。
- `InlineWidgetMedia` 用已有的 jsoup 识别属性、按源位置替换。离屏检查以占位图片和禁用的视频源运行，零远程请求；只有通过后，聊天展示页才会为本卡片创建 `https://widget.maple.invalid/image/…` 和 `/video/…` 槽位。
- `WidgetMediaLoader` 用独立匿名 OkHttp 客户端请求登记的地址；在实际 DNS lookup 过滤本机、内网和保留地址，逐跳复核至多 3 次重定向。仅 GET，支持单段 Range、206 和 Content-Range。拒绝类型不符的响应；图片限 12 MiB、视频限 128 MiB，流式读取，释放卡片时取消未完成请求。不转发 WebView 的 Cookie、Referer、Authorization 或媒体站的 Set-Cookie。
- 图片随卡宽缩放，视频默认 16:9、保留比例并显示系统播放控件。加载失败时其余交互仍可用，卡片内提示点“重新运行”重试。外链失效不会让模型循环重做图示。

## 宿主文档

`InlineWidgetDocument` 把片段包进固定的宿主页：

- **主题**：`--text --text-2 --text-3 --surface --border --accent --on-accent --accent-soft` 取自当前 MIUIX 配色，另有 `--blue --teal --green --orange --red --purple --pink --gray` 及各自的 `-soft` 色板，深浅色各一套；主题变化时重建 WebView。
- **预置样式**：按钮、滑块（已填充轨道）、下拉、复选、数字输入直接是 MIUIX 风格；`.row .seg .panel .stats .stat .label .value .muted` 辅助类，`button.on`／`aria-pressed` 表示选中。
- **可选设计基础**：`.widget .widget-header .widget-title .plot .controls .control .control-head` 提供紧凑排版，沿用主题的 `--background`、文字、强调色与表面颜色。模型仍可自由生成 HTML、SVG／Canvas 和 JavaScript；样式类没有必填要求、演示类型枚举或固定卡片高度。仅在工具可用时附加简短设计指引，尊重用户指定风格。
- **拖动**：带 `data-drag`、`touch-action:none`、滑块或注册了 pointer/touch 事件的元素，位置上报给原生层；手指按在这些区域时聊天列表不抢滚动。
- **高度**：页面用 ResizeObserver 上报内容高度，卡片用 `mapleAnimateContentSize()` 弹簧过渡，上限 2,400 CSS px；同一条消息、主题、宽度的高度会缓存。筹备提示在原位淡出，大字号和多行提示按内容增高。
- **尺寸交接**：页面同时上报内容高度与 CSS 视口宽度，包含溢出内容与底部边距；原生按 WebView 实际宽度换算物理像素，再交给 Compose 当前密度布局。应用界面缩放和系统密度各用一次，代码、配色、字号或密度改变时不沿用旧高度。
- **追问**：`sendPrompt(text)` 需要在用户真实点击追问按钮时同步调用。原生层还要求最近 1.5 秒内有抬手，每次只消费一次，两次之间至少间隔 2 秒；沿用聊天的建议消息入口和发送状态限制。

## 沙箱

- CSP：`default-src 'none'`，仅内联脚本与样式、data 字体、data/blob 媒体；有外部媒体的展示页额外允许上述两个内部媒体路径。禁用连接、表单、子页面、Worker 和 base URL 覆写。
- WebView：离屏检查和无外链页面设置 `blockNetworkLoads`。含媒体的展示页由 `shouldInterceptRequest` 精确匹配槽位，其他请求返回 403。禁止页面导航、DOM Storage、文件与 content 访问、多窗口、缩放、地理位置和长按菜单；视频播放要求用户操作。
- 部分 WebView 会把 `loadDataWithBaseURL` 的本地内嵌主文档以 `data:` 交给请求拦截器。这一种主框架请求交回 Chromium 解析，避免被 403 替换成错误页、导致自检握手超时；网络主文档、子框架和跳转仍按原规则阻止。
- `alert`／`confirm`／`prompt`／`open`／`print` 换成空实现并记为提醒；渲染进程崩溃只影响本卡片，显示“图示已停止运行”，点“重新运行”重新载入。
- 不新增依赖：只用应用已有的系统 WebView 与 `androidx.webkit`。

## 显示前检查

`InlineWidgetToolExecutor` 在把结果交给模型之前，用私有离屏渲染窗口（与卡片同 CSS 宽度）跑一遍 `Check` 模式的同一份文档：

- 复用 `BrowserLiveSurfaceHost` 的私有 VirtualDisplay + Presentation。WebView 使用该屏的真实 Context、附着到窗口并恢复运行，不再只对一个脱离窗口的 View 调用 measure/layout。无需 Root、Shizuku 或悬浮窗权限，不抢聊天输入焦点。
- ImageReader 使用 mdpi、至多 720 × 720 和两帧缓冲；高密度手机不按物理像素倍增缓冲，帧立即释放，不截图、不落盘。检查结束、取消或失败时释放 WebView、窗口、虚拟屏与 Surface。
- DOM 解析结束即可启动自检，不再等最终 `window.load`；启动幂等，原生 `onPageFinished` 再补一次启动，重复回调不重复测试、不延长截止时间。CSS 变量、Grid/Flex、渐变、SVG、Canvas、内联动画保持支持。

1. 加载代码，捕获脚本错误（行号换算回 `widget_code` 的行号）、未处理的 Promise 拒绝、`console.error`、被沙箱拦截的请求。
2. 自动操作：每个滑块拖到最小、最大再还原，逐项切换下拉，在数字框输入上下限，点击每个复选和按钮；`requestAnimationFrame` 换成定时器，动画也会真正跑起来。
3. 每一步之后扫描坏值：可见文字或 SVG 几何属性里出现 `NaN`、`undefined`、`Infinity` 记为错误，并注明是哪一步引起的。首屏普通说明文字只记提醒，但实时数值、SVG 文字、路径和坐标同样按错误处理。
4. 检查内容是否被裁掉（横向溢出）、是否用了 `position:fixed`、是否什么都没画出来。自动操作在 4.5 秒内收尾；冷启动最多等 15 秒，脚本初始化与交互检查分别有 8 秒预算，总等待上限 31 秒。通过 JS 握手记录实际阶段，不把调用 loadData 当成脚本已执行。

结果：

- 有错误 → `ok=false`、`WIDGET_SCRIPT_ERROR`，附逐条错误（行号、发生在哪一步），**用户看不到这次图示**，模型被要求修正后带完整代码重新调用。失败的尝试只出现在工作过程里。
- 通过 → `ok=true`、`WIDGET_SHOWN`，附离屏高度、控件统计与提醒；模型接着用文字讲解，不重复插卡。有外部媒体时另附 `external_media: {count, checked:false}`。检查确认的是该次离屏脚本表现，不证明数学推导正确或外部媒体已播放。
- 检查不可用、报告残缺、被取消、渲染器退出或超时 → `ok=false`、`WIDGET_UNVERIFIED`，记录未完成的阶段。没有具体脚本错误时，不断言公式、CSS 或脚本有错，也不让模型反复删样式、改公式或重复插卡。展示期脚本或媒体错误在卡片内显示。

## 存储与恢复

- 图示快照（`{"kind":"inline_widget","v":1,"title","code"}`）放在 `ToolStarted` 的 `command` 字段里，IPC 与归档都不截断；复用现有工具活动表，不新增数据库表或 IPC 消息。
- 从识别到工具名起，沿用聊天筹备提示的扫光和计时，显示“Agent 正在筹备演示…”。同一槽位依次显示已接收字符数、离屏检查和加载，收到有效高度且 WebView 首帧可绘制后交叉淡入并弹簧展开；等待首帧超过 8 秒显示重试提示，不切到空白卡片。仅成功状态加载展示 WebView；中断恢复为 Unknown 的记录和失败尝试留在工作过程，不执行其代码或加载媒体。底部操作：重新运行、复制代码。
- 分享长图无法截取 WebView，改为显示图示标题的静态说明；导出 Markdown 时输出标题与完整 `html` 代码块。

## 验证

单元测试（`app/src/test/kotlin/io/github/mangi/eta/agent/widget/`）覆盖参数、媒体声明和重定向、Range、CSP、脚本自检、模型结果、可见目录和时间线。`DynamicToolLoopTest` 用模拟的 OpenAI 兼容、Anthropic、Gemini 调用验证失败再修正只出一张卡；`ConversationMarkdownExporterTest` 验证仅导出成功的代码且围栏正确闭合。模拟协议测试不等于真实模型选工具测试。

设置 `MAPLE_WIDGET_PREVIEW_SRC`（片段目录）与 `MAPLE_WIDGET_PREVIEW_DIR`（输出目录）后运行 `InlineWidgetDocumentTest`，会导出每个片段的浅色、深色显示页与检查页，可用任意 Chromium 内核浏览器打开核对。
