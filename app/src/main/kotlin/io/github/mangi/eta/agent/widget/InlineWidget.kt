package io.github.mangi.eta.agent.widget

import org.json.JSONObject

/**
 * 模型在对话中插入的交互图示：一段 HTML 片段（SVG / Canvas + 原生 JS），由聊天时间线里的沙箱 WebView 渲染。
 *
 * 参数原样进入工具活动的 `command` 快照，界面、IPC、数据库和导出都从这份快照取标题与代码，
 * 不另建存储；执行端只做校验与沙箱自检，结果写回模型。
 */
internal object InlineWidget {
    const val TOOL_NAME = "show_widget"
    const val MAX_TITLE_CHARS = 80
    const val MAX_CODE_CHARS = 48_000

    /** 仅静态媒体槽被换成本卡片的内部地址。其他外链提前报错，运行时还有 CSP 和请求拦截。 */
    private val externalReference = Regex(
        """(?i)(?:\b(?:src|href|xlink:href|action|poster|data)\s*=\s*["']?\s*(?:https?:)?//)""" +
            """|(?:@import\b)""" +
            """|(?:url\(\s*["']?\s*(?:https?:)?//)""" +
            """|(?:<\s*(?:iframe|object|embed|frame|frameset|base|portal|link)\b)|\bsrcset\s*=""",
    )
    private val documentWrapper = Regex(
        """(?is)<!doctype[^>]*>|</?\s*(?:html|head|body)\b[^>]*>|<meta\b[^>]*>""",
    )
    private val documentTitle = Regex("""(?is)<title\b[^>]*>.*?</title\s*>""")
    private val outerFence = Regex("""(?is)^`{3}(?:html)?[ \t]*\r?\n(.*)\r?\n`{3}$""")

    sealed interface Parsed {
        data class Valid(val spec: InlineWidgetSpec) : Parsed
        data class Invalid(val code: String, val message: String) : Parsed
    }

    fun parse(argumentsJson: String): Parsed {
        val args = runCatching { JSONObject(argumentsJson) }.getOrNull()
            ?: return Parsed.Invalid("INVALID_ARGUMENTS", "arguments must be a JSON object with title and widget_code")
        val title = (args.opt("title") as? String).orEmpty().trim().replace(Regex("\\s+"), " ")
        val rawCode = args.opt("widget_code") as? String
            ?: return Parsed.Invalid("EMPTY_WIDGET", "widget_code must be a string containing HTML")
        if (title.isEmpty()) return Parsed.Invalid("INVALID_TITLE", "title is required")
        if (title.length > MAX_TITLE_CHARS) {
            return Parsed.Invalid("INVALID_TITLE", "title must be at most $MAX_TITLE_CHARS characters")
        }
        if (rawCode.isBlank()) return Parsed.Invalid("EMPTY_WIDGET", "widget_code is empty")
        if (rawCode.length > MAX_CODE_CHARS) {
            return Parsed.Invalid(
                "WIDGET_TOO_LARGE",
                "widget_code has ${rawCode.length} characters; keep it within $MAX_CODE_CHARS by simplifying the widget",
            )
        }
        val code = normalize(rawCode)
        if (code.isBlank()) return Parsed.Invalid("EMPTY_WIDGET", "widget_code has no content after removing document wrappers")
        val media = InlineWidgetMedia.prepare(code)
        if (media == null || externalReference.containsMatchIn(media.html)) {
            return Parsed.Invalid(
                "EXTERNAL_RESOURCE_BLOCKED",
                "Only public HTTPS media links in img src, SVG image href, video src/poster or video > source src are allowed " +
                    "(up to ${InlineWidgetMedia.MAX_LINKS}, no srcset). Inline scripts and styles. No frames, links or remote libraries.",
            )
        }
        return Parsed.Valid(InlineWidgetSpec(title = title, code = code, mediaCount = media.links.size))
    }

    /** 模型偶尔给出完整文档；只剥掉外壳，保留其中的样式、内容与脚本。 */
    fun normalize(code: String): String {
        val trimmed = code.trim()
        val fragment = outerFence.matchEntire(trimmed)?.groupValues?.get(1) ?: trimmed
        val headEnd = fragment.indexOf("</head", ignoreCase = true)
        val content = if (headEnd >= 0) {
            fragment.substring(0, headEnd).replace(documentTitle, "") + fragment.substring(headEnd)
        } else fragment
        return content.replace(documentWrapper, "").trim()
    }
}

internal data class InlineWidgetSpec(
    val title: String,
    val code: String,
    val mediaCount: Int = 0,
)

/**
 * 工具活动 `command` 的唯一格式。版本号让旧记录在格式变化后仍能被识别；
 * 解析失败时界面回退为普通工具行，不渲染未知内容。
 */
internal data class InlineWidgetSnapshot(
    val title: String,
    val code: String,
) {
    fun encode(): String = JSONObject()
        .put(KEY_KIND, KIND)
        .put(KEY_VERSION, VERSION)
        .put(KEY_TITLE, title)
        .put(KEY_CODE, code)
        .toString()

    companion object {
        private const val KIND = "inline_widget"
        private const val VERSION = 1
        private const val KEY_KIND = "kind"
        private const val KEY_VERSION = "v"
        private const val KEY_TITLE = "title"
        private const val KEY_CODE = "code"

        fun of(spec: InlineWidgetSpec) = InlineWidgetSnapshot(spec.title, spec.code)

        /** 执行前的快照：参数不合法时没有可渲染内容，返回 null。 */
        fun initial(argumentsJson: String): InlineWidgetSnapshot? =
            (InlineWidget.parse(argumentsJson) as? InlineWidget.Parsed.Valid)?.spec?.let(::of)

        fun decode(raw: String?): InlineWidgetSnapshot? {
            if (raw.isNullOrBlank() || !raw.trimStart().startsWith("{")) return null
            val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
            if (json.optString(KEY_KIND) != KIND || json.optInt(KEY_VERSION) != VERSION) return null
            val title = json.opt(KEY_TITLE) as? String ?: return null
            val code = json.opt(KEY_CODE) as? String ?: return null
            if (title.isBlank() || title.length > InlineWidget.MAX_TITLE_CHARS ||
                code.isBlank() || code.length > InlineWidget.MAX_CODE_CHARS) return null
            return InlineWidgetSnapshot(title, code)
        }
    }
}
