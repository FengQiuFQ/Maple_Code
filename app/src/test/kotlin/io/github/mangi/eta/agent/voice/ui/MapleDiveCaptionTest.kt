package io.github.mangi.eta.agent.voice.ui

import android.icu.text.BreakIterator
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.BroadcastFrameClock
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MapleDiveCaptionTest {
    @Test
    fun captionUsesGfmStylesAndOnlyShowsLinkLabels() {
        val parser = io.github.mangi.eta.ui.markdown.StreamingGfmParserSession()
        val text = parser.caption("# 标题\n\n- **粗体** 和 *斜体*\n- [说明](https://example.test)\n\n```kt\n**原样**\n```", true)
        assertEquals("标题\n• 粗体 和 斜体\n• 说明\n**原样**", text.text.trimEnd())
        assertTrue(text.spanStyles.any { it.item.fontStyle == androidx.compose.ui.text.font.FontStyle.Italic })
        assertTrue(text.spanStyles.any { it.item.textDecoration == androidx.compose.ui.text.style.TextDecoration.Underline })
        assertTrue(text.spanStyles.any { it.item.fontWeight != null })
        assertTrue(text.getLinkAnnotations(0, text.length).isEmpty())
        val open = parser.caption("先**打开设置", false)
        val closed = parser.caption("先**打开设置**，再输入 `A*B`", true)
        assertEquals("先打开设置", open.text)
        assertTrue(closed.text.startsWith(open.text))
        assertTrue(closed.text.contains("A*B"))
        assertTrue(closed.subSequence(1, 4).spanStyles.isNotEmpty())
    }

    @Test
    fun firstCompleteGraphemeIsPublishedBeforeAnyFrame() {
        Frames().use { frames ->
            val first = "👨‍👩‍👧‍👦"
            frames.reveal(first + "已经收到")
            assertEquals(first, frames.shown)
            assertEquals(0L, frames.elapsedMs)
            frames.finish()
            frames.assertWholeGraphemes(first + "已经收到")
        }
    }

    @Test
    fun longChunkCatchesUpWithinTwentyFramesComparedWithPreviousPacing() {
        val text = "逐字浮屏字幕".repeat(400)
        val currentMs = Frames().use { frames ->
            frames.reveal(text)
            frames.finish()
            assertEquals(text, frames.shown)
            frames.assertWholeGraphemes(text)
            frames.elapsedMs
        }
        val previousMs = Frames().use { frames ->
            frames.revealPreviousPacing(text)
            frames.finish(maxFrames = 1_000)
            assertEquals(text, frames.shown)
            frames.elapsedMs
        }
        println("DIVE_CAPTION chars=${text.length} virtual_ms=$previousMs->$currentMs")
        assertTrue("Current: $currentMs ms, previous: $previousMs ms", currentMs <= 320)
        assertTrue("Current: $currentMs ms, previous: $previousMs ms", previousMs >= currentMs * 8)
    }

    @Test
    fun appendedTargetsKeepVisibleProgressWithoutReplayingEarlierText() {
        Frames().use { frames ->
            var text = "开场👩🏽‍💻" + "已经收到的正文".repeat(30)
            frames.reveal(text)
            repeat(3) { frames.frame() }
            repeat(8) {
                val before = frames.shown
                text += " 新增🇨🇦e\u0301"
                val start = frames.updates.size
                frames.reveal(text)
                frames.frame()
                assertTrue(frames.updates.drop(start).all { it.startsWith(before) })
            }
            frames.finish()
            assertEquals(text, frames.shown)
            assertTrue(frames.updates.zipWithNext().all { (before, after) -> after.startsWith(before) })
            frames.assertWholeGraphemes(text)
        }
    }

    @Test
    fun continuousUpdatesShareTheOriginalCatchUpDeadline() {
        Frames().use { frames ->
            var text = "开场👩🏽‍💻" + "已经收到的正文".repeat(40)
            frames.reveal(text, latestContent = { text })
            repeat(20) {
                text += " 新增🇨🇦e\u0301"
                frames.frame()
            }
            frames.finish()
            assertEquals(text, frames.shown)
            assertTrue("Streaming restarted the catch-up deadline: ${frames.elapsedMs}", frames.elapsedMs <= 336)
            assertTrue(frames.updates.zipWithNext().all { (before, after) -> after.startsWith(before) })
            frames.assertWholeGraphemes(text)
        }
    }

    @Test
    fun appendedCombiningMarkCompletesVisibleGraphemeWithoutRestarting() {
        Frames().use { frames ->
            frames.reveal("e")
            assertEquals("e", frames.shown)
            val text = "e\u0301👩🏽‍💻后续"
            frames.reveal(text)
            assertEquals("e\u0301", frames.shown)
            val start = frames.updates.lastIndex
            frames.finish()
            assertEquals(text, frames.shown)
            frames.assertWholeGraphemes(text, start)
        }
    }

    @Test
    fun surrogateSplitAcrossStreamChunksWaitsForTheWholeCharacter() {
        Frames().use { frames ->
            frames.reveal("\uD83D")
            assertEquals("", frames.shown)
            val text = "👩🏽‍💻完整字符"
            frames.reveal(text)
            assertEquals("👩🏽‍💻", frames.shown)
            frames.finish()
            frames.assertWholeGraphemes(text)
            assertEquals(text, frames.shown)
        }
    }

    @Test
    fun missedFramesCatchUpAndReplacementStartsWithACompleteGrapheme() {
        Frames().use { frames ->
            frames.reveal("之前的正文".repeat(400))
            frames.frame()
            frames.frame(400)
            assertTrue(frames.finished)
            val replacement = "🇨🇦替换正文"
            frames.reveal(replacement)
            assertEquals("🇨🇦", frames.shown)
            val start = frames.updates.lastIndex
            frames.finish()
            assertEquals(replacement, frames.shown)
            frames.assertWholeGraphemes(replacement, start)
        }
    }

    private class Frames : AutoCloseable {
        private val clock = BroadcastFrameClock()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + clock)
        private val looper = shadowOf(Looper.getMainLooper())
        private val startedMs = SystemClock.uptimeMillis()
        private var job: Job? = null
        var shown = ""
            private set
        val updates = mutableListOf<String>()
        val elapsedMs get() = SystemClock.uptimeMillis() - startedMs
        val finished get() = job?.isCompleted == true

        fun reveal(text: String, latestContent: () -> String = { text }) {
            job?.cancel()
            job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                revealMapleDiveCaption(text, shown, BreakIterator.getCharacterInstance(), latestContent) { publish(it) }
            }
        }

        // The original implementation runs against the same virtual looper as the frame clock.
        fun revealPreviousPacing(text: String) {
            job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val iterator = BreakIterator.getCharacterInstance().apply { setText(text) }
                var end = 0
                while (end < text.length) {
                    repeat(1 + (text.length - end) / 96) {
                        if (end < text.length) end = iterator.following(end)
                    }
                    publish(text.substring(0, end))
                    if (end < text.length) delay(32)
                }
            }
        }

        fun frame(ms: Long = 16) {
            looper.idleFor(Duration.ofMillis(ms))
            clock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
            looper.idle()
        }

        fun finish(maxFrames: Int = 24) {
            repeat(maxFrames) {
                if (finished) return
                frame()
            }
            assertTrue("Caption still pending after $elapsedMs ms", finished)
        }

        fun assertWholeGraphemes(text: String, fromUpdate: Int = 0) {
            val iterator = BreakIterator.getCharacterInstance().apply { setText(text) }
            updates.drop(fromUpdate).forEach {
                assertTrue(text.startsWith(it))
                assertTrue("Split grapheme at ${it.length}", iterator.isBoundary(it.length))
            }
        }

        private fun publish(text: String) {
            shown = text
            updates += text
        }

        override fun close() {
            scope.cancel()
            looper.idle()
        }
    }
}
