package io.github.mangi.eta.agent.lore

import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * 独立世界书的关键词匹配。
 *
 * 普通关键词按子串匹配；正则关键词接受裸表达式或 SillyTavern 的 `/pattern/flags` 写法（支持 i、s、m、u 标志）。
 * 写错的正则只让这一个关键词失效。每次正则匹配都有时间上限（见 [TimedRegex]）：回溯爆炸的表达式
 * 超时后按未命中处理，并在本次请求内不再重试，不会卡住 Agent 运行。
 */
internal class LoreKeyMatcher(private val regexTimeoutNanos: Long = TimedRegex.DEFAULT_TIMEOUT_NANOS) {
    private val cache = HashMap<String, Pattern?>()

    fun matches(key: String, text: String, caseSensitive: Boolean, regex: Boolean): Boolean {
        if (key.isBlank()) return false
        if (!regex) return text.contains(key, ignoreCase = !caseSensitive)
        val cacheKey = "$caseSensitive\u0000$key"
        // 缓存里的 null 表示写错或已超时，直接按未命中处理；getOrPut 会把 null 当作缺失而重新编译，所以这里显式判断。
        val pattern = if (cache.containsKey(cacheKey)) {
            cache[cacheKey]
        } else {
            compile(key, caseSensitive).also { cache[cacheKey] = it }
        } ?: return false
        return try {
            TimedRegex.find(pattern, text, regexTimeoutNanos)
        } catch (_: RegexTimeout) {
            cache[cacheKey] = null
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    fun anyMatches(keys: List<String>, text: String, caseSensitive: Boolean, regex: Boolean): Boolean =
        keys.any { matches(it, text, caseSensitive, regex) }

    companion object {
        /** 关键词里写错的正则；编辑页用它提示。 */
        fun invalidRegexKeys(keys: List<String>, caseSensitive: Boolean): List<String> =
            keys.filter { it.isNotBlank() && compile(it, caseSensitive) == null }

        fun compile(key: String, caseSensitive: Boolean): Pattern? = try {
            compileOrThrow(key, caseSensitive)
        } catch (_: PatternSyntaxException) {
            null
        }

        /** 与 [compile] 相同，但把系统给出的语法错误原样抛出，供编辑页显示。 */
        fun compileOrThrow(key: String, caseSensitive: Boolean): Pattern {
            var source = key
            var flags = if (caseSensitive) 0 else Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
            val slashed = SLASHED.matchEntire(key.trim())
            if (slashed != null) {
                source = slashed.groupValues[1]
                slashed.groupValues[2].forEach { flag ->
                    flags = flags or when (flag) {
                        'i' -> Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
                        's' -> Pattern.DOTALL
                        'm' -> Pattern.MULTILINE
                        'u' -> Pattern.UNICODE_CASE
                        else -> 0
                    }
                }
            }
            return Pattern.compile(source, flags)
        }

        private val SLASHED = Regex("^/(.+)/([gimsuy]*)$", RegexOption.DOT_MATCHES_ALL)
    }
}
