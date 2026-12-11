package io.github.mangi.eta.agent.lore

import io.github.mangi.eta.agent.roleplay.CharacterWorldbook
import io.github.mangi.eta.data.lore.ContextExtensionsData
import io.github.mangi.eta.data.lore.LoreBook
import io.github.mangi.eta.data.lore.LoreEntry
import io.github.mangi.eta.data.lore.LorePosition
import io.github.mangi.eta.data.lore.LoreRole
import org.json.JSONArray
import org.json.JSONObject

/**
 * 一次 run 冻结的世界书与“发送给模型”的正则规则。
 *
 * 和角色世界书一样只投影到当前请求：不写入会话记录，不改动历史；压缩摘要请求复用同一投影，
 * 保持与主请求相同的前缀。没有启用的世界书和规则时 [project] 原样返回，不复制消息。
 */
internal class ContextExtensionsRunContext private constructor(
    private val books: List<LoreBook>,
    private val rules: RegexRuleEngine,
    private val contextWindow: Int,
) {
    val isEmpty: Boolean
        get() = books.isEmpty() && !rules.hasRules(RegexRuleEngine.Target.PROMPT, assistant = true) &&
            !rules.hasRules(RegexRuleEngine.Target.PROMPT, assistant = false)

    fun project(source: JSONArray): JSONArray {
        if (isEmpty || source.length() == 0) return source
        val messages = ArrayList<JSONObject>(source.length())
        for (index in 0 until source.length()) {
            val message = source.optJSONObject(index) ?: return source
            messages += applyPromptRules(message)
        }
        val dialogueIndices = messages.indices.filter { isDialogue(messages[it]) }
        val insertions = resolveInsertions(messages, dialogueIndices)
        if (insertions.isEmpty()) return JSONArray(messages)

        val leadingSystem = messages.indexOfFirst { it.optString("role") != "system" }.let { if (it < 0) messages.size else it }
        val before = HashMap<Int, MutableList<JSONObject>>()
        fun insertAt(index: Int, message: JSONObject) {
            before.getOrPut(index.coerceIn(0, messages.size)) { mutableListOf() } += message
        }
        insertions.start?.let { insertAt(0, systemMessage(it)) }
        insertions.end?.let { insertAt(leadingSystem, systemMessage(it)) }
        insertions.atDepth.forEach { (key, text) ->
            val (depth, role) = key
            val index = if (depth <= 0 || dialogueIndices.isEmpty()) {
                messages.size
            } else {
                dialogueIndices[(dialogueIndices.size - depth).coerceAtLeast(0)]
            }
            insertAt(maxOf(index, leadingSystem), JSONObject().put("role", role.wire).put("content", text))
        }
        val projected = JSONArray()
        for (index in 0..messages.size) {
            before[index]?.forEach(projected::put)
            if (index < messages.size) projected.put(messages[index])
        }
        return projected
    }

    private data class Insertions(
        val start: String?,
        val end: String?,
        val atDepth: List<Pair<Pair<Int, LoreRole>, String>>,
    ) {
        fun isEmpty() = start == null && end == null && atDepth.isEmpty()
    }

    private class Selected(val bookIndex: Int, val entryIndex: Int, val entry: LoreEntry)

    private fun resolveInsertions(messages: List<JSONObject>, dialogueIndices: List<Int>): Insertions {
        val dialogue = dialogueIndices.map { dialogueText(messages[it]) }
        val matcher = LoreKeyMatcher()
        val selected = mutableListOf<Selected>()
        books.forEachIndexed { bookIndex, book ->
            selected += selectFromBook(bookIndex, book, dialogue, matcher)
        }
        if (selected.isEmpty()) return Insertions(null, null, emptyList())
        val ordered = selected.sortedWith(
            compareBy<Selected> { it.entry.order }.thenBy { it.bookIndex }.thenBy { it.entryIndex },
        )
        fun join(items: List<Selected>) = items.joinToString("\n\n") { it.entry.content.trim() }.takeIf { it.isNotBlank() }
        val start = join(ordered.filter { it.entry.position == LorePosition.SYSTEM_START })
        val end = join(ordered.filter { it.entry.position == LorePosition.SYSTEM_END })
        val atDepth = ordered.filter { it.entry.position == LorePosition.AT_DEPTH }
            .groupBy { it.entry.depth.coerceIn(0, LoreEntry.MAX_DEPTH) to it.entry.role }
            .mapNotNull { (key, items) -> join(items)?.let { key to it } }
        return Insertions(start, end, atDepth)
    }

    private fun selectFromBook(
        bookIndex: Int,
        book: LoreBook,
        dialogue: List<String>,
        matcher: LoreKeyMatcher,
    ): List<Selected> {
        val entries = book.entries.withIndex().filter { (_, entry) -> entry.enabled && entry.content.isNotBlank() }
        if (entries.isEmpty()) return emptyList()
        val budget = budgetFor(book)
        if (budget <= 0) return emptyList()
        val bookDepth = book.scanDepth.coerceIn(0, LoreBook.MAX_SCAN_DEPTH)
        val matched = linkedMapOf<Int, LoreEntry>()
        do {
            val before = matched.size
            val recursiveText = if (book.recursive) matched.values.joinToString("\n") { it.content } else ""
            entries.forEach { (index, entry) ->
                if (index in matched) return@forEach
                if (entry.constant) {
                    matched[index] = entry
                    return@forEach
                }
                val depth = (entry.scanDepth ?: bookDepth).coerceIn(0, LoreBook.MAX_SCAN_DEPTH)
                val scanned = scanText(dialogue, depth, recursiveText)
                if (scanned.isBlank()) return@forEach
                val primary = matcher.anyMatches(entry.keys, scanned, entry.caseSensitive, entry.useRegex)
                if (!primary) return@forEach
                val secondary = !entry.selective ||
                    matcher.anyMatches(entry.secondaryKeys, scanned, entry.caseSensitive, entry.useRegex)
                if (secondary) matched[index] = entry
            }
        } while (book.recursive && matched.size > before)

        val kept = mutableListOf<Selected>()
        var used = 0L
        matched.entries.sortedWith(
            compareByDescending<Map.Entry<Int, LoreEntry>> { it.value.constant }
                .thenByDescending { it.value.priority }
                .thenBy { it.value.order }
                .thenBy { it.key },
        ).forEach { (index, entry) ->
            val cost = CharacterWorldbook.estimateEntryTokens(entry.content).toLong()
            if (used + cost <= budget) {
                kept += Selected(bookIndex, index, entry)
                used += cost
            }
        }
        return kept
    }

    private fun budgetFor(book: LoreBook): Long {
        val window = contextWindow.coerceAtLeast(MIN_CONTEXT_WINDOW).toLong()
        return if (book.tokenBudget > 0) {
            book.tokenBudget.toLong().coerceAtMost(window / 2)
        } else {
            window / AUTO_BUDGET_DIVISOR
        }
    }

    private fun scanText(dialogue: List<String>, depth: Int, recursiveText: String): String {
        val recent = if (depth <= 0) "" else dialogue.takeLast(depth).joinToString("\n")
        val combined = if (recursiveText.isEmpty()) recent else recent + "\n" + recursiveText
        return if (combined.length > MAX_SCAN_CHARS) combined.takeLast(MAX_SCAN_CHARS) else combined
    }

    /** 只复制真正被规则改动的消息；其余消息原样共享，避免每轮请求整段深拷贝。 */
    private fun applyPromptRules(message: JSONObject): JSONObject {
        val role = message.optString("role")
        if (role != "user" && role != "assistant") return message
        if (message.optBoolean("_eta_observation") || message.optBoolean("_eta_context_summary")) return message
        val assistant = role == "assistant"
        if (!rules.hasRules(RegexRuleEngine.Target.PROMPT, assistant)) return message
        when (val content = message.opt("content")) {
            is String -> {
                val replaced = rules.apply(content, assistant, RegexRuleEngine.Target.PROMPT)
                if (replaced == content) return message
                return JSONObject(message.toString()).put("content", replaced)
            }
            is JSONArray -> {
                var copy: JSONObject? = null
                for (index in 0 until content.length()) {
                    val part = content.optJSONObject(index) ?: continue
                    if (part.optString("type") !in TEXT_PART_TYPES) continue
                    val text = part.optString("text")
                    val replaced = rules.apply(text, assistant, RegexRuleEngine.Target.PROMPT)
                    if (replaced == text) continue
                    val target = copy ?: JSONObject(message.toString()).also { copy = it }
                    target.getJSONArray("content").getJSONObject(index).put("text", replaced)
                }
                return copy ?: message
            }
            else -> return message
        }
    }

    private fun isDialogue(message: JSONObject): Boolean =
        message.optString("role") in DIALOGUE_ROLES &&
            !message.optBoolean("_eta_observation") && !message.optBoolean("_eta_context_summary") &&
            message.optJSONArray("tool_calls").let { it == null || it.length() == 0 } &&
            dialogueText(message).isNotBlank()

    private fun dialogueText(message: JSONObject): String {
        val content = message.opt("content")
        if (content is String) return content
        if (content !is JSONArray) return ""
        return (0 until content.length()).mapNotNull { index ->
            content.optJSONObject(index)?.takeIf { it.optString("type") in TEXT_PART_TYPES }?.optString("text")
        }.joinToString("\n")
    }

    private fun systemMessage(text: String) = JSONObject().put("role", "system").put("content", text)

    private val LoreRole.wire: String
        get() = when (this) {
            LoreRole.SYSTEM -> "system"
            LoreRole.USER -> "user"
            LoreRole.ASSISTANT -> "assistant"
        }

    companion object {
        private const val MIN_CONTEXT_WINDOW = 4_096
        private const val DEFAULT_CONTEXT_WINDOW = 128_000
        private const val AUTO_BUDGET_DIVISOR = 8L
        private const val MAX_SCAN_CHARS = 40_000
        private val DIALOGUE_ROLES = setOf("user", "assistant")
        private val TEXT_PART_TYPES = setOf("text", "input_text")

        /** 冻结当前启用的世界书与规则；没有可用内容时返回 null，运行链路完全不受影响。 */
        fun capture(data: ContextExtensionsData, contextWindow: Int?): ContextExtensionsRunContext? {
            val books = data.books.filter { book -> book.enabled && book.entries.any { it.enabled && it.content.isNotBlank() } }
            val rules = RegexRuleEngine.compile(data.regexRules)
            val context = ContextExtensionsRunContext(books, rules, contextWindow ?: DEFAULT_CONTEXT_WINDOW)
            return context.takeUnless { it.isEmpty }
        }
    }
}
