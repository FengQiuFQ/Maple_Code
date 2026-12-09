package io.github.mangi.eta.ui.markdown

import android.app.Application
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class StaticMarkdownDocumentCacheTest {
    private val style = MarkdownInlineStyle.Default

    @Test
    fun parsingAnAlreadyCachedDocumentReusesItsTree() {
        val cache = cache()
        val document = cache.parse("**相同的内容**", style)

        assertSame(document, cache.parse("**相同的内容**", style))
    }

    @Test
    fun concurrentRequestsForTheSameDocumentShareOneTree() {
        val cache = cache()
        val executor = Executors.newFixedThreadPool(8)
        val ready = CountDownLatch(8)
        val start = CountDownLatch(1)
        try {
            val requests = (0 until 8).map {
                executor.submit(Callable {
                    ready.countDown()
                    check(start.await(10, TimeUnit.SECONDS))
                    cache.parse("**并发显示的同一份文档**", style)
                })
            }
            check(ready.await(10, TimeUnit.SECONDS))
            start.countDown()
            val document = requests.first().get(20, TimeUnit.SECONDS)

            requests.forEach { assertSame(document, it.get(20, TimeUnit.SECONDS)) }
        } finally {
            start.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun differentThemeStylesKeepSeparateTrees() {
        val cache = cache()
        val content = "[链接](https://example.com)"
        val original = cache.parse(content, style)
        val changedStyle = style.copy(linkColor = Color.Red)

        val changed = cache.parse(content, changedStyle)

        assertNotSame(original, changed)
        assertEquals(changedStyle, changed.inlineStyle)
        assertSame(original, cache.parse(content, style))
    }

    @Test
    fun smallDocumentsRespectTheEntryBudgetAndLeastRecentlyUsedOrder() {
        val cache = cache()
        val first = cache.parse("第一条", style)
        cache.parse("第二条", style)
        cache.parse("第三条", style)
        cache.parse("第四条", style)
        assertSame(first, cache.get("第一条", style))

        cache.parse("第五条", style)

        assertSame(first, cache.get("第一条", style))
        assertNull(cache.get("第二条", style))
        assertNotNull(cache.get("第三条", style))
        assertNotNull(cache.get("第四条", style))
        assertNotNull(cache.get("第五条", style))
    }

    @Test
    fun totalSourceCharactersEvictBeforeTheEntryLimitIsReached() {
        val cache = cache()
        val first = "甲".repeat(40)
        val second = "乙".repeat(40)
        val third = "丙".repeat(40)
        cache.parse(first, style)
        val retained = cache.parse(second, style)

        val latest = cache.parse(third, style)

        assertNull(cache.get(first, style))
        assertSame(retained, cache.get(second, style))
        assertSame(latest, cache.get(third, style))
    }

    @Test
    fun oversizedStaticDocumentIsParsedWithoutDisplacingSmallerDocuments() {
        val cache = cache()
        val small = cache.parse("保留的短回复", style)
        val oversized = "长".repeat(61)

        val rendered = cache.parse(oversized, style)

        assertEquals(oversized, (rendered.blocks.single() as MarkdownParagraph).text.text)
        assertNull(cache.get(oversized, style))
        assertSame(small, cache.get("保留的短回复", style))
    }

    @Test
    fun streamingHandoffUsesTheSameSingleDocumentAdmissionLimit() {
        val cache = cache()
        val small = cache.parse("流式交接前的小文档", style)
        val oversized = StreamingGfmParserSession().parse("大".repeat(61), isComplete = true)

        cache.put(oversized)

        assertNull(cache.get(oversized.originalSource, style))
        assertSame(small, cache.get("流式交接前的小文档", style))

        val accepted = StreamingGfmParserSession().parse("界".repeat(60), isComplete = true)
        cache.put(accepted)
        assertSame(accepted.document, cache.get(accepted.originalSource, style))
    }

    private fun cache() = StaticMarkdownDocumentCache(
        sourceCharBudget = 100,
        maxEntries = 4,
        maxDocumentSourceChars = 60,
    )
}
