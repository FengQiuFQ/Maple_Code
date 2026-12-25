package io.github.mangi.eta.agent.voice.asr

import org.json.JSONObject

/** 豆包返回累计 utterances；只交付新增的确定句子，相同文本的下一句仍是独立指令。 */
internal class DoubaoTranscript {
    private val completed = mutableSetOf<String>()
    private val delivered = StringBuilder()

    fun accept(result: JSONObject?, final: Boolean, onSegment: (String) -> Unit): String {
        val utterances = result?.optJSONArray("utterances")
        if (utterances == null || utterances.length() == 0) {
            val full = result?.optString("text")?.trim().orEmpty()
            if (!full.startsWith(delivered)) return ""
            val tail = full.substring(delivered.length).trim()
            if (!final) return tail
            if (tail.isNotEmpty()) {
                delivered.append(full, delivered.length, full.length)
                onSegment(tail)
            }
            return ""
        }
        val preview = StringBuilder()
        for (index in 0 until utterances.length()) {
            val utterance = utterances.optJSONObject(index) ?: continue
            val text = utterance.optString("text").trim()
            if (text.isBlank()) continue
            val key = if (utterance.has("start_time")) "start:${utterance.optLong("start_time")}" else "index:$index"
            if (!final && !utterance.optBoolean("definite")) {
                if (key !in completed) preview.append(text)
            } else if (completed.add(key)) {
                delivered.append(text)
                onSegment(text)
            }
        }
        return preview.toString()
    }
}
