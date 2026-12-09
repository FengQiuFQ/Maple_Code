package io.github.mangi.eta.ui.components.chat

import io.github.mangi.eta.agent.model.format.AgentFileReference
import io.github.mangi.eta.ui.markdown.inlineCodeFileUrl
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import io.github.mangi.eta.ui.model.UserMessageUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentChatFilesTest {
    private fun tool(id: String, command: String?, status: ToolActivityStatusUi = ToolActivityStatusUi.Success) =
        ToolActivityMessageUi(id = id, toolName = "write_file", status = status, argumentsSummary = "", command = command)

    @Test
    fun fileToolResultsBecomeReferences() {
        val written = AgentFileReference.fromToolResult(
            "write_file",
            """{"ok":true,"tool":"write_file","environment":"linux","path":"/workspace/app/main.py","revision":"r1"}""",
        )
        assertEquals(AgentFileReference("linux", AgentFileReference.ACTION_WRITE, "/workspace/app/main.py"), written)
        assertEquals(written, AgentFileReference.decode(written!!.encode()))
        assertNull(AgentFileReference.fromToolResult("write_file", """{"ok":false,"path":"/a.txt"}"""))
        assertNull(AgentFileReference.fromToolResult("read_file", """{"ok":true,"path":"/a.txt"}"""))
        assertNull(AgentFileReference.decode("ls -la"))
    }

    @Test
    fun eachFinishedTurnListsItsFilesUnderTheFinalAnswer() {
        val notes = AgentFileReference("android", AgentFileReference.ACTION_WRITE, "/storage/emulated/0/notes.md")
        val notesEdit = notes.copy(action = AgentFileReference.ACTION_EDIT)
        val script = AgentFileReference("linux", AgentFileReference.ACTION_EDIT, "/workspace/run.sh")
        val messages = listOf(
            UserMessageUi(id = "u1", content = "写笔记"),
            tool("t1", notes.encode()),
            AgentMessageUi(id = "a1", content = "先写好了"),
            tool("t2", notesEdit.encode()),
            tool("t3", script.encode()),
            tool("t4", "maple-file:android:write:/storage/emulated/0/failed.txt", ToolActivityStatusUi.Failed),
            AgentMessageUi(id = "a2", content = "全部完成"),
            UserMessageUi(id = "u2", content = "继续"),
            AgentMessageUi(id = "a3", content = "没有改文件"),
        )

        val result = resolveTurnFileReferences(messages)

        // 先写入后修改仍记为写入；失败的调用不列出；挂在本轮最后一条回答下面。
        assertEquals(mapOf("a2" to listOf(notes, script)), result)
        assertTrue(resolveTurnFileReferences(messages.take(7), isStreaming = true).isEmpty())
    }

    @Test
    fun linksAndInlinePathsResolveToTheRightEnvironment() {
        assertEquals(
            AgentFileReference("android", AgentFileReference.ACTION_REFERENCE, "/storage/emulated/0/My Notes/a.md"),
            ChatFileOpener.parseLink("file:///storage/emulated/0/My%20Notes/a.md"),
        )
        assertEquals("/workspace/src/app.kt", ChatFileOpener.parseLink("linux:///workspace/src/app.kt")?.path)
        assertNull(ChatFileOpener.parseLink("https://example.com/a.md"))
        assertNull(ChatFileOpener.parseLink("file://relative.txt"))

        assertEquals("linux:///workspace/src/app.kt", inlineCodeFileUrl("/workspace/src/app.kt"))
        // 行内代码里带空格的路径不当作链接（无法和普通代码区分），模型应改用 Markdown 链接。
        assertNull(inlineCodeFileUrl("/storage/emulated/0/My Notes/a.md"))
        assertNull(inlineCodeFileUrl("/storage/emulated/0/Download"))
        assertNull(inlineCodeFileUrl("npm run build"))
        assertNull(inlineCodeFileUrl("/usr/bin/env"))
        val parsed = ChatFileOpener.parseLink(inlineCodeFileUrl("/sdcard/文档/报告.pdf")!!)
        assertEquals("/sdcard/文档/报告.pdf", parsed?.path)
    }
}
