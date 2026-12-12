package io.github.mangi.eta.agent.model.format

import org.json.JSONArray
import org.json.JSONObject

/**
 * 一次文件写入的改动规模（新增/删除行数）与开头一小段预览。
 *
 * 由 Runtime 在写文件工具成功后从工具参数算出，以 JSON 跟在 [AgentFileReference] 记录的下一行，
 * 经 ToolFinished.command 传到界面并随会话保存。预览最多 [MAX_PREVIEW_LINES] 行、每行最多
 * [MAX_LINE_CHARS] 个字符，只用于在对话里核对改了什么；完整内容通过“打开”查看。
 */
internal data class AgentFileChange(
    val added: Int,
    val removed: Int,
    val lines: List<Line>,
    /** 预览之外还有多少行新增或删除没有显示。 */
    val hiddenChanges: Int,
) {
    data class Line(val kind: Kind, val text: String)

    enum class Kind(val mark: Char) { Added('+'), Removed('-'), Context(' ') }

    fun encode(): String = JSONObject()
        .put(KEY_ADDED, added)
        .put(KEY_REMOVED, removed)
        .put(KEY_HIDDEN, hiddenChanges)
        .put(KEY_LINES, JSONArray().apply { lines.forEach { line -> put("${line.kind.mark}${line.text}") } })
        .toString()

    companion object {
        const val MAX_PREVIEW_LINES = 12
        const val MAX_LINE_CHARS = 160
        private const val CONTEXT_LINES = 2

        /** 逐行比对的表格上限；超过时改为整段删除 + 整段新增，避免大段替换拖慢工具收尾。 */
        private const val MAX_DIFF_CELLS = 250_000L

        private const val KEY_ADDED = "added"
        private const val KEY_REMOVED = "removed"
        private const val KEY_HIDDEN = "hidden"
        private const val KEY_LINES = "lines"

        /**
         * 写文件工具结束时放进 ToolFinished.command 的完整记录：第一行是 [AgentFileReference]，
         * 能算出改动时第二行是改动摘要。失败的调用或非写文件工具返回 null。
         */
        fun command(toolName: String, argumentsJson: String, resultContent: String): String? {
            val reference = AgentFileReference.fromToolResult(toolName, resultContent) ?: return null
            val header = reference.encode()
            if ('\n' in header) return header
            val change = runCatching {
                of(toolName, JSONObject(argumentsJson), JSONObject(resultContent))
            }.getOrNull() ?: return header
            return header + '\n' + change.encode()
        }

        /**
         * 早于改动摘要的记录只有文件这一行：用同一次调用的参数与结果补上第二行，口径与 [command] 相同。
         * 记录已带摘要、不是写文件记录，或参数缺失、已被隐去时返回 null，原记录保持不变。
         */
        fun backfill(command: String, toolName: String, argumentsJson: String, resultContent: String?): String? {
            if (toolName !in AgentFileReference.WRITING_TOOLS || '\n' in command) return null
            AgentFileReference.decode(command) ?: return null
            val arguments = runCatching { JSONObject(argumentsJson) }.getOrNull() ?: return null
            val required = if (toolName == "edit_file") listOf("old_text", "new_text") else listOf("content")
            if (required.any { !arguments.has(it) }) return null
            val result = resultContent?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
            val change = runCatching { of(toolName, arguments, result) }.getOrNull() ?: return null
            return command + '\n' + change.encode()
        }

        /** 读出记录第二行的改动摘要；旧记录、截断或损坏的摘要返回 null，文件记录本身不受影响。 */
        fun decode(command: String?): AgentFileChange? {
            val payload = command
                ?.takeIf { it.startsWith(AgentFileReference.PREFIX) }
                ?.substringAfter('\n', "")
                ?.takeIf(String::isNotBlank)
                ?: return null
            val json = runCatching { JSONObject(payload) }.getOrNull() ?: return null
            val added = json.optInt(KEY_ADDED, -1)
            val removed = json.optInt(KEY_REMOVED, -1)
            if (added < 0 || removed < 0) return null
            val rawLines = json.optJSONArray(KEY_LINES) ?: JSONArray()
            val lines = (0 until minOf(rawLines.length(), MAX_PREVIEW_LINES)).mapNotNull { index ->
                val raw = rawLines.optString(index)
                val kind = Kind.entries.firstOrNull { it.mark == raw.firstOrNull() } ?: return@mapNotNull null
                Line(kind, raw.drop(1).take(MAX_LINE_CHARS))
            }
            return AgentFileChange(added, removed, lines, json.optInt(KEY_HIDDEN, 0).coerceAtLeast(0))
        }

        internal fun of(toolName: String, arguments: JSONObject, result: JSONObject): AgentFileChange? =
            when (toolName) {
                "write_file" -> written(arguments.optString("content"))
                "edit_file" -> edited(
                    oldText = arguments.optString("old_text"),
                    newText = arguments.optString("new_text"),
                    replacements = result.optInt("replacements", 1).coerceAtLeast(1),
                )
                else -> null
            }

        /** 写入（新建、覆盖或追加）：写进去的每一行都算新增，预览取开头几行。 */
        internal fun written(content: String): AgentFileChange {
            val lines = content.splitLines()
            val shown = lines.take(MAX_PREVIEW_LINES).map { Line(Kind.Added, it.clip()) }
            return AgentFileChange(
                added = lines.size,
                removed = 0,
                lines = shown,
                hiddenChanges = lines.size - shown.size,
            )
        }

        /**
         * 精确替换：比对 old_text 与 new_text 的行，替换多处时行数按处数累计，
         * 预览取第一处改动及其前后各 [CONTEXT_LINES] 行。
         */
        internal fun edited(oldText: String, newText: String, replacements: Int): AgentFileChange {
            val diff = diffLines(oldText.splitLines(), newText.splitLines())
            val addedPerEdit = diff.count { it.kind == Kind.Added }
            val removedPerEdit = diff.count { it.kind == Kind.Removed }
            val firstChange = diff.indexOfFirst { it.kind != Kind.Context }
            val shown = if (firstChange < 0) {
                emptyList()
            } else {
                val lastChange = diff.indexOfLast { it.kind != Kind.Context }
                val from = (firstChange - CONTEXT_LINES).coerceAtLeast(0)
                val to = (lastChange + CONTEXT_LINES).coerceAtMost(diff.lastIndex)
                diff.subList(from, to + 1).take(MAX_PREVIEW_LINES).map { it.copy(text = it.text.clip()) }
            }
            val added = addedPerEdit * replacements
            val removed = removedPerEdit * replacements
            return AgentFileChange(
                added = added,
                removed = removed,
                lines = shown,
                hiddenChanges = (added + removed - shown.count { it.kind != Kind.Context }).coerceAtLeast(0),
            )
        }

        /** 去掉首尾相同的行后，对中间部分做最长公共子序列比对。 */
        private fun diffLines(old: List<String>, new: List<String>): List<Line> {
            var prefix = 0
            while (prefix < old.size && prefix < new.size && old[prefix] == new[prefix]) prefix++
            var suffix = 0
            while (
                suffix < old.size - prefix &&
                suffix < new.size - prefix &&
                old[old.size - 1 - suffix] == new[new.size - 1 - suffix]
            ) suffix++
            val a = old.subList(prefix, old.size - suffix)
            val b = new.subList(prefix, new.size - suffix)
            val middle = if (a.size.toLong() * b.size <= MAX_DIFF_CELLS) {
                lcsDiff(a, b)
            } else {
                a.map { Line(Kind.Removed, it) } + b.map { Line(Kind.Added, it) }
            }
            return old.subList(0, prefix).map { Line(Kind.Context, it) } +
                middle +
                old.subList(old.size - suffix, old.size).map { Line(Kind.Context, it) }
        }

        private fun lcsDiff(a: List<String>, b: List<String>): List<Line> {
            val width = b.size + 1
            // table[i * width + j]：a[i..] 与 b[j..] 的最长公共子序列长度。
            val table = IntArray((a.size + 1) * width)
            for (i in a.indices.reversed()) {
                for (j in b.indices.reversed()) {
                    table[i * width + j] = if (a[i] == b[j]) {
                        table[(i + 1) * width + j + 1] + 1
                    } else {
                        maxOf(table[(i + 1) * width + j], table[i * width + j + 1])
                    }
                }
            }
            val result = ArrayList<Line>(a.size + b.size)
            var i = 0
            var j = 0
            while (i < a.size && j < b.size) {
                when {
                    a[i] == b[j] -> {
                        result += Line(Kind.Context, a[i])
                        i++
                        j++
                    }
                    table[(i + 1) * width + j] >= table[i * width + j + 1] -> result += Line(Kind.Removed, a[i++])
                    else -> result += Line(Kind.Added, b[j++])
                }
            }
            while (i < a.size) result += Line(Kind.Removed, a[i++])
            while (j < b.size) result += Line(Kind.Added, b[j++])
            return result
        }

        /** 按行切分；结尾换行不算多出一行，空内容没有行。 */
        private fun String.splitLines(): List<String> {
            if (isEmpty()) return emptyList()
            val lines = split('\n').map { it.removeSuffix("\r") }
            return if (endsWith('\n')) lines.dropLast(1) else lines
        }

        private fun String.clip(): String = if (length <= MAX_LINE_CHARS) this else take(MAX_LINE_CHARS)
    }
}
