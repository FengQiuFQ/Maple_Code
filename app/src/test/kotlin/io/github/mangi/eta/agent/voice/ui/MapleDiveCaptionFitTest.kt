package io.github.mangi.eta.agent.voice.ui

import android.icu.text.BreakIterator
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MapleDiveCaptionFitTest {
    private val measurers = mutableMapOf<Float, TextMeasurer>()

    @Test
    fun completeReplyKeepsAllLinesAtThePreferredSizeWhenSpaceAllows() {
        val text = (1..7).joinToString("\n") { "第 $it 行正文" }
        val layout = fit(text, width = 360, height = 360)

        assertEquals(22f, layout.layoutInput.style.fontSize.value, 0f)
        assertEquals(7, layout.lineCount)
        assertEquals(text.length, mapleDiveCaptionPageEnd(layout, 360))
        assertFalse(layout.hasVisualOverflow)
    }

    @Test
    fun replyShrinksOnlyEnoughToFitTheActualAvailableHeight() {
        val text = (1..9).joinToString("\n") { "第 $it 行正文" }
        val layout = fit(text, width = 360, height = 235)

        assertTrue(layout.layoutInput.style.fontSize.value in 14f..<22f)
        assertTrue(layout.size.height <= 235)
        assertEquals(text.length, mapleDiveCaptionPageEnd(layout, 235))
        val nextSize = layout.layoutInput.style.fontSize.value + 1f
        assertTrue(measure(text, 360, nextSize).size.height > 235)
    }

    @Test
    fun narrowAndLargeSystemTextUseReadablePagesWithoutLosingAnyCharacters() {
        val text = (1..24).joinToString("\n\n") {
            "第 $it 段：保留完整回答，含空格、emoji 👩🏽‍💻、组合字符 e\u0301 和换行。"
        }
        for ((width, height, scale) in listOf(Triple(288, 350, 1f), Triple(288, 350, 1.8f), Triple(680, 160, 1f))) {
            val fit = fit(text, width, height, scale)
            assertEquals(14f, fit.layoutInput.style.fontSize.value, 0f)
            val pages = mutableListOf<String>()
            val boundaries = BreakIterator.getCharacterInstance().apply { setText(text) }
            var offset = 0
            while (offset < text.length) {
                val remaining = measure(text.substring(offset), width, 14f, scale)
                val end = mapleDiveCaptionPageEnd(remaining, height) { measure(it, width, 14f, scale).size.height }
                assertTrue("A readable whole line must fit $width x $height at $scale", end > 0)
                val page = text.substring(offset, offset + end)
                val visible = measure(page.trimEnd('\r', '\n'), width, 14f, scale)
                assertTrue("A page must stay inside the available height", visible.size.height <= height)
                pages += page
                offset += end
                assertTrue("A page split a grapheme at $offset", boundaries.isBoundary(offset))
                assertTrue("Pagination did not advance", pages.size <= text.length)
            }
            assertTrue(pages.size > 1)
            assertEquals(text, pages.joinToString(""))
            assertTrue(pages.first().startsWith("第 1 段"))
            assertTrue(pages.last().endsWith("和换行。"))
        }
    }

    @Test
    fun streamingOnlyShrinksWhenNeededAndNeverRemeasuresAnAlreadyFullPage() {
        val fitter = MapleDivePageFitter(start = 0, preferredSize = 22f, height = 130)
        var measures = 0
        var text = ""
        fun append(chunk: String): Pair<String, TextStyle> {
            text += chunk
            return fitter.fit(text) { body, size ->
                measures++
                measure(body, 288, size)
            }
        }
        val initial = append("一\n二\n三\n四\n五")
        assertTrue(initial.second.fontSize.value < 22f)
        val afterShrink = measures
        assertEquals(initial.second, append("六").second)
        assertEquals(afterShrink + 1, measures)
        val full = append("\n七\n八\n九\n十")
        assertTrue(full.first.length in 1..<text.length)
        val beforeBurst = measures
        repeat(256) { assertEquals(full, append("后续")) }
        assertEquals(beforeBurst, measures)
        val next = MapleDivePageFitter(full.first.length, 22f, 130)
            .fit(text) { body, size -> measure(body, 288, size) }
        assertTrue(next.first.isNotEmpty())
        assertTrue(text.startsWith(full.first + next.first))
        println("DIVE_LAYOUT appended_chunks=256 extra_measures=${measures - beforeBurst}")
    }

    @Test
    fun pageBoundaryDoesNotMoveWhenTheStreamAppendsMoreParagraphs() {
        val first = (1..12).joinToString("\n") { "第 $it 行，持续显示完整内容。" }
        val extended = first + "\n" + "后来到达的正文。".repeat(100)
        val firstLayout = fit(first, width = 288, height = 130)
        val extendedLayout = fit(extended, width = 288, height = 130)

        assertEquals(14f, firstLayout.layoutInput.style.fontSize.value, 0f)
        assertEquals(firstLayout.layoutInput.style.fontSize, extendedLayout.layoutInput.style.fontSize)
        val end = mapleDiveCaptionPageEnd(firstLayout, 130)
        assertTrue(end in 1..<first.length)
        assertEquals(end, mapleDiveCaptionPageEnd(extendedLayout, 130))
        assertEquals(first.substring(0, end), extended.substring(0, end))
    }

    @Test
    fun partialLastLineWaitsForAWholeLineInsteadOfCroppingItsTop() {
        val layout = measure("第一行\n第二行\n第三行", width = 288, size = 22f)
        val firstLineHeight = ceil(layout.getLineBottom(0)).toInt()

        assertEquals(0, mapleDiveCaptionPageEnd(layout, firstLineHeight - 1))
        assertEquals(layout.getLineEnd(0), mapleDiveCaptionPageEnd(layout, firstLineHeight))
        assertEquals(layout.getLineEnd(0), mapleDiveCaptionPageEnd(layout, ceil(layout.getLineBottom(1)).toInt() - 1))
    }

    @Test
    fun readingTimeScalesWithVisibleGraphemesInsteadOfExpiringLongRepliesAtNineSeconds() {
        assertEquals(3_000L, mapleDiveCaptionReadDuration("收到"))
        assertEquals(20_000L, mapleDiveCaptionReadDuration("字".repeat(240)))
        assertEquals(mapleDiveCaptionReadDuration("字".repeat(30)), mapleDiveCaptionReadDuration("👨‍👩‍👧‍👦".repeat(30)))
    }

    private fun fit(text: String, width: Int, height: Int, scale: Float = 1f) =
        fitMapleDiveCaption(22f, 14f, height) { measure(text, width, it, scale) }

    private fun measure(text: String, width: Int, size: Float, scale: Float = 1f): TextLayoutResult {
        val measurer = measurers.getOrPut(scale) {
            val context = RuntimeEnvironment.getApplication()
            TextMeasurer(
                defaultFontFamilyResolver = createFontFamilyResolver(context),
                defaultDensity = Density(1f, scale),
                defaultLayoutDirection = LayoutDirection.Ltr,
                defaultLocaleList = LocaleList(context.resources.configuration.locales.toLanguageTags()),
            )
        }
        return measurer.measure(
            text,
            style = TextStyle(fontSize = size.sp, lineHeight = (size * 1.45f).sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
            constraints = Constraints(maxWidth = width),
        )
    }
}
