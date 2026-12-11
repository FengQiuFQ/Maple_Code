package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.model.provider.AgentModelClient.ConversationMessage
import org.json.JSONArray

/** 输入保留会话身份，发送时把名称快照和身份一起保存；显示名称不改变实际 ID。 */
internal object ConversationReferenceCodec {
    private val pattern = Regex(
        """\[((?:\\.|[^\\\]\r\n])*)]\(maplecode://conversation/([A-Za-z0-9_-]+)\)|(?<![A-Za-z0-9_/-])(?:conv|assistant|archive)-[A-Za-z0-9]+(?:-[A-Za-z0-9]+)*(?![A-Za-z0-9_-])""",
    )

    data class Reference(val start: Int, val end: Int, val id: String, val title: String) {
        val label: String get() = "「$title」"
    }

    fun references(text: String, titles: Map<String, String>, unnamed: String): List<Reference> =
        pattern.findAll(text).mapNotNull { match ->
            val linked = match.groups[2] != null
            val id = if (linked) match.groupValues[2] else match.value
            if (!linked && id !in titles) return@mapNotNull null
            val snapshot = if (linked) unescape(match.groupValues[1]) else ""
            val title = titles[id]?.takeIf(String::isNotBlank) ?: snapshot.ifBlank { unnamed }
            Reference(match.range.first, match.range.last + 1, id, title.oneLine())
        }.toList()

    fun format(text: String, titles: Map<String, String>, unnamed: String): String =
        replace(text, references(text, titles, unnamed)) { ref ->
            "[${escape(ref.title)}](maplecode://conversation/${ref.id})"
        }

    fun display(text: String, titles: Map<String, String>, unnamed: String): String =
        replace(text, references(text, titles, unnamed), Reference::label)

    fun ids(text: String): Set<String> = pattern.findAll(text).mapTo(linkedSetOf()) { match ->
        match.groups[2]?.value ?: match.value
    }

    fun userReferenceIds(messages: List<ConversationMessage>): Set<String> = buildSet {
        messages.filter { it.role == "user" }.forEach { message ->
            addAll(ids(message.content))
            val parts = message.contentJson.takeIf(String::isNotBlank)
                ?.let { runCatching { JSONArray(it) }.getOrNull() } ?: return@forEach
            for (index in 0 until parts.length()) {
                val part = parts.optJSONObject(index) ?: continue
                if (part.optString("type") == "text") addAll(ids(part.optString("text")))
            }
        }
    }

    private fun replace(text: String, refs: List<Reference>, replacement: (Reference) -> String): String {
        if (refs.isEmpty()) return text
        return buildString {
            var offset = 0
            refs.forEach { ref ->
                append(text, offset, ref.start)
                append(replacement(ref))
                offset = ref.end
            }
            append(text, offset, text.length)
        }
    }

    private fun escape(text: String): String = text.replace("\\", "\\\\").replace("[", "\\[").replace("]", "\\]")
    private fun unescape(text: String): String = text.replace(Regex("""\\(.)"""), "$1")
    private fun String.oneLine(): String = replace('\r', ' ').replace('\n', ' ')
}
