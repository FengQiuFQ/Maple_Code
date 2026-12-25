package io.github.mangi.eta.agent.model

import org.json.JSONException
import org.json.JSONObject

/** 屏幕观察工具在模型 schema、执行器与运行轨迹之间共享的默认合同。 */
internal object AgentScreenObservationContract {
    const val DEFAULT_INCLUDE_SCREENSHOT = false
    const val DEFAULT_INCLUDE_UI_TREE = true
    const val DEFAULT_MAX_NODES = 60
    const val MIN_MAX_NODES = 1
    const val MAX_MAX_NODES = 120
    const val DEFAULT_MAX_TEXT_LENGTH = 512
    const val PREVIEW_TEXT_LENGTH = 120
    const val MAX_TEXT_LENGTH = 16_000

    data class Options(
        val includeScreenshot: Boolean,
        val includeUiTree: Boolean,
        val maxNodes: Int,
        val index: Int? = null,
        val textWindow: TextWindow = TextWindow(),
    )

    /** offset 和长度均按 Unicode 码点计，同一节点的 text 与 desc 共用分页位置。 */
    data class TextWindow(val limit: Int = DEFAULT_MAX_TEXT_LENGTH, val offset: Int = 0)

    fun maxTextLengthSchema(): JSONObject = JSONObject().put("type", "integer")
        .put("minimum", 1).put("maximum", MAX_TEXT_LENGTH)
        .put("description", "每段 text 和 desc 的字符上限。整树默认 $DEFAULT_MAX_TEXT_LENGTH，受总预算限制；单节点默认 $MAX_TEXT_LENGTH。")

    fun offsetSchema(): JSONObject = JSONObject().put("type", "integer").put("minimum", 0)
        .put("description", "单节点从第几个 Unicode 码点开始，默认 0。按 next_offset 续读，直到不再返回该字段。")

    fun textWindow(arguments: JSONObject, single: Boolean): TextWindow {
        val limit = arguments.integer("max_text_length") ?: if (single) MAX_TEXT_LENGTH else DEFAULT_MAX_TEXT_LENGTH
        val offset = arguments.integer("offset") ?: 0
        if (limit !in 1..MAX_TEXT_LENGTH) throw JSONException("max_text_length must be 1..$MAX_TEXT_LENGTH")
        if (offset < 0 || (!single && offset != 0)) throw JSONException("offset requires a single node and must be non-negative")
        return TextWindow(limit, offset)
    }

    private fun JSONObject.integer(name: String): Int? {
        if (isNull(name)) return null
        return opt(name)?.toString()?.toIntOrNull() ?: throw JSONException("$name must be an integer")
    }

    fun resolve(arguments: JSONObject): Options {
        val index = arguments.integer("index")
        if (index != null && index < 0) throw JSONException("index must be non-negative")
        if (index == null && !arguments.isNull("observation_id")) throw JSONException("observation_id requires index")
        return Options(
            includeScreenshot = arguments.optBoolean("include_screenshot", DEFAULT_INCLUDE_SCREENSHOT),
            includeUiTree = arguments.optBoolean("include_ui_tree", DEFAULT_INCLUDE_UI_TREE),
            maxNodes = arguments.optInt("max_nodes", DEFAULT_MAX_NODES),
            index = index,
            textWindow = textWindow(arguments, single = index != null),
        )
    }
}
