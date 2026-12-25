package io.github.mangi.eta.agent.plugin

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginPackageArchiveTest {
    @get:Rule val temporary = TemporaryFolder()
    private val manifest = """{"name":"test-plugin","version":"1.2.3","scripts":{"install":"node install.js"}}""".toByteArray()
    private val aliasArchives = mapOf(
        "agent-base-7.1.4" to "sha512-MnA+YT8fwfJPgBx3m60MNqakm30XOkyIoH1y6huTQvC0PwZG7ki8NacLBcrPbNoo8vEZy7Jpuk7+jMO+CUovTQ==",
        "https-proxy-agent-7.0.6" to "sha512-vK9P5/iUfdl95AI+JVyUuIcVtd4ofvtrOr3HNtM2yxC9bnMbEdp3x01OhQNnjb8IJYi38VlTE3mBXwcfvywuSw==",
    )

    @Test
    fun extractsOriginalNpmFilesAndKeepsArchiveWithoutRunningScripts() = runBlocking {
        val bytes = tarball(listOf("package/package.json" to manifest, "package/lib/main.js" to "throw Error('not executed')".toByteArray(), "package/bundle.yaml" to "plugins: []".toByteArray()))
        val destination = temporary.newFolder()
        val archive = File(destination, PluginPackageArchive.ORIGINAL_ARCHIVE)
        val integrity = PluginPackageArchive.copy(ByteArrayInputStream(bytes), archive, bytes.size.toLong())
        val parsed = PluginPackageArchive.extract(archive, destination)
        assertEquals("test-plugin", parsed.getString("name"))
        assertArrayEquals(manifest, File(destination, "package.json").readBytes())
        assertArrayEquals(bytes, archive.readBytes())
        assertEquals("plugins: []", File(destination, "bundle.yaml").readText())
        assertTrue(PluginPackageArchive.validIntegrity(integrity))
        PluginPackageArchive.verifyIntegrity(integrity, integrity)
    }

    @Test
    fun rejectsTraversalAbsoluteWindowsAndNonNpmPaths() {
        val sentinel = File(temporary.root, "outside").apply { writeText("unchanged") }
        for (name in listOf("package/../../outside", "package/a/../outside", "../outside", "/package/absolute", "package/C:drive", "package\\escape", "other/package.json")) {
            assertThrows(name, IOException::class.java) {
                runBlocking { extract(tarball(listOf("package/package.json" to manifest, name to byteArrayOf(1)))) }
            }
        }
        assertEquals("unchanged", sentinel.readText())
    }

    @Test
    fun rejectsSymlinksAndDuplicateOrReservedEntries() {
        val linked = tarball(listOf("package/package.json" to manifest), link = true)
        assertThrows(IOException::class.java) { runBlocking { extract(linked) } }
        for (name in listOf("package/package.json", "package/${PluginPackageArchive.ORIGINAL_ARCHIVE}")) {
            assertThrows(IOException::class.java) { runBlocking { extract(tarball(listOf("package/package.json" to manifest, name to byteArrayOf(1)))) } }
        }
    }

    @Test
    fun ordinaryDependenciesKeepStrictDuplicateAndAliasChecks() = runBlocking {
        val plain = tarball(listOf("package/package.json" to manifest, "package/dist/index.js" to byteArrayOf(1)))
        assertArrayEquals(byteArrayOf(1), File(extractDependency(plain), "dist/index.js").readBytes())
        for (coordinate in listOf("test-plugin-1.2.3") + aliasArchives.keys) {
            val identity = """{"name":"${coordinate.substringBeforeLast('-')}","version":"${coordinate.substringAfterLast('-')}"}""".toByteArray()
            for (duplicate in listOf(byteArrayOf(1), byteArrayOf(2))) {
                val bytes = tarball(listOf("package/package.json" to identity,
                    "package/./dist/index.js" to byteArrayOf(1), "package/dist/index.js" to duplicate))
                assertThrows(IOException::class.java) { runBlocking { extractDependency(bytes) } }
                assertThrows(IOException::class.java) { runBlocking { extract(bytes) } }
            }
        }
    }

    @Test
    fun pinnedLayoutExceptionsRecheckActualArchiveBytesBeforeWriting() {
        val bytes = tarball(listOf("package/package.json" to manifest,
            "package/./dist/index.js" to byteArrayOf(1), "package/dist/index.js" to byteArrayOf(2)))
        for (sri in aliasArchives.values) {
            val folder = temporary.newFolder()
            val archive = File(folder, PluginPackageArchive.ORIGINAL_ARCHIVE).apply { writeBytes(bytes) }
            assertThrows(IOException::class.java) { runBlocking { PluginPackageArchive.extractDependency(archive, folder, sri) } }
            assertEquals(listOf(PluginPackageArchive.ORIGINAL_ARCHIVE), folder.listFiles()!!.map { it.name })
        }
    }

    @Test
    fun extractsOnlyTheTwoPinnedOriginalIndexAliases() = runBlocking {
        val archives = aliasArchives.map { (coordinate, sri) -> original("work/plugin-dev/vendor23/$coordinate.tgz") to sri }
        assumeTrue("The pinned original alias archives are absent", archives.all { it.first.isFile })
        for ((archive, sri) in archives) verifyOriginalDependency(archive, sri)
    }

    @Test
    fun rejectsOversizeManifestTruncatedGzipAndDigestMismatch() {
        assertThrows(IOException::class.java) {
            runBlocking { extract(tarball(listOf("package/package.json" to ByteArray(PluginPackageArchive.MAX_MANIFEST_BYTES.toInt() + 1)))) }
        }
        val valid = tarball(listOf("package/package.json" to manifest))
        assertThrows(IOException::class.java) { runBlocking { extract(valid.copyOf(valid.size - 4)) } }
        assertThrows(IOException::class.java) {
            runBlocking { PluginPackageArchive.copy(ByteArrayInputStream(byteArrayOf(1)), File(temporary.newFolder(), "package.tgz"), PluginPackageArchive.MAX_ARCHIVE_BYTES + 1) }
        }
        assertThrows(IOException::class.java) { PackageBoundedInputStream(ByteArrayInputStream(ByteArray(5)), 4).readBytes() }
        assertThrows(IOException::class.java) { PluginPackageArchive.verifyIntegrity("sha512-invalid", "sha512-invalid") }
        assertFalse(PluginPackageArchive.validIntegrity("sha512-" + "A".repeat(86) + "AB"))
    }

    private suspend fun extract(bytes: ByteArray) {
        val folder = temporary.newFolder()
        val source = File(folder, PluginPackageArchive.ORIGINAL_ARCHIVE).apply { writeBytes(bytes) }
        PluginPackageArchive.extract(source, folder)
    }

    private suspend fun extractDependency(bytes: ByteArray, sri: String = integrity(bytes)): File {
        val folder = temporary.newFolder()
        val archive = File(folder, PluginPackageArchive.ORIGINAL_ARCHIVE).apply { writeBytes(bytes) }
        PluginPackageArchive.extractDependency(archive, folder, sri)
        return folder
    }

    private suspend fun verifyOriginalDependency(archive: File, sri: String) {
        val bytes = archive.readBytes()
        PluginPackageArchive.verifyIntegrity(sri, integrity(bytes))
        val folder = extractDependency(bytes, sri)
        val expected = mutableMapOf<String, ByteArray>()
        GZIPInputStream(ByteArrayInputStream(bytes)).use { gzip ->
            TarArchiveInputStream(gzip).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    if (!entry.isFile) continue
                    val relative = entry.name.split('/').filter { it.isNotEmpty() && it != "." }.drop(1).joinToString("/")
                    val content = tar.readBytes()
                    expected.put(relative, content)?.let { assertArrayEquals(it, content) }
                }
            }
        }
        assertEquals(expected.keys, folder.walkTopDown().filter { it.isFile && it.name != PluginPackageArchive.ORIGINAL_ARCHIVE }
            .map { it.relativeTo(folder).invariantSeparatorsPath }.toSet())
        expected.forEach { (path, content) -> assertArrayEquals(path, content, File(folder, path).readBytes()) }
        assertArrayEquals(bytes, archive.readBytes())
        assertThrows(IOException::class.java) { runBlocking { extract(bytes) } }
    }

    private fun original(path: String): File {
        val root = generateSequence(File(System.getProperty("user.dir")).canonicalFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        return File(root, path)
    }

    private fun integrity(bytes: ByteArray): String =
        "sha512-" + Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-512").digest(bytes))

    private fun tarball(files: List<Pair<String, ByteArray>>, link: Boolean = false): ByteArray {
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { gzip ->
            TarArchiveOutputStream(gzip).use { tar ->
                files.forEach { (name, bytes) ->
                    val entry = TarArchiveEntry(name, true).apply { size = bytes.size.toLong() }
                    tar.putArchiveEntry(entry)
                    tar.write(bytes)
                    tar.closeArchiveEntry()
                }
                if (link) {
                    tar.putArchiveEntry(TarArchiveEntry("package/link", TarConstants.LF_SYMLINK).apply { linkName = "../../outside" })
                    tar.closeArchiveEntry()
                }
            }
        }
        // The tar writer converts Windows separators; restore raw names to test hostile headers.
        val raw = GZIPInputStream(ByteArrayInputStream(output.toByteArray())).use { it.readBytes() }
        var offset = 0
        files.forEach { (name, bytes) ->
            raw.fill(0, offset, offset + 100)
            name.toByteArray().copyInto(raw, offset)
            raw.fill(32, offset + 148, offset + 156)
            val sum = (offset until offset + 512).sumOf { raw[it].toInt() and 255 }
            (sum.toString(8).padStart(6, '0') + "\u0000 ").toByteArray().copyInto(raw, offset + 148)
            offset += 512 + ((bytes.size + 511) / 512) * 512
        }
        return ByteArrayOutputStream().also { result -> GZIPOutputStream(result).use { it.write(raw) } }.toByteArray()
    }
}
