package io.github.mangi.eta.ui.components.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkingTimeTest {
    @Test
    fun secondsShowFromFirstSecondWhenReasoningIsShown() {
        assertFalse(thinkingSecondsVisible(reasoningShown = true, seconds = 0))
        assertTrue(thinkingSecondsVisible(reasoningShown = true, seconds = 1))
    }

    @Test
    fun secondsWaitUntilFifthSecondWithoutReasoningText() {
        (0 until HIDDEN_REASONING_SECONDS_FROM).forEach { seconds ->
            assertFalse(thinkingSecondsVisible(reasoningShown = false, seconds = seconds))
        }
        assertTrue(thinkingSecondsVisible(reasoningShown = false, seconds = HIDDEN_REASONING_SECONDS_FROM))
        assertTrue(thinkingSecondsVisible(reasoningShown = false, seconds = 42))
    }
}
