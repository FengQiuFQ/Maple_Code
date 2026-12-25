package io.github.mangi.eta.ui.markdown

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginFenceMarkdownTest {
    @Test
    fun onlyRealClosingMarkersCanActivateAPluginFence() {
        val parser = StreamingGfmParserSession()
        val complete = parser.parse("```maple-card\nbody\n```", isComplete = true)
        assertTrue((complete.document.blocks.single() as MarkdownCode).closed)
        val incomplete = parser.parse("```maple-card\nbody", isComplete = true)
        assertFalse((incomplete.document.blocks.single() as MarkdownCode).closed)
        val projected = parser.parse("```maple-card\nbody", isComplete = false)
        assertFalse((projected.document.blocks.single() as MarkdownCode).closed)
    }

    @Test
    fun tildeAndQuotedFencesKeepTheirOriginalBodyAndRealClosingMarker() {
        val parser = StreamingGfmParserSession()
        val tilde = parser.parse("~~~maple-card\n 中文 😀\n\n~~~", isComplete = true)
        val code = tilde.document.blocks.single() as MarkdownCode
        assertTrue(code.closed)
        assertEquals(" 中文 😀\n", code.text.text)
        val quoted = parser.parse("> ```maple-card\n> body\n> ```", isComplete = true)
        val nested = (quoted.document.blocks.single() as MarkdownQuote).blocks.single() as MarkdownCode
        assertTrue(nested.closed)
        assertEquals("body", nested.text.text)
    }
}
