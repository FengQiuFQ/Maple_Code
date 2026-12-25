package io.github.mangi.eta.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownSyntaxTest {
    private fun tokens(code: String, language: String) = markdownSyntaxTokens(code, language).map {
        code.substring(it.start, it.end) to it.kind
    }

    @Test
    fun kotlinUsesAllSixDeclaredRolesWithoutChangingText() {
        val code = "class Greeter { fun greet() = print(\"Hi\" + 42) // note\n}"
        val found = tokens(code, "kt")
        assertTrue("class" to MarkdownSyntaxKind.Keyword in found)
        assertTrue("Greeter" to MarkdownSyntaxKind.Type in found)
        assertTrue("greet" to MarkdownSyntaxKind.Function in found)
        assertTrue("\"Hi\"" to MarkdownSyntaxKind.String in found)
        assertTrue("42" to MarkdownSyntaxKind.Number in found)
        assertTrue("// note" to MarkdownSyntaxKind.Comment in found)
        val ranges = markdownSyntaxTokens(code, "kotlin")
        assertEquals(code, buildString {
            var position = 0
            for (range in ranges) { append(code.substring(position, range.end)); position = range.end }
            append(code.substring(position))
        })
    }

    @Test
    fun stringsAndCommentsOwnTheirContentsIncludingIncompleteStreams() {
        val code = "val s = \"fun fake() 42 // x\" /* class Hidden */\n\"unfinished \\" + "\""
        val found = tokens(code, "kotlin")
        assertEquals(2, found.count { it.second == MarkdownSyntaxKind.String })
        assertEquals(1, found.count { it.second == MarkdownSyntaxKind.Comment })
        assertFalse(found.any { it.first == "fake" || it.first == "Hidden" || it.first == "42" })
        assertEquals(listOf("/* open" to MarkdownSyntaxKind.Comment), tokens("/* open", "java"))
    }

    @Test
    fun pythonTripleQuotesAndAdjacentCommentsStaySingleRanges() {
        val code = "x='''first\n# still string\nlast'''\ny=1#comment"
        val found = tokens(code, "py")
        assertEquals(1, found.count { it.second == MarkdownSyntaxKind.String })
        assertTrue("#comment" to MarkdownSyntaxKind.Comment in found)
    }

    @Test
    fun jsonKeysStayPlainWhileValuesUseStringNumberAndLiteralRoles() {
        val found = tokens("{\"key\":\"value\",\"count\":1.25e-3,\"ok\":true}", "jsonc")
        assertFalse(found.any { it.first == "\"key\"" || it.first == "\"count\"" })
        assertTrue("\"value\"" to MarkdownSyntaxKind.String in found)
        assertTrue("1.25e-3" to MarkdownSyntaxKind.Number in found)
        assertTrue("true" to MarkdownSyntaxKind.Keyword in found)
    }

    @Test
    fun aliasesCaseAndUnknownFencesArePredictable() {
        assertEquals("typescript", markdownSyntaxLanguage(" TSX "))
        assertEquals("cpp", markdownSyntaxLanguage("c++"))
        assertEquals("powershell", markdownSyntaxLanguage("pwsh"))
        assertTrue(markdownSyntaxTokens("class Example", "maple-card").isEmpty())
        assertTrue(markdownSyntaxTokens("class Example", null).isEmpty())
        assertTrue(tokens("SELECT max(x) FROM rows -- end", "sql").contains("SELECT" to MarkdownSyntaxKind.Keyword))
    }

    @Test
    fun characterAndTokenBudgetsLeaveLargeOutputUntouched() {
        assertTrue(markdownSyntaxTokens("1".repeat(MARKDOWN_SYNTAX_MAX_CHARS + 1), "kotlin").isEmpty())
        val code = "1 ".repeat(MARKDOWN_SYNTAX_MAX_TOKENS + 100)
        val found = markdownSyntaxTokens(code, "kotlin")
        assertEquals(MARKDOWN_SYNTAX_MAX_TOKENS, found.size)
        assertTrue(found.zipWithNext().all { (a, b) -> a.end <= b.start })
        assertTrue(found.all { it.start >= 0 && it.end <= code.length && it.start < it.end })
    }

    @Test
    fun unicodeKeepsUtf16OffsetsAndMarkupCommentsAreNotCode() {
        val code = "// 中文 😀\nfun greet() = \"你好😀\""
        val found = tokens(code, "kotlin")
        assertTrue("// 中文 😀" to MarkdownSyntaxKind.Comment in found)
        assertTrue("\"你好😀\"" to MarkdownSyntaxKind.String in found)
        val xml = tokens("<!-- <fake> --> <tag attr=\"value\">", "html")
        assertTrue("<!-- <fake> -->" to MarkdownSyntaxKind.Comment in xml)
        assertTrue("tag" to MarkdownSyntaxKind.Keyword in xml)
    }
}
