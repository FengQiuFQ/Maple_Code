package io.github.mangi.eta.ui.screens.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileInspectorChunksTest {
    @Test
    fun chunkingKeepsOutputOrderAndExistingWhitespaceRules() {
        val output = (1..415).joinToString("\r\n") { "$it  result" } + "\r\n  \r\n"
        val chunks = inspectorOutputChunks(output)

        assertEquals(listOf(200, 200, 15), chunks.map { it.lines().size })
        assertEquals(output.trimEnd().lines(), chunks.flatMap { it.lines() })
    }

    @Test
    fun emptyAndWhitespaceOnlyOutputKeepsTheEmptyState() {
        assertTrue(inspectorOutputChunks("").isEmpty())
        assertTrue(inspectorOutputChunks(" \n\r\n\t").isEmpty())
    }
}
