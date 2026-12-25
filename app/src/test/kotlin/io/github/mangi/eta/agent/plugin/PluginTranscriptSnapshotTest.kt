package io.github.mangi.eta.agent.plugin

import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.SPARSE
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.FileTime
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeNoException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginTranscriptSnapshotTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun singleSelectionCopiesOnlyItsOriginalBytesAndTime() {
        val source = workspace()
        val bytes = byteArrayOf(0, 1, -1, 10, 13) + "合成 transcript".toByteArray()
        val selected = File(source, "transcripts/selected.JSONL").apply { writeBytes(bytes) }
        Files.setLastModifiedTime(selected.toPath(), FileTime.fromMillis(1_700_000_000_123))
        write(source, "transcripts/other.md", "other synthetic transcript")
        val destination = folder.newFolder()

        stagePluginTranscripts(source, destination, "selected.JSONL")

        assertEquals(listOf("selected.JSONL"), destination.list()!!.toList())
        assertArrayEquals(bytes, File(destination, "selected.JSONL").readBytes())
        assertEquals(selected.lastModified(), File(destination, "selected.JSONL").lastModified())
        assertArrayEquals(bytes, selected.readBytes())
    }

    @Test
    fun batchCopiesOnlySupportedVisibleDirectFilesWithoutParsingTheirContents() {
        val source = workspace()
        val expected = mapOf("a.json" to "{synthetic incomplete JSON", "b.JsOnL" to "synthetic lines\n", "c.MD" to "# Synthetic")
        for ((name, content) in expected) write(source, "transcripts/$name", content)
        write(source, "transcripts/.hidden.md", "hidden")
        write(source, "transcripts/other.txt", "unsupported")
        write(source, "transcripts/nested/deeper.md", "nested")
        write(source, "transcripts/folder.json/deeper.json", "nested with supported directory name")
        write(source, "outside.md", "outside the transcript directory")
        val destination = folder.newFolder()

        stagePluginTranscripts(source, destination, null)

        assertEquals(expected.keys, destination.list()!!.toSet())
        for ((name, content) in expected) {
            assertEquals(content, File(destination, name).readText())
            assertEquals(content, File(source, "transcripts/$name").readText())
        }
    }

    @Test
    fun selectionRejectsTraversalAbsolutePathsHiddenNamesAndUnsupportedExtensions() {
        val source = workspace()
        write(source, "outside.md", "keep outside")
        for (name in listOf("", ".", "..", "../outside.md", "nested/file.md", "nested\\file.md", "/outside.md",
            "C:\\outside.md", "file:stream.md", ".hidden.json", "file.txt", "bad\u0000.json", "bad\n.json")) {
            val destination = folder.newFolder()
            val error = assertProblem(PluginProjectProblem.TYPE) { stagePluginTranscripts(source, destination, name) }
            assertEquals("transcripts", error.relativePath)
            assertFalse(error.message.orEmpty().contains(source.absolutePath))
            assertTrue(destination.list()!!.isEmpty())
        }
        assertEquals("keep outside", File(source, "outside.md").readText())
    }

    @Test
    fun missingInputsAndFilesInPlaceOfDirectoriesReportSpecificFailures() {
        assertProblem(PluginProjectProblem.SOURCE) {
            stagePluginTranscripts(File(folder.root, "missing"), folder.newFolder(), null)
        }
        assertProblem(PluginProjectProblem.SOURCE) {
            stagePluginTranscripts(folder.newFolder(), folder.newFolder(), null)
        }
        val source = workspace()
        val missing = assertProblem(PluginProjectProblem.READ) {
            stagePluginTranscripts(source, folder.newFolder(), "missing.json")
        }
        assertEquals("transcripts/missing.json", missing.relativePath)
        File(source, "transcripts/folder.md").mkdir()
        assertProblem(PluginProjectProblem.TYPE) { stagePluginTranscripts(source, folder.newFolder(), "folder.md") }
        val fileRoot = folder.newFolder()
        write(fileRoot, "transcripts", "not a directory")
        assertProblem(PluginProjectProblem.TYPE) { stagePluginTranscripts(fileRoot, folder.newFolder(), null) }
    }

    @Test
    fun destinationMustExistBeEmptyAndNotOverlapTheWorkspace() {
        val source = workspace()
        write(source, "transcripts/selected.md", "selected")
        val missing = File(folder.root, "missing-output")
        assertProblem(PluginProjectProblem.DESTINATION) { stagePluginTranscripts(source, missing, null) }
        assertFalse(missing.exists())
        val nonempty = folder.newFolder()
        val existing = write(nonempty, "selected.md", "keep existing")
        assertProblem(PluginProjectProblem.DESTINATION) { stagePluginTranscripts(source, nonempty, null) }
        assertEquals("keep existing", existing.readText())
        val regular = write(folder.root, "output-file", "keep regular file")
        assertProblem(PluginProjectProblem.DESTINATION) { stagePluginTranscripts(source, regular, null) }
        for (overlap in listOf(source, File(source, "transcripts"), folder.root)) {
            assertProblem(PluginProjectProblem.DESTINATION) { stagePluginTranscripts(source, overlap, null) }
        }
    }

    @Test
    fun blockedWorkspaceDirectoryAndSelectedFilesFailBeforeCopying() {
        val source = workspace()
        val selected = write(source, "transcripts/selected.md", "keep selected")
        for (blocked in listOf(source, File(source, "transcripts"), selected)) {
            for (name in listOf(null, "selected.md")) {
                val destination = folder.newFolder()
                assertProblem(PluginProjectProblem.BLOCKED) {
                    stagePluginTranscripts(source, destination, name) { it.canonicalFile == blocked.canonicalFile }
                }
                assertTrue(destination.list()!!.isEmpty())
            }
        }
        assertEquals("keep selected", selected.readText())
    }

    @Test
    fun directAndTwoHopFileLinksAreRejectedWithoutReadingTheirTargets() {
        val source = workspace()
        val external = write(folder.newFolder(), "external.md", "external synthetic body")
        val hop = File(source, "second-hop")
        symlink(hop, external)
        val link = File(source, "transcripts/linked.md")
        symlink(link, hop)
        for (name in listOf(null, "linked.md")) {
            val destination = folder.newFolder()
            assertProblem(PluginProjectProblem.LINK) { stagePluginTranscripts(source, destination, name) }
            assertTrue(destination.list()!!.isEmpty())
        }
        Files.delete(link.toPath())
        symlink(link, external)
        assertProblem(PluginProjectProblem.LINK) { stagePluginTranscripts(source, folder.newFolder(), null) }
        assertEquals("external synthetic body", external.readText())
    }

    @Test
    fun linkedTranscriptSourceAndDestinationDirectoriesAreRejected() {
        val source = workspace()
        write(source, "transcripts/selected.md", "selected")
        val sourceLink = File(folder.root, "source-link")
        symlink(sourceLink, source)
        assertProblem(PluginProjectProblem.LINK) { stagePluginTranscripts(sourceLink, folder.newFolder(), null) }
        val output = folder.newFolder()
        val outputLink = File(folder.root, "output-link")
        symlink(outputLink, output)
        assertProblem(PluginProjectProblem.LINK) { stagePluginTranscripts(source, outputLink, null) }
        val otherSource = folder.newFolder()
        symlink(File(otherSource, "transcripts"), File(source, "transcripts"))
        assertProblem(PluginProjectProblem.LINK) { stagePluginTranscripts(otherSource, folder.newFolder(), null) }
        assertTrue(output.list()!!.isEmpty())
    }

    @Test
    fun twentyFilesAreAcceptedAndTheTwentyFirstFailsBeforeAnyCopy() {
        val source = workspace()
        repeat(20) { write(source, "transcripts/$it.json", "") }
        val accepted = folder.newFolder()
        stagePluginTranscripts(source, accepted, null)
        assertEquals(20, accepted.list()!!.size)
        write(source, "transcripts/20.json", "")
        val rejected = folder.newFolder()
        assertProblem(PluginProjectProblem.LIMIT) { stagePluginTranscripts(source, rejected, null) }
        assertTrue(rejected.list()!!.isEmpty())
    }

    @Test
    fun singleFileAndTotalByteLimitsIncludeTheirExactBoundaries() {
        val source = workspace()
        val twoMiB = 2L * 1024 * 1024
        val selected = sparse(source, "transcripts/exact.md", twoMiB)
        val single = folder.newFolder()
        stagePluginTranscripts(source, single, "exact.md")
        assertEquals(twoMiB, File(single, "exact.md").length())
        assertArrayEquals(selected.readBytes(), File(single, "exact.md").readBytes())
        sparse(source, "transcripts/oversized.md", twoMiB + 1)
        val rejected = folder.newFolder()
        assertProblem(PluginProjectProblem.LIMIT) { stagePluginTranscripts(source, rejected, "oversized.md") }
        assertTrue(rejected.list()!!.isEmpty())
        Files.delete(File(source, "transcripts/oversized.md").toPath())
        repeat(3) { sparse(source, "transcripts/total-$it.jsonl", twoMiB) }
        val total = folder.newFolder()
        stagePluginTranscripts(source, total, null)
        assertEquals(8L * 1024 * 1024, total.listFiles()!!.sumOf { it.length() })
        write(source, "transcripts/one-more.json", "x")
        val overTotal = folder.newFolder()
        assertProblem(PluginProjectProblem.LIMIT) { stagePluginTranscripts(source, overTotal, null) }
        assertTrue(overTotal.list()!!.isEmpty())
    }

    @Test
    fun batchEnumerationIsBoundedEvenForIgnoredEntriesAndSingleSelectionDoesNotScanThem() {
        val source = workspace()
        repeat(256) { write(source, "transcripts/.ignored-$it", "") }
        stagePluginTranscripts(source, folder.newFolder(), null)
        write(source, "transcripts/.ignored-extra", "")
        val rejected = folder.newFolder()
        assertProblem(PluginProjectProblem.LIMIT) { stagePluginTranscripts(source, rejected, null) }
        assertTrue(rejected.list()!!.isEmpty())
        write(source, "transcripts/selected.md", "single selection")
        val selected = folder.newFolder()
        stagePluginTranscripts(source, selected, "selected.md")
        assertEquals("single selection", File(selected, "selected.md").readText())
    }

    @Test
    fun changesAfterSelectionFailBeforeCopyingStaleContent() {
        val source = workspace()
        write(source, "transcripts/a.md", "synthetic a")
        write(source, "transcripts/b.md", "synthetic b")
        var first: File? = null
        val destination = folder.newFolder()

        assertProblem(PluginProjectProblem.CHANGED) {
            stagePluginTranscripts(source, destination, null) { candidate ->
                if (candidate.parentFile == File(source.canonicalFile, "transcripts")) {
                    if (first == null) first = candidate else first!!.appendText(" changed")
                }
                false
            }
        }
        assertTrue(destination.list()!!.isEmpty())
    }

    @Test
    fun unreadableSelectedFilesReportReadFailure() {
        val source = workspace()
        val file = write(source, "transcripts/selected.md", "synthetic body")
        val acl = Files.getFileAttributeView(file.toPath(), AclFileAttributeView::class.java)
        val original = acl?.acl
        if (acl != null) {
            val deny = AclEntry.newBuilder().setType(AclEntryType.DENY).setPrincipal(acl.owner)
                .setPermissions(AclEntryPermission.READ_DATA).build()
            acl.acl = listOf(deny) + original.orEmpty()
        } else file.setReadable(false, false)
        try {
            assumeFalse("The test filesystem keeps the file readable", Files.isReadable(file.toPath()))
            assertProblem(PluginProjectProblem.READ) { stagePluginTranscripts(source, folder.newFolder(), "selected.md") }
        } finally {
            if (acl != null) acl.acl = original else file.setReadable(true, false)
        }
    }

    private fun workspace(): File = folder.newFolder().also { File(it, "transcripts").mkdir() }

    private fun write(root: File, relative: String, content: String): File = File(root, relative).apply {
        parentFile!!.mkdirs()
        writeText(content)
    }

    private fun sparse(root: File, relative: String, size: Long): File = File(root, relative).apply {
        parentFile!!.mkdirs()
        FileChannel.open(toPath(), CREATE_NEW, WRITE, SPARSE).use {
            it.position(size - 1)
            it.write(ByteBuffer.wrap(byteArrayOf(0)))
        }
    }

    private fun symlink(link: File, target: File) {
        try { Files.createSymbolicLink(link.toPath(), target.toPath()) }
        catch (failure: Exception) { assumeNoException("Symbolic links are not supported by this test filesystem", failure) }
    }

    private fun assertProblem(problem: PluginProjectProblem, action: () -> Unit): PluginProjectSnapshotException =
        assertThrows(PluginProjectSnapshotException::class.java) { action() }.also { assertEquals(problem, it.problem) }
}
