package io.github.mangi.eta.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkingMarkdownProjectionTest {
    @Test
    fun sentencesAndParagraphsBecomeSeparateItems() {
        assertEquals("- 先规划布局。\n- 再写文件。\n- 最后返回路径。",
            ThinkingMarkdownProjection.format("先规划布局。再写文件。\n最后返回路径。"))
        assertEquals("- Plan the scene.\n- Write the HTML.",
            ThinkingMarkdownProjection.format("Plan the scene. Write the HTML."))
    }

    @Test
    fun streamFragmentsRemainOneSentenceUntilASentenceBoundaryArrives() {
        val fragments = listOf("Plan", "ning the", " scene.", " Write", " the file.")
        var source = ""
        fragments.forEach { fragment ->
            source += fragment
            assertEquals("- ${source.trim()}", ThinkingMarkdownProjection.format(source).replace("\n- ", " "))
        }
    }

    @Test
    fun existingMarkdownCodeLinksAndMathRemainIntact() {
        val source = "# Plan\n- Existing item\n```html\n<svg>v1.2</svg>\n```\n$$\nx = 1.2\n$$"
        assertEquals(source, ThinkingMarkdownProjection.format(source))
        assertEquals("- Use `v1.2`. Keep [the link](https://example.com/a.b).",
            ThinkingMarkdownProjection.format("Use `v1.2`. Keep [the link](https://example.com/a.b)."))
        val nestedMarker = "```text\n```kotlin\nval text = 1\n```\n继续分析。"
        assertEquals("```text\n```kotlin\nval text = 1\n```\n- 继续分析。", ThinkingMarkdownProjection.format(nestedMarker))
    }

    @Test
    fun thinkingFormattingDoesNotChangeTheOriginalSourceOrAnswerRendering() {
        val source = "规划布局。写入文件。"
        val parser = StreamingGfmParserSession()
        val thinking = parser.parse(source, isComplete = true, thinking = true)
        assertEquals(source, thinking.originalSource)
        assertTrue(thinking.renderedSource.startsWith("- "))
        assertTrue(thinking.renderedSource.contains("\n- "))
        val answer = parser.parse(source, isComplete = true)
        assertEquals(source, answer.renderedSource)
        assertFalse(answer.thinking)
    }
}
