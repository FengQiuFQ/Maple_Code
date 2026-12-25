package io.github.mangi.eta.agent.voice.asr

import org.json.JSONObject

/** text/stash 是同一句的替换快照；已完成的 item 不能被迟到的预览覆盖。 */
internal class QwenTranscript {
    private val items = linkedMapOf<String, String>()
    private val completed = mutableSetOf<String>()

    fun accept(event: JSONObject, onSegment: ((String) -> Unit)? = null): String {
        val id = event.optString("item_id")
        when (event.optString("type")) {
            "conversation.item.input_audio_transcription.text" -> if (id !in completed) {
                items[id] = event.optString("text") + event.optString("stash")
            }
            "conversation.item.input_audio_transcription.completed" -> if (id !in completed) {
                val text = event.optString("transcript")
                if (text.isNotBlank()) {
                    completed.add(id)
                    items[id] = text
                    onSegment?.invoke(text.trim())
                } else items.remove(id)
            }
        }
        if (onSegment == null) return items.values.joinToString("")
        // 持续会话的已确认文本不再作为草稿；仅留最近的 ID 防止迟到事件重播。
        while (items.size > 64) {
            val first = items.keys.first()
            items.remove(first)
            completed.remove(first)
        }
        return items.entries.lastOrNull { it.key !in completed }?.value.orEmpty()
    }

    fun result(): String = items.filterKeys { it in completed }.values.joinToString("").trim()
}
