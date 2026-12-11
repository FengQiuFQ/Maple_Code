package io.github.mangi.eta.agent.model.provider

/**
 * 把正文里内联的思考标签（`<think>…</think>`、`<thinking>…</thinking>`）拆成思考与正文两路。
 *
 * 部分模型或网关不提供 reasoning 字段，而是把推理直接写在 content 开头。流式下标签可能被拆到
 * 两个分片里，所以疑似标签前缀会先留在缓冲区，等能判断时再放出；其余内容到达即放出，不拖慢正文。
 *
 * 只认回答开头（前导空白之后）的开标签：正文已经开始后再出现的 `<think>` 当作普通文字，
 * 避免把模型讲解标签用法的内容误判为思考。思考结束后紧跟的空行一并去掉。
 */
internal class InlineThinkTagParser {
    data class Segment(val thinking: Boolean, val text: String)

    private val pending = StringBuilder()
    private var inThinking = false
    private var visibleStarted = false
    private var trimAfterClose = false

    /** 是否解析出过思考内容。 */
    var sawThinking: Boolean = false
        private set

    fun accept(delta: String): List<Segment> {
        if (delta.isEmpty()) return emptyList()
        pending.append(delta)
        val out = ArrayList<Segment>(2)
        drain(out, final = false)
        return out
    }

    /** 流结束：缓冲区里剩下的内容按当前状态放出。 */
    fun flush(): List<Segment> {
        if (pending.isEmpty()) return emptyList()
        val out = ArrayList<Segment>(1)
        drain(out, final = true)
        if (pending.isNotEmpty()) {
            emit(out, inThinking, pending.toString())
            pending.setLength(0)
        }
        return out
    }

    private fun drain(out: MutableList<Segment>, final: Boolean) {
        while (pending.isNotEmpty()) {
            if (inThinking) {
                val close = findTag(CLOSE_TAGS)
                if (close != null) {
                    emit(out, thinking = true, text = pending.substring(0, close.first))
                    pending.delete(0, close.first + close.second)
                    inThinking = false
                    trimAfterClose = true
                    continue
                }
                // 结尾可能是被拆开的闭标签，先留下这一段。
                val keep = if (final) 0 else partialSuffixLength(CLOSE_TAGS)
                emit(out, thinking = true, text = pending.substring(0, pending.length - keep))
                pending.delete(0, pending.length - keep)
                return
            }

            if (trimAfterClose) {
                val firstNonBlank = pending.indexOfFirst { !it.isWhitespace() }
                if (firstNonBlank < 0) {
                    if (final) pending.setLength(0)
                    return
                }
                pending.delete(0, firstNonBlank)
                trimAfterClose = false
            }

            if (!visibleStarted) {
                val leading = pending.indexOfFirst { !it.isWhitespace() }
                if (leading < 0) {
                    // 只有空白：还不能判断后面是不是开标签。
                    if (final) visibleStarted = true else return
                } else {
                    val rest = pending.substring(leading)
                    val open = OPEN_TAGS.firstOrNull { rest.startsWith(it, ignoreCase = true) }
                    if (open != null) {
                        pending.delete(0, leading + open.length)
                        inThinking = true
                        sawThinking = true
                        continue
                    }
                    if (!final && OPEN_TAGS.any { it.startsWith(rest, ignoreCase = true) }) return
                    visibleStarted = true
                }
            }

            emit(out, thinking = false, text = pending.toString())
            pending.setLength(0)
            return
        }
    }

    private fun emit(out: MutableList<Segment>, thinking: Boolean, text: String) {
        if (text.isEmpty()) return
        val last = out.lastOrNull()
        if (last != null && last.thinking == thinking) {
            out[out.lastIndex] = last.copy(text = last.text + text)
        } else {
            out += Segment(thinking, text)
        }
    }

    /** 缓冲区里最早出现的标签：起点与长度。 */
    private fun findTag(tags: List<String>): Pair<Int, Int>? {
        val text = pending.toString()
        var best: Pair<Int, Int>? = null
        for (tag in tags) {
            val index = text.indexOf(tag, ignoreCase = true)
            if (index >= 0 && (best == null || index < best.first)) best = index to tag.length
        }
        return best
    }

    /** 缓冲区末尾与某个标签开头重合的最长长度。 */
    private fun partialSuffixLength(tags: List<String>): Int {
        val text = pending.toString()
        var longest = 0
        for (tag in tags) {
            val max = minOf(tag.length - 1, text.length)
            for (length in max downTo 1) {
                if (length <= longest) break
                if (text.regionMatches(text.length - length, tag, 0, length, ignoreCase = true)) {
                    longest = length
                    break
                }
            }
        }
        return longest
    }

    private companion object {
        val OPEN_TAGS = listOf("<thinking>", "<think>")
        val CLOSE_TAGS = listOf("</thinking>", "</think>")
    }
}
