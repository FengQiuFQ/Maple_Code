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
import java.util.Base64
import org.json.JSONObject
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

class PluginProjectSnapshotTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun selectedTreesPreserveNamesRealSizesTimesAndImagesWithoutDocumentBodies() {
        val source = folder.newFolder("source")
        val destination = File(folder.root, "snapshot")
        val manuscript = write(source, "结果文件/manuscript/chapter/draft.docx", "private manuscript body")
        val document = write(source, "手稿文书/cover-letter.txt", "private cover letter")
        val png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jA2kAAAAASUVORK5CYII=")
        val image = File(source, "结果文件/figures/figure.PNG").apply { parentFile!!.mkdirs(); writeBytes(png) }
        Files.setLastModifiedTime(manuscript.toPath(), FileTime.fromMillis(1_700_000_000_123))
        write(source, "结果文件/manuscript/.hidden.txt", "hidden")
        write(source, "结果文件/manuscript/.hidden/inside.txt", "hidden subtree")
        write(source, "结果文件/unrelated.txt", "unrelated results")
        write(source, "other-project/private.txt", "unrelated project")
        write(source, "credentials.json", "unrelated credentials")

        stagePluginProject(source, destination)

        val staged = File(destination, "结果文件/manuscript/chapter/draft.docx")
        assertEquals(manuscript.length(), staged.length())
        assertEquals(manuscript.lastModified(), staged.lastModified())
        assertArrayEquals(ByteArray(manuscript.length().toInt()), staged.readBytes())
        assertArrayEquals(ByteArray(document.length().toInt()), File(destination, "手稿文书/cover-letter.txt").readBytes())
        assertArrayEquals(image.readBytes(), File(destination, "结果文件/figures/figure.PNG").readBytes())
        assertFalse(File(destination, "结果文件/manuscript/.hidden.txt").exists())
        assertFalse(File(destination, "结果文件/manuscript/.hidden").exists())
        assertFalse(File(destination, "结果文件/unrelated.txt").exists())
        assertFalse(File(destination, "other-project").exists())
        assertFalse(File(destination, "credentials.json").exists())
        assertEquals("private manuscript body", manuscript.readText())
        assertEquals("private cover letter", document.readText())
    }

    @Test
    fun missingProjectTreesBecomeEmptyBrowsableFolders() {
        val destination = folder.newFolder("destination")
        stagePluginProject(folder.newFolder("empty"), destination)

        for (path in listOf("结果文件/manuscript", "结果文件/figures", "手稿文书", "工程文件")) {
            val directory = File(destination, path)
            assertTrue(directory.isDirectory)
            assertTrue(directory.list()!!.isEmpty())
        }
    }

    @Test
    fun blockedNamedParentsAndProjectRootsAreSkippedBeforeTheirTypeIsRead() {
        for (blocked in listOf("结果文件", "结果文件/manuscript", "结果文件/figures", "手稿文书", "工程文件")) {
            val source = folder.newFolder()
            val destination = folder.newFolder()
            write(source, blocked, "excluded item is not a directory")
            val visited = mutableListOf<String>()

            stagePluginProject(source, destination) { item ->
                val relative = item.relativeTo(source).invariantSeparatorsPath
                visited += relative
                relative == blocked
            }

            for (relative in pluginProjectTrees + "工程文件") {
                assertTrue(File(destination, relative).isDirectory)
                assertTrue(File(destination, relative).list()!!.isEmpty())
            }
            assertTrue(blocked in visited)
            assertFalse(visited.any { it.startsWith("$blocked/") })
        }
    }

    @Test
    fun blockedChildrenAndJsonFilesAreExcludedWithoutVisitingTheirSubtrees() {
        val source = folder.newFolder("source")
        val destination = folder.newFolder("destination")
        write(source, "结果文件/manuscript/private/body.png", "invalid image inside excluded directory")
        write(source, "结果文件/manuscript/private.png", "invalid excluded image")
        write(source, "结果文件/manuscript/public.txt", "visible document")
        write(source, "工程文件/.ddj_conclusions.json", "{invalid excluded JSON")
        write(source, "工程文件/00_pipeline_state.json", """{"project":"Visible project"}""")
        val blocked = setOf("结果文件/manuscript/private", "结果文件/manuscript/private.png", "工程文件/.ddj_conclusions.json")
        val visited = mutableListOf<String>()

        stagePluginProject(source, destination) { item ->
            val relative = item.relativeTo(source).invariantSeparatorsPath
            visited += relative
            relative in blocked
        }

        assertFalse(File(destination, "结果文件/manuscript/private").exists())
        assertFalse(File(destination, "结果文件/manuscript/private.png").exists())
        assertFalse(File(destination, "工程文件/.ddj_conclusions.json").exists())
        assertTrue(File(destination, "结果文件/manuscript/public.txt").isFile)
        assertEquals("Visible project", JSONObject(File(destination, "工程文件/00_pipeline_state.json").readText()).getString("project"))
        assertFalse(visited.any { it.startsWith("结果文件/manuscript/private/") })
        assertTrue(visited.containsAll(blocked))
    }

    @Test
    fun blockedSelectedWorkspaceFailsBeforeLookingForItsContentsOrCreatingOutput() {
        val source = File(folder.root, "excluded-workspace")
        val destination = File(folder.root, "snapshot")
        val visited = mutableListOf<File>()

        assertProblem(PluginProjectProblem.BLOCKED) {
            stagePluginProject(source, destination) { visited += it; true }
        }

        assertEquals(listOf(source), visited)
        assertFalse(destination.exists())
    }

    @Test
    fun theThreeJsonFilesKeepOnlyFieldsActuallyConsumedByTheNativePlugin() {
        val source = folder.newFolder("source")
        val destination = folder.newFolder("destination")
        val pipeline = """{"project":"Current research","scenario":"review","current_step":"write","updated":"2026-12-24",
            "steps":[{"id":"search","label":"Search","status":"done","module":"references","body":"private step body"},
            {"id":"write","label":"Write","status":"active","module":"manuscript"}],"token":"private credential"}"""
        write(source, "工程文件/00_pipeline_state.json", pipeline)
        write(source, "工程文件/.ddj_conclusions.json", """{"conclusions":[{"status":"supported","body":"private conclusion"},{"status":"pending"}],"notes":"private note"}""")
        write(source, "工程文件/citation_verification.json", """{"counts":{"conflict":1,"not_found":"2","needs_review":3,"private":"private count"},"references":["private reference"]}""")
        write(source, "工程文件/extra.json", "private extra file")
        write(source, "工程文件/.env", "private key")

        stagePluginProject(source, destination)

        val projected = JSONObject(File(destination, "工程文件/00_pipeline_state.json").readText())
        assertEquals(setOf("project", "scenario", "current_step", "updated", "steps"), projected.keys().asSequence().toSet())
        assertEquals("Current research", projected.getString("project"))
        assertEquals("write", projected.getString("current_step"))
        assertEquals(2, projected.getJSONArray("steps").length())
        assertEquals(setOf("id", "label", "status", "module"), projected.getJSONArray("steps").getJSONObject(0).keys().asSequence().toSet())
        val conclusions = JSONObject(File(destination, "工程文件/.ddj_conclusions.json").readText()).getJSONArray("conclusions")
        assertEquals(2, conclusions.length())
        assertEquals("supported", conclusions.getJSONObject(0).getString("status"))
        val counts = JSONObject(File(destination, "工程文件/citation_verification.json").readText()).getJSONObject("counts")
        assertEquals(setOf("conflict", "not_found", "needs_review"), counts.keys().asSequence().toSet())
        assertEquals(6, counts.getInt("conflict") + counts.getInt("not_found") + counts.getInt("needs_review"))
        assertEquals(3, File(destination, "工程文件").list()!!.size)
        assertFalse(File(destination, "工程文件").listFiles()!!.any { it.readText().contains("private") })
        assertEquals(pipeline, File(source, "工程文件/00_pipeline_state.json").readText())
    }

    @Test
    fun nonemptyAndOverlappingDestinationsAreRejectedWithoutReplacingFiles() {
        val source = folder.newFolder("source")
        val destination = folder.newFolder("destination")
        val existing = write(destination, "existing.txt", "keep")
        assertProblem(PluginProjectProblem.DESTINATION) { stagePluginProject(source, destination) }
        assertEquals("keep", existing.readText())
        assertProblem(PluginProjectProblem.DESTINATION) { stagePluginProject(source, source) }
        assertProblem(PluginProjectProblem.DESTINATION) { stagePluginProject(source, File(source, "new-snapshot")) }
        assertFalse(File(source, "new-snapshot").exists())
    }

    @Test
    fun missingSourcesAndFilesInPlaceOfProjectFoldersHaveSpecificFailures() {
        val destination = folder.newFolder("destination")
        assertProblem(PluginProjectProblem.SOURCE) { stagePluginProject(File(folder.root, "missing"), destination) }
        for (relative in listOf("结果文件", "结果文件/manuscript", "手稿文书", "工程文件")) {
            val source = folder.newFolder()
            write(source, relative, "not a directory")
            assertProblem(PluginProjectProblem.TYPE) { stagePluginProject(source, folder.newFolder()) }
        }
    }

    @Test
    fun visibleSymlinksAndSymlinkParentsAreRejectedAndUnrelatedLinksAreIgnored() {
        val external = write(folder.newFolder("external"), "private.txt", "private external body")
        val source = folder.newFolder("source")
        val rootLink = File(source, "unrelated-link")
        symlink(rootLink, external)
        stagePluginProject(source, folder.newFolder("ignored-link"))
        val linked = File(source, "结果文件/manuscript/linked.txt").apply { parentFile!!.mkdirs() }
        symlink(linked, external)
        assertProblem(PluginProjectProblem.LINK) { stagePluginProject(source, folder.newFolder("file-link")) }
        Files.delete(linked.toPath())
        val conclusions = File(source, "工程文件/.ddj_conclusions.json").apply { parentFile!!.mkdirs() }
        symlink(conclusions, external)
        assertProblem(PluginProjectProblem.LINK) { stagePluginProject(source, folder.newFolder("json-link")) }
        Files.delete(conclusions.toPath())
        val figures = File(source, "结果文件/figures")
        symlink(figures, external.parentFile)
        assertProblem(PluginProjectProblem.LINK) { stagePluginProject(source, folder.newFolder("tree-link")) }
        assertEquals("private external body", external.readText())
    }

    @Test
    fun symbolicSourceAndDestinationFoldersAreRejected() {
        val source = folder.newFolder("source")
        val sourceLink = File(folder.root, "source-link")
        symlink(sourceLink, source)
        assertProblem(PluginProjectProblem.LINK) { stagePluginProject(sourceLink, folder.newFolder("output")) }
        val destination = folder.newFolder("destination")
        val destinationLink = File(folder.root, "destination-link")
        symlink(destinationLink, destination)
        assertProblem(PluginProjectProblem.LINK) { stagePluginProject(source, destinationLink) }
        assertTrue(destination.list()!!.isEmpty())
    }

    @Test
    fun excessiveDepthAndEntryCountsFailInsteadOfPublishingAnIncompleteList() {
        val deep = folder.newFolder("deep")
        File(deep, "手稿文书/" + (1..13).joinToString("/") { "level$it" }).mkdirs()
        assertProblem(PluginProjectProblem.LIMIT) { stagePluginProject(deep, folder.newFolder("deep-output")) }
        val numerous = folder.newFolder("numerous")
        val tree = File(numerous, "手稿文书").apply { mkdirs() }
        repeat(2049) { File(tree, "$it.txt").createNewFile() }
        assertProblem(PluginProjectProblem.LIMIT) { stagePluginProject(numerous, folder.newFolder("numerous-output")) }
    }

    @Test
    fun oversizedDocumentsImagesAndJsonAreRejectedBeforeTheirContentsAreRead() {
        for ((path, size) in listOf(
            "手稿文书/large.docx" to (64L * 1024 * 1024 + 1),
            "结果文件/figures/large.png" to (8L * 1024 * 1024 + 1),
            "工程文件/00_pipeline_state.json" to (256L * 1024 + 1),
        )) {
            val source = folder.newFolder()
            val file = File(source, path).apply { parentFile!!.mkdirs() }
            FileChannel.open(file.toPath(), CREATE_NEW, WRITE, SPARSE).use {
                it.position(size - 1)
                it.write(ByteBuffer.wrap(byteArrayOf(0)))
            }
            val destination = folder.newFolder()
            assertProblem(PluginProjectProblem.LIMIT) { stagePluginProject(source, destination) }
            assertFalse(File(destination, path).exists())
            assertEquals(size, file.length())
        }
    }

    @Test
    fun invalidJsonAndDocumentsRenamedAsImagesReturnSpecificErrors() {
        val source = folder.newFolder("source")
        write(source, "工程文件/00_pipeline_state.json", "{invalid")
        val malformed = assertProblem(PluginProjectProblem.JSON) { stagePluginProject(source, folder.newFolder("json-output")) }
        assertEquals("工程文件/00_pipeline_state.json", malformed.relativePath)
        assertFalse(malformed.message.orEmpty().contains(source.absolutePath))
        File(source, "工程文件/00_pipeline_state.json").delete()
        write(source, "结果文件/figures/body.png", "private manuscript body")
        val destination = folder.newFolder("image-output")
        assertProblem(PluginProjectProblem.IMAGE) { stagePluginProject(source, destination) }
        assertFalse(File(destination, "结果文件/figures/body.png").exists())
    }

    @Test
    fun unreadableExistingProjectItemsFailRatherThanBecomingEmptyPlaceholders() {
        val source = folder.newFolder("source")
        val file = write(source, "手稿文书/private.txt", "private body")
        val acl = Files.getFileAttributeView(file.toPath(), AclFileAttributeView::class.java)
        val original = acl?.acl
        if (acl != null) {
            // On Windows File.setReadable(false) is ineffective. Deny only this temporary file's data.
            val deny = AclEntry.newBuilder().setType(AclEntryType.DENY).setPrincipal(acl.owner)
                .setPermissions(AclEntryPermission.READ_DATA).build()
            acl.acl = listOf(deny) + original.orEmpty()
        } else file.setReadable(false, false)
        try {
            assumeFalse("The test filesystem keeps the file readable", Files.isReadable(file.toPath()))
            assertProblem(PluginProjectProblem.READ) { stagePluginProject(source, folder.newFolder("output")) }
        } finally {
            if (acl != null) acl.acl = original else file.setReadable(true, false)
        }
    }

    private fun write(root: File, relative: String, content: String): File = File(root, relative).apply {
        parentFile!!.mkdirs()
        writeText(content)
    }

    private fun symlink(link: File, target: File) {
        try { Files.createSymbolicLink(link.toPath(), target.toPath()) }
        catch (failure: Exception) { assumeNoException("Symbolic links are not supported by this test filesystem", failure) }
    }

    private fun assertProblem(problem: PluginProjectProblem, action: () -> Unit): PluginProjectSnapshotException =
        assertThrows(PluginProjectSnapshotException::class.java) { action() }.also { assertEquals(problem, it.problem) }
}
