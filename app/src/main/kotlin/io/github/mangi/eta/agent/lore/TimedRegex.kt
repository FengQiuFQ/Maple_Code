package io.github.mangi.eta.agent.lore

import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * 带时间上限的正则执行。用户写的表达式可能回溯爆炸（如 `(a+)+$`），
 * 这里在回溯读取字符时检查截止时间，超时抛出 [RegexTimeout]，调用方按“未命中 / 不替换”处理。
 */
internal object TimedRegex {
    const val DEFAULT_TIMEOUT_NANOS = 30_000_000L

    fun find(pattern: Pattern, text: CharSequence, timeoutNanos: Long = DEFAULT_TIMEOUT_NANOS): Boolean =
        pattern.matcher(DeadlineCharSequence(text, System.nanoTime() + timeoutNanos)).find()

    /** 等同 `Matcher.replaceAll`；超时抛出 [RegexTimeout]，替换串写错抛出 [IllegalArgumentException]。 */
    fun replaceAll(
        pattern: Pattern,
        text: CharSequence,
        replacement: String,
        timeoutNanos: Long = DEFAULT_TIMEOUT_NANOS,
    ): String {
        val matcher: Matcher = pattern.matcher(DeadlineCharSequence(text, System.nanoTime() + timeoutNanos))
        return matcher.replaceAll(replacement)
    }
}

internal class RegexTimeout : RuntimeException() {
    override fun fillInStackTrace(): Throwable = this
}

/** 每读取 1024 次字符检查一次截止时间，正常匹配几乎没有额外开销。 */
private class DeadlineCharSequence(
    private val source: CharSequence,
    private val deadline: Long,
) : CharSequence {
    private var reads = 0

    override val length: Int get() = source.length

    override fun get(index: Int): Char {
        if (++reads and 0x3FF == 0 && System.nanoTime() > deadline) throw RegexTimeout()
        return source[index]
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        DeadlineCharSequence(source.subSequence(startIndex, endIndex), deadline)

    override fun toString(): String = source.toString()
}
