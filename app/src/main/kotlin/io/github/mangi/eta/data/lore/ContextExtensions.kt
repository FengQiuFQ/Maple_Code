package io.github.mangi.eta.data.lore

import kotlinx.serialization.Serializable

/**
 * 上下文扩展：独立世界书、正则替换规则与快捷消息。
 *
 * 三者都只在本机保存，随应用数据备份；世界书与“发送给模型”的正则只投影到每次请求，
 * 不写入会话记录，编辑后从下一次请求起生效。
 */
@Serializable
data class ContextExtensionsData(
    val version: Int = CURRENT_VERSION,
    val books: List<LoreBook> = emptyList(),
    val regexRules: List<RegexRule> = emptyList(),
    val quickMessages: List<QuickMessage> = emptyList(),
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

/** 一本世界书：一组按关键词触发、插入到请求里的设定条目。 */
@Serializable
data class LoreBook(
    val id: String,
    val name: String,
    val description: String = "",
    val enabled: Boolean = true,
    /** 向前扫描的对话条数（用户与 AI 的消息各算一条）。 */
    val scanDepth: Int = DEFAULT_SCAN_DEPTH,
    /** 本书条目合计的 token 上限；0 表示按模型上下文窗口自动取。 */
    val tokenBudget: Int = 0,
    /** 已插入条目的正文也参与下一轮关键词匹配。 */
    val recursive: Boolean = false,
    val entries: List<LoreEntry> = emptyList(),
    val updatedAt: Long = 0L,
) {
    companion object {
        const val DEFAULT_SCAN_DEPTH = 4
        const val MAX_SCAN_DEPTH = 50
    }
}

@Serializable
data class LoreEntry(
    val id: String,
    val name: String = "",
    val keys: List<String> = emptyList(),
    val secondaryKeys: List<String> = emptyList(),
    /** 开启时还需命中任意一个次要关键词。 */
    val selective: Boolean = false,
    val content: String = "",
    val enabled: Boolean = true,
    /** 常驻：不看关键词，每次请求都插入。 */
    val constant: Boolean = false,
    /** 关键词按正则表达式匹配（也接受 /pattern/flags 写法）。 */
    val useRegex: Boolean = false,
    val caseSensitive: Boolean = false,
    val position: LorePosition = LorePosition.SYSTEM_END,
    /** [LorePosition.AT_DEPTH] 时插在倒数第几条对话之前；0 表示放在最后。 */
    val depth: Int = DEFAULT_DEPTH,
    val role: LoreRole = LoreRole.SYSTEM,
    /** 超出 token 上限时，优先级高的先保留。 */
    val priority: Int = 0,
    /** 同一位置内按插入顺序从小到大排列。 */
    val order: Int = DEFAULT_ORDER,
    /** 覆盖所在世界书的扫描条数；null 表示沿用。 */
    val scanDepth: Int? = null,
) {
    val displayName: String
        get() = name.ifBlank { keys.firstOrNull { it.isNotBlank() }.orEmpty() }

    companion object {
        const val DEFAULT_DEPTH = 4
        const val DEFAULT_ORDER = 100
        const val MAX_DEPTH = 50
    }
}

@Serializable
enum class LorePosition {
    /** 系统提示之前。 */
    SYSTEM_START,

    /** 系统提示之后、对话之前。 */
    SYSTEM_END,

    /** 对话中，按 [LoreEntry.depth] 计算位置。 */
    AT_DEPTH,
}

@Serializable
enum class LoreRole { SYSTEM, USER, ASSISTANT }

/** 一条正则替换规则：作用于用户消息、AI 回复，或两者；可只改发送给模型的内容、只改显示，或都改。 */
@Serializable
data class RegexRule(
    val id: String,
    val name: String = "",
    val pattern: String,
    val replacement: String = "",
    val enabled: Boolean = true,
    val caseSensitive: Boolean = true,
    val affectsUser: Boolean = false,
    val affectsAssistant: Boolean = true,
    val applyToPrompt: Boolean = true,
    val applyToDisplay: Boolean = false,
)

/** 输入框上方的一条快捷消息，点按后填入输入框。 */
@Serializable
data class QuickMessage(
    val id: String,
    val title: String,
    val content: String,
)
