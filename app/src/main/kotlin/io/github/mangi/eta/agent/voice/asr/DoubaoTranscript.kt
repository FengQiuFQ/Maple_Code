package io.github.mangi.eta.agent.voice.asr

import org.json.JSONObject

/** 豆包返回累计 utterances；只交付新增的确定句子，相同文本的下一句仍是独立指令。 */
internal class DoubaoTranscript {
    private val completed = mutableSetOf<String>()
    private var delivered = false

    fun accept(result: JSONObject?, final: Boolean, onSegment: (String) -> Unit) {
        val utterances = result?.optJSONArray("utterances")
        if (utterances == null || utterances.length() == 0) {
            if (final && !delivered) result?.optString("text")?.trim()?.takeIf(String::isNotBlank)?.let {
                delivered = true
                onSegment(it)
            }
            return
        }
        for (index in 0 until utterances.length()) {
            val utterance = utterances.optJSONObject(index) ?: continue
            if (!final && !utterance.optBoolean("definite")) continue
            val text = utterance.optString("text").trim()
            if (text.isBlank()) continue
            val key = if (utterance.has("start_time")) "start:${utterance.optLong("start_time")}" else "index:$index"
            if (completed.add(key)) {
                delivered = true
                onSegment(text)
            }
        }
    }
}
