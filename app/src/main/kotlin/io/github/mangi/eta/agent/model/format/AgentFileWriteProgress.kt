package io.github.mangi.eta.agent.model.format

/**
 * 写文件工具参数生成过程中的实时规模：目标路径（参数里出现完整的 path 后）与已收到的
 * 新增 / 删除行数。随工具参数增量事件传到界面，工具行据此在写入过程中持续更新行数。
 * 不含正文；行数口径与 [AgentFileChange] 相同，结束后由真实改动统计接替。
 */
data class AgentFileWriteProgress(
    val path: String?,
    val added: Int,
    val removed: Int,
)

/**
 * 逐段扫描写文件工具的参数 JSON：content / new_text 计为新增行，old_text 计为删除行，
 * 并记下 path。只保留计数与不超过 [MAX_PATH_CHARS] 的路径，不缓存正文；
 * 每个工具参数块一个实例，由 Runtime 在块开始时创建、块结束时丢弃。
 */
internal class AgentFileWriteArgumentScanner(private val wrapped: Boolean = false) {
    private enum class Target { Added, Removed, Path, Name }

    private class LineCount {
        var completed = 0
        var open = false

        fun feed(char: Char) {
            when (char) {
                '\n' -> {
                    completed++
                    open = false
                }
                '\r' -> Unit
                else -> open = true
            }
        }

        val lines: Int get() = completed + if (open) 1 else 0
    }

    private var depth = 0
    private var argumentsDepth: Int? = null
    private var inString = false
    private var escape = false
    private var unicodeDigits = -1
    private var unicodeValue = 0
    private var expectKey = false
    private var stringIsKey = false
    private val key = StringBuilder()
    private var valueKey: String? = null
    private var target: Target? = null
    private val pathBuilder = StringBuilder()
    private val nameBuilder = StringBuilder()
    var toolName: String? = null
        private set
    private var path: String? = null
    private var sawBody = false
    private val added = LineCount()
    private val removed = LineCount()

    /** 读入一段参数；还没有路径也没有正文时返回 null。 */
    fun consume(delta: String): AgentFileWriteProgress? {
        for (char in delta) step(char)
        return progress()
    }

    fun progress(): AgentFileWriteProgress? =
        if (wrapped && toolName !in AgentFileReference.WRITING_TOOLS || path == null && !sawBody) null
        else AgentFileWriteProgress(path, added.lines, removed.lines)

    private fun atArgumentDepth(): Boolean = depth == if (wrapped) argumentsDepth else 1

    private fun atKeyDepth(): Boolean = atArgumentDepth() || wrapped && depth == 1

    private fun step(char: Char) {
        if (inString) {
            stringChar(char)
            return
        }
        when (char) {
            '{' -> {
                if (wrapped && depth == 1 && valueKey == "arguments" && !expectKey) argumentsDepth = 2
                depth++
                if (atKeyDepth()) expectKey = true
            }
            '[' -> depth++
            '}', ']' -> {
                if (wrapped && depth == argumentsDepth) argumentsDepth = null
                depth = (depth - 1).coerceAtLeast(0)
            }
            ',' -> if (atKeyDepth()) expectKey = true
            ':' -> if (atKeyDepth()) expectKey = false
            '"' -> startString()
            else -> Unit
        }
    }

    private fun startString() {
        inString = true
        escape = false
        unicodeDigits = -1
        if (atKeyDepth() && expectKey) {
            stringIsKey = true
            key.setLength(0)
            target = null
        } else {
            stringIsKey = false
            target = when {
                wrapped && depth == 1 && valueKey == "name" -> Target.Name
                atArgumentDepth() -> targetFor(valueKey)
                else -> null
            }
            when (target) {
                Target.Path -> pathBuilder.setLength(0)
                Target.Name -> nameBuilder.setLength(0)
                Target.Added, Target.Removed -> sawBody = true
                null -> Unit
            }
        }
    }

    private fun stringChar(char: Char) {
        if (unicodeDigits >= 0) {
            unicodeValue = unicodeValue * 16 + Character.digit(char, 16).coerceAtLeast(0)
            unicodeDigits++
            if (unicodeDigits == 4) {
                unicodeDigits = -1
                emit(unicodeValue.toChar())
            }
            return
        }
        if (escape) {
            escape = false
            when (char) {
                'n' -> emit('\n')
                'r' -> emit('\r')
                't' -> emit('\t')
                'b', 'f' -> emit(' ')
                'u' -> {
                    unicodeDigits = 0
                    unicodeValue = 0
                }
                else -> emit(char)
            }
            return
        }
        when (char) {
            '\\' -> escape = true
            '"' -> endString()
            else -> emit(char)
        }
    }

    private fun emit(char: Char) {
        if (stringIsKey) {
            if (key.length < MAX_KEY_CHARS) key.append(char)
            return
        }
        when (target) {
            Target.Added -> added.feed(char)
            Target.Removed -> removed.feed(char)
            Target.Path -> if (pathBuilder.length < MAX_PATH_CHARS) pathBuilder.append(char)
            Target.Name -> if (nameBuilder.length < MAX_NAME_CHARS) nameBuilder.append(char)
            null -> Unit
        }
    }

    private fun endString() {
        inString = false
        if (stringIsKey) {
            valueKey = key.toString()
        } else if (target == Target.Path) {
            path = pathBuilder.toString().trim().takeIf(String::isNotEmpty)
        } else if (target == Target.Name) {
            toolName = nameBuilder.toString().takeIf(String::isNotEmpty)
        }
        stringIsKey = false
        target = null
    }

    private fun targetFor(key: String?): Target? = when (key) {
        "content", "new_text" -> Target.Added
        "old_text" -> Target.Removed
        "path" -> Target.Path
        else -> null
    }

    private companion object {
        const val MAX_KEY_CHARS = 32
        const val MAX_NAME_CHARS = 128
        const val MAX_PATH_CHARS = 512
    }
}
