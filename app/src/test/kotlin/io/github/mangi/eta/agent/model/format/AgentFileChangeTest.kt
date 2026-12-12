package io.github.mangi.eta.agent.model.format

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentFileChangeTest {
    @Test
    fun writeCountsEveryLineAndPreviewsOnlyTheStart() {
        val content = (1..20).joinToString("\n", postfix = "\n") { "line $it" }
        val change = AgentFileChange.written(content)

        assertEquals(20, change.added)
        assertEquals(0, change.removed)
        assertEquals(AgentFileChange.MAX_PREVIEW_LINES, change.lines.size)
        assertEquals("line 1", change.lines.first().text)
        assertEquals(20 - AgentFileChange.MAX_PREVIEW_LINES, change.hiddenChanges)
        assertEquals(0, AgentFileChange.written("").added)
    }

    @Test
    fun editShowsTheChangedLinesWithSurroundingContext() {
        val change = AgentFileChange.edited(
            oldText = "a\nb\nc\nd\ne\nf\n",
            newText = "a\nb\nc\nD\nD2\ne\nf\n",
            replacements = 1,
        )

        assertEquals(2, change.added)
        assertEquals(1, change.removed)
        assertEquals(
            listOf(" b", " c", "-d", "+D", "+D2", " e", " f"),
            change.lines.map { "${it.kind.mark}${it.text}" },
        )
        assertEquals(0, change.hiddenChanges)
    }

    @Test
    fun replaceAllMultipliesTheCountsButPreviewsOneOccurrence() {
        val change = AgentFileChange.edited(oldText = "x = 1", newText = "x = 2", replacements = 3)

        assertEquals(3, change.added)
        assertEquals(3, change.removed)
        assertEquals(listOf("-x = 1", "+x = 2"), change.lines.map { "${it.kind.mark}${it.text}" })
        assertEquals(4, change.hiddenChanges)
    }

    @Test
    fun commandKeepsTheFileReferenceReadableAndCarriesTheChange() {
        val command = AgentFileChange.command(
            toolName = "edit_file",
            argumentsJson = JSONObject().put("path", "src/main.js").put("old_text", "a").put("new_text", "a\nb").toString(),
            resultContent = JSONObject().put("ok", true).put("path", "/root/app/src/main.js").put("replacements", 1).toString(),
        )!!

        val reference = AgentFileReference.decode(command)!!
        assertEquals("/root/app/src/main.js", reference.path)
        assertEquals(AgentFileReference.ACTION_EDIT, reference.action)
        val change = AgentFileChange.decode(command)!!
        assertEquals(1, change.added)
        assertEquals(0, change.removed)
        assertEquals(listOf(" a", "+b"), change.lines.map { "${it.kind.mark}${it.text}" })
    }

    @Test
    fun legacyOrDamagedRecordsStillOpenWithoutAChange() {
        val legacy = "maple-file:android:write:/storage/emulated/0/a.txt"
        assertEquals("/storage/emulated/0/a.txt", AgentFileReference.decode(legacy)?.path)
        assertNull(AgentFileChange.decode(legacy))

        val truncated = "$legacy\n{\"added\":3,\"remo"
        assertEquals("/storage/emulated/0/a.txt", AgentFileReference.decode(truncated)?.path)
        assertNull(AgentFileChange.decode(truncated))
    }

    @Test
    fun legacyRecordsAreBackfilledFromTheOriginalCall() {
        val legacy = "maple-file:android:write:/data/user/0/app/files/workspace/page.html"
        val content = (1..30).joinToString("\n") { "<p>$it</p>" }
        val written = AgentFileChange.backfill(
            command = legacy,
            toolName = "write_file",
            argumentsJson = JSONObject().put("path", "workspace/page.html").put("content", content).toString(),
            resultContent = null,
        )!!
        assertEquals(legacy, written.substringBefore('\n'))
        assertEquals("/data/user/0/app/files/workspace/page.html", AgentFileReference.decode(written)?.path)
        val change = AgentFileChange.decode(written)!!
        assertEquals(30, change.added)
        assertEquals(0, change.removed)
        assertEquals("<p>1</p>", change.lines.first().text)

        val edited = AgentFileChange.backfill(
            command = "maple-file:linux:edit:/root/app/main.js",
            toolName = "edit_file",
            argumentsJson = JSONObject().put("old_text", "x = 1").put("new_text", "x = 2").toString(),
            resultContent = JSONObject().put("ok", true).put("replacements", 2).toString(),
        )!!
        assertEquals(2, AgentFileChange.decode(edited)?.added)
        assertEquals(2, AgentFileChange.decode(edited)?.removed)
    }

    @Test
    fun backfillLeavesCompleteOrUnknownRecordsAlone() {
        val legacy = "maple-file:android:write:/storage/emulated/0/a.txt"
        val arguments = JSONObject().put("content", "a\nb").toString()
        val complete = AgentFileChange.backfill(legacy, "write_file", arguments, null)!!
        assertNull(AgentFileChange.backfill(complete, "write_file", arguments, null))
        assertNull(AgentFileChange.backfill(legacy, "read_file", arguments, null))
        assertNull(AgentFileChange.backfill("ls -la", "write_file", arguments, null))
        assertNull(AgentFileChange.backfill(legacy, "write_file", JSONObject().put("redacted", true).toString(), null))
        assertNull(AgentFileChange.backfill(legacy, "write_file", "{broken", null))
    }

    @Test
    fun failedWritesProduceNoRecord() {
        assertNull(
            AgentFileChange.command(
                toolName = "write_file",
                argumentsJson = JSONObject().put("content", "x").toString(),
                resultContent = JSONObject().put("ok", false).put("path", "/root/a").toString(),
            ),
        )
    }
}
