package io.github.mangi.eta.agent.device

import io.github.mangi.eta.agent.model.AgentScreenObservationContract.TextWindow
import org.json.JSONObject

/** 仅对已脱敏的文本做输出分页。按码点切片，保证能用 next_offset 无损拼回含表情的长文本。 */
internal fun JSONObject.putNodeText(
    text: String,
    desc: String,
    window: TextWindow,
    compact: Boolean = false,
): JSONObject = apply {
    fun field(key: String, value: String) {
        if (compact && value.isBlank()) return
        val length = value.codePointCount(0, value.length)
        val start = minOf(window.offset, length)
        val end = start + minOf(window.limit, length - start)
        put(key, if (start == 0 && end == length) value else {
            val from = value.offsetByCodePoints(0, start)
            value.substring(from, value.offsetByCodePoints(from, end - start))
        })
        if (end < length || !compact && (key == "text" || length > 0)) {
            put("${key}_length", length)
            put("${key}_truncated", end < length)
        }
        if (end < length) put("next_offset", end)
    }
    if (window.offset > 0) put("offset", window.offset)
    field("text", text)
    field("desc", desc)
}
