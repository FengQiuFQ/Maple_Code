package io.github.mangi.eta.agent.model.format

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentFileWriteArgumentScannerTest {
    @Test
    fun countsStreamedLinesWithoutKeepingTheBody() {
        val arguments = JSONObject()
            .put("path", "src/counter.js")
            .put("content", "export function a() {\n  return \"x\\\\n\"\n}\n")
            .toString()
        val scanner = AgentFileWriteArgumentScanner()
        var last: AgentFileWriteProgress? = null
        // 逐字符喂入，覆盖转义、引号被拆在两段之间的情况。
        arguments.forEach { char -> scanner.consume(char.toString())?.let { last = it } }

        assertEquals(AgentFileWriteProgress("src/counter.js", 3, 0), last)
        assertEquals(AgentFileChange.written(JSONObject(arguments).getString("content")).added, last?.added)
    }

    @Test
    fun editCountsOldTextAsRemovedAndNewTextAsAdded() {
        val scanner = AgentFileWriteArgumentScanner()
        val arguments = """{"path":"/root/app/index.html","old_text":"<a>\n<b>","new_text":"<a>\n<b>\n<c>\n","replace_all":false}"""

        val halfway = scanner.consume(arguments.substring(0, arguments.indexOf("new_text")))
        assertEquals(AgentFileWriteProgress("/root/app/index.html", 0, 2), halfway)
        assertEquals(AgentFileWriteProgress("/root/app/index.html", 3, 2), scanner.consume(arguments.substring(arguments.indexOf("new_text"))))
    }

    @Test
    fun reportsNothingUntilPathOrBodyAppears() {
        val scanner = AgentFileWriteArgumentScanner()
        assertNull(scanner.consume("""{"pa"""))
        assertNull(scanner.consume("""th":"/a/b"""))
        assertEquals(AgentFileWriteProgress("/a/b.txt", 0, 0), scanner.consume(""".txt","""))
        assertEquals(AgentFileWriteProgress("/a/b.txt", 1, 0), scanner.consume(""""content":"A\u000a""""))
    }

    @Test
    fun nestedValuesWithTheSameKeysAreIgnored() {
        val scanner = AgentFileWriteArgumentScanner()
        val progress = scanner.consume("""{"meta":{"content":"a\nb\nc"},"path":"/x","content":"one"}""")
        assertEquals(AgentFileWriteProgress("/x", 1, 0), progress)
    }

    @Test
    fun wrappedWriterStreamsTheSameProgressWithoutCountingEnvelopeOrNestedContent() {
        val scanner = AgentFileWriteArgumentScanner(wrapped = true)
        val args = """{"name":"edit_file","arguments":{"metadata":{"content":"ignore\nthis"},"path":"/a.html","old_text":"old","new_text":"one\ntwo\n"}}"""
        var progress: AgentFileWriteProgress? = null
        args.forEach { scanner.consume(it.toString())?.let { found -> progress = found } }
        assertEquals("edit_file", scanner.toolName)
        assertEquals(AgentFileWriteProgress("/a.html", 2, 1), progress)
    }

    @Test
    fun wrappedArgumentsMayPrecedeTheNameAndNonWritersNeverReportFileProgress() {
        val scanner = AgentFileWriteArgumentScanner(wrapped = true)
        assertNull(scanner.consume("""{"arguments":{"path":"/x","content":"a\nb"},"""))
        assertEquals(AgentFileWriteProgress("/x", 2, 0), scanner.consume(""""name":"write_file"}"""))
        assertNull(AgentFileWriteArgumentScanner(wrapped = true).consume(
            """{"name":"create_note","arguments":{"path":"/x","content":"a\nb"}}"""))
    }
}
