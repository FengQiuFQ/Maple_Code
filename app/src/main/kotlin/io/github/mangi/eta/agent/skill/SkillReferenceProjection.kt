package io.github.mangi.eta.agent.skill

import org.json.JSONArray
import org.json.JSONObject

/** 只解析本次用户输入 / 插话，历史、模型输出和工具结果中的同名标记不触发技能读取。 */
internal class SkillReferenceProjection(
    private val skills: SkillContext,
    private val isCurrent: (String) -> Boolean = { true },
    private val load: (SkillIndexEntry) -> ResolvedSkillContext?,
) {
    private val additions = mutableMapOf<String, LinkedHashMap<String, String>>()
    private val included = mutableSetOf<String>()
    private var remaining = 32_000

    fun bind(messageId: String, text: String) {
        if ("[skill:" !in text && "/" !in text) return
        val named = marker.findAll(text).map { it.groupValues[1] }
        val typed = slash.findAll(text).mapNotNull { match ->
            val query = match.groupValues[1]
            skills.installedSkills.firstOrNull { it.installed && it.enabled &&
                (it.id == query || it.name.equals(query, ignoreCase = true)) }?.id
        }
        val extra = linkedMapOf<String, String>().apply {
            for (id in named + typed) {
                if (!included.add(id)) continue
                val entry = skills.installedSkills.firstOrNull { it.id == id && it.enabled && it.installed }
                if (remaining < 512) {
                    put(id, "其余点名的 Skill 请按标记中的精确 ID 用 skills_read 读取。")
                    break
                }
                val skill = entry?.let { runCatching { load(it) }.getOrNull() }?.takeIf { it.skillId == id }
                if (skill == null) {
                    val notice = "Skill $id 当前未启用或未能读取。"
                    put(id, notice + "\n")
                    remaining -= notice.length
                    continue
                }
                val body = skill.bodyMarkdown
                val section = StringBuilder().appendLine("本轮用户指定的 Skill（已读取 SKILL.md，无需重复读取）：$id")
                if (skill.loadedReferences.isNotEmpty()) {
                    val resources = skill.loadedReferences.take(16).joinToString(", ").take(512)
                    section.appendLine("相关资料可按需用 skills_read_resource 读取：$resources")
                }
                section.appendLine(body.take(remaining))
                if (body.length > remaining) section.appendLine("正文未完，用 skills_read(skillId=$id, maxChars=64000) 获取。")
                put(id, section.toString())
                remaining -= body.length.coerceAtLeast(512)
            }
        }
        if (extra.isNotEmpty()) additions[messageId] = extra
    }

    /** 保持用户消息身份和图片，正文仅进入 Provider 请求，不改写原消息、草稿、存档和下一轮历史。 */
    fun project(source: JSONArray): JSONArray {
        if (additions.isEmpty()) return source
        return JSONArray().also { out ->
            for (i in 0 until source.length()) {
                val original = source.getJSONObject(i)
                val extra = additions[original.optString("_eta_message_id")]
                    ?.filterKeys(isCurrent)?.values?.joinToString("")?.trimEnd()
                if (extra.isNullOrBlank() || original.optString("role") != "user") {
                    out.put(original)
                    continue
                }
                val message = JSONObject()
                original.keys().forEach { key -> message.put(key, original.get(key)) }
                val parts = original.optJSONArray("content")
                if (parts == null) {
                    message.put("content", original.optString("content") + "\n\n" + extra)
                } else {
                    val copy = JSONArray()
                    for (j in 0 until parts.length()) copy.put(parts.get(j))
                    copy.put(JSONObject().put("type", "text").put("text", extra))
                    message.put("content", copy)
                }
                out.put(message)
            }
        }
    }

    companion object {
        val marker = Regex("""(?<!\S)\[skill:([^\[\]\r\n]{1,255})]""")
        private val slash = Regex("""(?<!\S)/(?:skill:)?([\p{L}\p{N}_-]+)(?=\s|$)""")
        fun reference(id: String) = "[skill:$id]"
    }
}
