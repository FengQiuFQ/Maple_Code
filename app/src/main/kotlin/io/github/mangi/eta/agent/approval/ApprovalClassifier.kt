package io.github.mangi.eta.agent.approval

import io.github.mangi.eta.agent.mcp.isMcpToolName
import io.github.mangi.eta.agent.plugin.isPluginToolName
import org.json.JSONObject

/** 工具调用到确认类别的映射；不依赖 Android，便于单元测试。 */
internal object ApprovalClassifier {
    data class Classified(val category: ApprovalCategory, val phoneKind: PhoneActionKind? = null)

    private val OBSERVE = setOf("observe_screen", "runtime_inspect", "get_clipboard", "set_clipboard", "release_gui")
    private val WAIT = setOf("wait", "wait_for_text", "wait_for_package", "present_to_user")
    private val OPEN_APP = setOf("launch_app", "open_uri")
    private val TAP = setOf("tap", "tap_area", "tap_element", "long_press", "long_press_element")
    private val SCROLL = setOf("swipe", "scroll", "scroll_element")
    private val INPUT = setOf("type_text", "input_text", "replace_text", "clear_text", "paste_text")
    private val FILE_WRITE = setOf("write_file", "edit_file")

    val phoneToolNames: Set<String> = OBSERVE + WAIT + OPEN_APP + TAP + SCROLL + INPUT + setOf("press_key", "open_system_panel")

    /**
     * 返回 null 表示该调用不需要确认，也不属于手机任务。
     * [isCustomLinuxTool] 判断自定义 Linux 工具（它们本质是终端命令）。
     */
    fun classify(name: String, args: JSONObject, isCustomLinuxTool: (String) -> Boolean = { false }): Classified? {
        phoneKind(name)?.let { return Classified(ApprovalCategory.PHONE, it) }
        return when {
            name in FILE_WRITE -> Classified(ApprovalCategory.FILE_WRITE)
            name == "terminal" -> {
                val action = args.optString("action").ifBlank { "exec" }
                if (action == "exec" && args.optString("command").isNotBlank()) Classified(ApprovalCategory.TERMINAL) else null
            }
            name == "terminal_job" || name == "terminal_daemon" ->
                if (args.optString("action") == "start") Classified(ApprovalCategory.TERMINAL) else null
            isMcpToolName(name) || isPluginToolName(name) -> Classified(ApprovalCategory.MCP)
            isCustomLinuxTool(name) -> Classified(ApprovalCategory.TERMINAL)
            else -> null
        }
    }

    fun phoneKind(name: String): PhoneActionKind? = when (name) {
        in OBSERVE -> PhoneActionKind.OBSERVE
        in WAIT -> PhoneActionKind.WAIT
        in OPEN_APP -> PhoneActionKind.OPEN_APP
        in TAP -> PhoneActionKind.TAP
        in SCROLL -> PhoneActionKind.SCROLL
        in INPUT -> PhoneActionKind.INPUT
        "press_key" -> PhoneActionKind.KEY
        "open_system_panel" -> PhoneActionKind.SYSTEM_PANEL
        else -> null
    }

    /** 这一步是否本身就带有提交含义：输入后回车提交、按回车键。 */
    fun submitsByArguments(name: String, args: JSONObject): Boolean = when (name) {
        "type_text" -> args.optBoolean("submit", false)
        "press_key" -> args.optString("button").equals("ENTER", ignoreCase = true)
        else -> false
    }

    /** 给确认卡与通知显示的“要做的事”：命令、路径或 MCP 工具名，原样不改写。 */
    fun detailFor(category: ApprovalCategory, name: String, args: JSONObject): String = when (category) {
        ApprovalCategory.FILE_WRITE -> args.optString("path")
        ApprovalCategory.TERMINAL, ApprovalCategory.ANDROID_SHELL ->
            args.optString("command").ifBlank { name }
        ApprovalCategory.MCP -> name
        ApprovalCategory.PHONE -> name
    }
}
