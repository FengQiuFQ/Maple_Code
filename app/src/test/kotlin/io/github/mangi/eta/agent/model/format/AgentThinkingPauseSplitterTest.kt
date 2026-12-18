package io.github.mangi.eta.agent.model.format

import org.junit.Assert.assertEquals
import org.junit.Test

class AgentThinkingPauseSplitterTest {
    private fun shown(vararg deltas: Pair<Long, String>): String {
        val splitter = AgentThinkingPauseSplitter()
        return deltas.joinToString("") { (at, delta) -> splitter.accept(delta, at) }
    }

    @Test
    fun summariesArrivingAfterAPauseStartNewLines() {
        assertEquals(
            "Building pelican bicycle SVG\nPlanning pelican composition\nMapping animated SVG",
            shown(
                0L to "Building pelican",
                40L to " bicycle SVG",
                3_400L to "Planning pelican composition",
                7_100L to " Mapping animated SVG",
            ),
        )
    }

    @Test
    fun continuousStreamingIsLeftUntouched() {
        val deltas = listOf("先规划", "布局，", "再写", "文件。\n", "最后返回", "路径。")
        assertEquals(deltas.joinToString(""), shown(*deltas.mapIndexed { i, d -> i * 60L to d }.toTypedArray()))
    }

    @Test
    fun existingLineBreaksAreNotDoubled() {
        assertEquals("**Plan**\n\nWrite the file", shown(0L to "**Plan**\n", 4_000L to "\nWrite the file"))
        assertEquals("First\nSecond", shown(0L to "First\n", 4_000L to "Second"))
    }

    @Test
    fun aLoneSpaceAfterThePauseDoesNotSwallowTheBreak() {
        assertEquals("Sketching layout \nRefining geometry", shown(0L to "Sketching layout", 3_000L to " ", 3_020L to "Refining geometry"))
    }
}
