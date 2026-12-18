package io.github.mangi.eta.ui.markdown

import android.util.LruCache
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

internal val staticMarkdownDocumentCache = StaticMarkdownDocumentCache()

/**
 * 缓存权重使用 UTF-16 源码字符数，并为短文档计入最低权重来限制条目数。
 * 这不是精确堆字节预算：语法树和富文本对象的放大率随内容结构变化。
 */
internal class StaticMarkdownDocumentCache(
    sourceCharBudget: Int = 512 * 1024,
    maxEntries: Int = 96,
    private val maxDocumentSourceChars: Int = (sourceCharBudget / 4).coerceAtLeast(1),
) {
    init {
        require(sourceCharBudget > 0 && maxEntries > 0)
        require(maxDocumentSourceChars in 1..sourceCharBudget)
    }

    private val minimumEntryWeight =
        ((sourceCharBudget.toLong() + maxEntries - 1) / maxEntries).toInt()
    private val cache = object : LruCache<Triple<String, MarkdownInlineStyle, Boolean>, MarkdownDocument>(sourceCharBudget) {
        override fun sizeOf(key: Triple<String, MarkdownInlineStyle, Boolean>, value: MarkdownDocument): Int =
            key.first.length.coerceAtLeast(minimumEntryWeight)
    }
    private val inFlight = ConcurrentHashMap<Triple<String, MarkdownInlineStyle, Boolean>, FutureTask<MarkdownDocument>>()

    fun get(content: String, style: MarkdownInlineStyle, thinking: Boolean = false): MarkdownDocument? =
        cache.get(Triple(content, style, thinking))

    fun put(snapshot: StreamingGfmSnapshot) {
        if (snapshot.isComplete) admit(snapshot.originalSource, snapshot.document, snapshot.thinking)
    }

    fun parse(content: String, style: MarkdownInlineStyle, thinking: Boolean = false): MarkdownDocument {
        val key = Triple(content, style, thinking)
        cache.get(key)?.let { return it }
        // 同一文档的多个可见入口共享一次后台解析；不占缓存预算的巨型文档也能合并在途请求。
        val task = inFlight.computeIfAbsent(key) {
            FutureTask {
                cache.get(key) ?: StreamingGfmParserSession().parse(content, isComplete = true, style = style, thinking = thinking)
                    .document.also { admit(content, it, thinking) }
            }
        }
        try {
            task.run()
            return task.get()
        } catch (failure: ExecutionException) {
            throw failure.cause ?: failure
        } finally {
            if (task.isDone) inFlight.remove(key, task)
        }
    }

    private fun admit(content: String, document: MarkdownDocument, thinking: Boolean) {
        // 巨型回复仍完整显示，但不挤出整批小文档；流式交接和静态解析共用准入边界。
        if (content.length > maxDocumentSourceChars) return
        cache.put(Triple(content, document.inlineStyle, thinking), document)
    }
}
