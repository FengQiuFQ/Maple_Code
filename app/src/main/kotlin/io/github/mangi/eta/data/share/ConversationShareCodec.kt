package io.github.mangi.eta.data.share

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 分享出去的一条消息。[role] 只有 user 与 assistant；[createdAt] 为秒级时间戳，未知时为 0。 */
@Serializable
data class SharedChatMessage(
    val role: String,
    val content: String,
    @SerialName("created_at")
    val createdAt: Long = 0L,
) {
    companion object {
        const val ROLE_USER = "user"
        const val ROLE_ASSISTANT = "assistant"
    }
}

/** maple_chat_v1：会话分享文件，与 Maple_AI 分享接口（docs/MAPLE_AI_BACKEND.md §3.7）的消息格式一致。 */
@Serializable
data class SharedChatDocument(
    val format: String = ConversationShareCodec.FORMAT,
    val title: String = "",
    @SerialName("exported_at")
    val exportedAt: Long = 0L,
    val messages: List<SharedChatMessage> = emptyList(),
)

object ConversationShareCodec {
    const val FORMAT = "maple_chat_v1"
    const val FILE_EXTENSION = "maplechat.json"
    const val MIME_TYPE = "application/json"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun encode(document: SharedChatDocument): String =
        json.encodeToString(SharedChatDocument.serializer(), document)

    /** 只接受 [FORMAT]；角色以外的消息与空消息被丢弃，全部为空时失败。 */
    fun parse(text: String): Result<SharedChatDocument> = runCatching {
        val document = json.decodeFromString(SharedChatDocument.serializer(), text)
        require(document.format == FORMAT) { "format=${document.format}" }
        val messages = document.messages.filter { message ->
            (message.role == SharedChatMessage.ROLE_USER || message.role == SharedChatMessage.ROLE_ASSISTANT) &&
                message.content.isNotBlank()
        }
        require(messages.isNotEmpty()) { "messages=0" }
        document.copy(messages = messages)
    }

    data class Labels(val user: String, val assistant: String)

    fun toMarkdown(document: SharedChatDocument, labels: Labels): String = buildString {
        if (document.title.isNotBlank()) {
            append("# ").append(document.title.trim()).append("\n\n")
        }
        document.messages.forEachIndexed { index, message ->
            if (index > 0) append("\n---\n\n")
            append("**").append(labelFor(message, labels)).append("**\n\n")
            append(message.content.trim()).append('\n')
        }
    }

    fun toPlainText(document: SharedChatDocument, labels: Labels): String = buildString {
        if (document.title.isNotBlank()) append(document.title.trim()).append("\n\n")
        document.messages.forEachIndexed { index, message ->
            if (index > 0) append("\n\n")
            append(labelFor(message, labels)).append(":\n")
            append(stripMarkdown(message.content.trim()))
        }
    }

    private fun labelFor(message: SharedChatMessage, labels: Labels): String =
        if (message.role == SharedChatMessage.ROLE_USER) labels.user else labels.assistant

    /** 纯文本只去掉最常见的行内标记，保留代码与列表内容本身。 */
    internal fun stripMarkdown(text: String): String = text
        .lineSequence()
        .map { line ->
            line
                .replace(Regex("^#{1,6}\\s+"), "")
                .replace(Regex("^```.*$"), "")
                .replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
                .replace(Regex("__(.+?)__"), "$1")
                .replace(Regex("`([^`]+)`"), "$1")
                .replace(Regex("\\[([^\\]]+)]\\(([^)]+)\\)"), "$1 ($2)")
        }
        .joinToString("\n")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}
