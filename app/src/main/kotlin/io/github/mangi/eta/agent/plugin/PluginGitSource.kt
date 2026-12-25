package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.R
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.json.JSONObject

/** Community Git entries identify a public repository, commit and optional package subdirectory. */
internal data class PluginGitSource(val slug: String, val commit: String, val path: String) {
    val archiveUrl get() = "https://codeload.github.com/$slug/tar.gz/$commit"

    fun isValid(): Boolean =
        repository.matches(slug) && slug.substringAfter('/').trim('.').isNotEmpty() &&
            revision.matches(commit) && path.length <= 1024 && (path.isEmpty() ||
                path.split('/').all { it != "." && it != ".." && segment.matches(it) })

    companion object {
        private val repository = Regex("[A-Za-z0-9-]{1,39}/[A-Za-z0-9_.-]{1,100}")
        private val revision = Regex("[0-9a-f]{40}")
        private val segment = Regex("[A-Za-z0-9_.@-]{1,255}")

        fun from(source: JSONObject): PluginGitSource? {
            val url = source.opt("url") as? String ?: return null
            if (source.opt("type") != "git" || !url.startsWith("https://github.com/")) return null
            val path = if (source.has("path")) source.opt("path") as? String ?: return null else ""
            val slug = url.removePrefix("https://github.com/").removeSuffix("/").removeSuffix(".git")
            return PluginGitSource(slug, source.optString("commit").lowercase(), path).takeIf { it.isValid() }
        }
    }

    /** Check the Git archive's PAX revision before mapping the selected subtree into the npm extractor. */
    suspend fun extract(archive: File, dir: File, progress: (Long) -> Unit): JSONObject {
        if (!isValid() || archive.length() > PluginPackageArchive.MAX_ARCHIVE_BYTES) mismatch()
        val mapped = Files.createTempFile(dir.toPath(), ".maple-git-", ".tgz")
        try {
            GZIPInputStream(archive.inputStream().buffered()).use { gzip ->
                val expanded = PackageBoundedInputStream(gzip, PluginPackageArchive.MAX_EXPANDED_BYTES)
                TarArchiveInputStream(expanded).use { input ->
                    TarArchiveOutputStream(GZIPOutputStream(Files.newOutputStream(mapped).buffered())).use { output ->
                        output.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                        mapEntries(input, output)
                    }
                    val tail = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = expanded.read(tail)
                        if (count < 0) break
                        if ((0 until count).any { tail[it] != 0.toByte() }) mismatch()
                    }
                }
            }
            return PluginPackageArchive.extract(mapped.toFile(), dir, progress)
        } finally {
            Files.deleteIfExists(mapped)
        }
    }

    private suspend fun mapEntries(input: TarArchiveInputStream, output: TarArchiveOutputStream) {
        val root = slug.substringAfter('/') + "-" + commit + "/"
        val prefix = if (path.isEmpty()) root else root + path + "/"
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var count = 0
        var hasManifest = false
        while (true) {
            coroutineContext.ensureActive()
            val entry = input.nextEntry ?: break
            if (++count > 20_000 || !entry.isCheckSumOK || entry.getExtraPaxHeader("comment") != commit ||
                !entry.name.startsWith(root) || entry.name.length > 2048 || '\\' in entry.name ||
                ".." in entry.name.split('/') || entry.isSparse || entry.size !in 0..PluginPackageArchive.MAX_EXPANDED_BYTES
            ) mismatch()
            if (!entry.name.startsWith(prefix)) continue
            if (entry.isSymbolicLink || entry.isLink || (!entry.isDirectory && !entry.isFile)) mismatch()
            val relative = entry.name.removePrefix(prefix)
            if (entry.isDirectory && relative.isEmpty()) continue
            if (relative.isEmpty() || relative.startsWith('/')) mismatch()
            if (relative == "package.json" && entry.isFile) hasManifest = true
            val mapped = TarArchiveEntry("package/$relative").apply { size = entry.size; mode = entry.mode }
            output.putArchiveEntry(mapped)
            while (true) {
                coroutineContext.ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
            }
            output.closeArchiveEntry()
        }
        if (!hasManifest) mismatch()
    }

    private fun mismatch(): Nothing = packageFailure(
        R.string.maple_plugin_source_git_mismatch,
        "The downloaded archive does not match the Git commit and package path in the market.",
    )
}
