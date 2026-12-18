package io.github.mangi.eta.agent.widget

import io.github.mangi.eta.agent.model.catalog.AgentToolSchema
import org.json.JSONArray
import org.json.JSONObject

/**
 * 模型可见的 `show_widget` 定义。说明里写清何时主动使用、宿主提供的变量与预置样式、沙箱限制，
 * 让模型不经用户提示也能一次写出可运行、跟随明暗主题的图示；运行检查的错误会作为工具结果返回。
 */
internal object InlineWidgetToolCatalog {
    fun schema(): JSONObject = AgentToolSchema.function(
        name = InlineWidget.TOOL_NAME,
        description = DESCRIPTION,
        parameters = JSONObject().put("type", "object").put("properties", JSONObject()
            .put("title", JSONObject().put("type", "string").put("minLength", 1).put("maxLength", InlineWidget.MAX_TITLE_CHARS)
                .put("description", "Short name of what the widget shows, in the user's language, e.g. \"曲柄滑槽机构\". Shown under the widget."))
            .put("widget_code", JSONObject().put("type", "string").put("minLength", 1).put("maxLength", InlineWidget.MAX_CODE_CHARS)
                .put("description", CODE_GUIDE)))
            .put("required", JSONArray().put("title").put("widget_code")),
    )

    private val DESCRIPTION = """
Show an interactive visual inline. Call directly, on your own initiative, without being asked, when motion or changing parameters explains mechanisms, physics, geometry, functions, probability, data or algorithms better than text. This includes a picture of a physics, math or engineering problem. Clarify unclear constraints first. Also use for requested charts, simulations or media cards. Skip for text-only requests, chat, facts, tables or code deliverables.
Introduce briefly, call show_widget, then explain the controls and conclusion in the user's language. One successful card unless asked for more. Use real formulas, constraints and units over both ends of each slider and full 360° rotations. The app checks controls offline, not external media or scientific accuracy. On ok=false follow next; retry fixable errors with complete corrected HTML. For WIDGET_UNVERIFIED or repeated failure use text. Never paste the widget code into your reply.
    """.trimIndent()

    private val CODE_GUIDE = """
HTML fragment, inline JS last, no Markdown. Free responsive SVG viewBox/HiDPI canvas and layout; natural height. Label controls; update on input. data-drag + pointer events + touch-action:none; animation with pause. sendPrompt(text) only on a follow-up button click.
Prefer host MIUIX controls/classes (see design guidance). Colors: --text --text-2 --text-3 --background --surface --border --accent --on-accent --accent-soft --blue --teal --green --orange --red --purple --pink --gray (also -soft). SVG labels: currentColor. Respect explicit user styling.
Up to ${InlineWidgetMedia.MAX_LINKS} known public HTTPS direct URLs in literal img src/alt, SVG image href, video src/poster or video>source src; video controls playsinline. No invented URLs; work without media. No libraries, fetch, dynamic URLs, external JS/CSS, srcset, links, frames, storage, dialogs or forms. Avoid fixed/vh page sizing.
    """.trimIndent()
}
