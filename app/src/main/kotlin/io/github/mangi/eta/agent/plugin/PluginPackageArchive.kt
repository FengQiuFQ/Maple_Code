package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.R
import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.json.JSONObject

/** Extracts npm tarballs without following links or running lifecycle scripts. */
internal object PluginPackageArchive {
    const val MAX_ARCHIVE_BYTES = 32L * 1024 * 1024
    const val MAX_EXPANDED_BYTES = 128L * 1024 * 1024
    const val MAX_MANIFEST_BYTES = 128L * 1024
    const val ORIGINAL_ARCHIVE = ".maple-package.tgz"
    private const val MAX_ENTRIES = 20_000
    private val windowsDevice = Regex("(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\\..*)?")
    private val dependencyAliasArchives = setOf(
        // Only the exact original agent-base@7.1.4 and https-proxy-agent@7.0.6 archives receive the alias exception.
        "sha512-MnA+YT8fwfJPgBx3m60MNqakm30XOkyIoH1y6huTQvC0PwZG7ki8NacLBcrPbNoo8vEZy7Jpuk7+jMO+CUovTQ==",
        "sha512-vK9P5/iUfdl95AI+JVyUuIcVtd4ofvtrOr3HNtM2yxC9bnMbEdp3x01OhQNnjb8IJYi38VlTE3mBXwcfvywuSw==",
    )
    private val dependencyAliasPaths = setOf("package/./dist/index.js", "package/dist/index.js")

    suspend fun copy(input: InputStream, output: File, expectedBytes: Long = -1, progress: (Long, Long) -> Unit = { _, _ -> }): String {
        if (expectedBytes > MAX_ARCHIVE_BYTES) tooLarge()
        val digest = MessageDigest.getInstance("SHA-512")
        var count = 0L
        Files.newOutputStream(output.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { sink ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                coroutineContext.ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                if (count > MAX_ARCHIVE_BYTES - read) tooLarge()
                count += read
                digest.update(buffer, 0, read)
                sink.write(buffer, 0, read)
                progress(count, expectedBytes)
            }
        }
        if (count == 0L || (expectedBytes >= 0 && expectedBytes != count)) {
            packageFailure(R.string.maple_plugin_packages_truncated, "The package download is incomplete (%1\$d of %2\$d bytes).", count, expectedBytes)
        }
        return "sha512-" + Base64.getEncoder().encodeToString(digest.digest())
    }

    fun validIntegrity(value: String): Boolean = value.startsWith("sha512-") && runCatching {
        val encoded = value.removePrefix("sha512-")
        val decoded = Base64.getDecoder().decode(encoded)
        decoded.size == 64 && Base64.getEncoder().encodeToString(decoded) == encoded
    }.getOrDefault(false)

    fun verifyIntegrity(expected: String, actual: String) {
        if (!validIntegrity(expected) || !validIntegrity(actual) || !MessageDigest.isEqual(expected.toByteArray(), actual.toByteArray())) {
            packageFailure(R.string.maple_plugin_packages_integrity, "The package SHA-512 digest differs from the pinned market digest.")
        }
    }

    suspend fun extract(archive: File, destination: File, progress: (Long) -> Unit = {}): JSONObject =
        extract(archive, destination, progress, null)

    /** The caller verifies SRI first; fixed alias exceptions also recheck the archive bytes here. */
    suspend fun extractDependency(archive: File, destination: File, verifiedSri: String): JSONObject =
        extract(archive, destination, {}, verifiedSri.takeIf { it in dependencyAliasArchives })

    private suspend fun extract(archive: File, destination: File, progress: (Long) -> Unit, aliasSri: String?): JSONObject {
        if (archive.length() > MAX_ARCHIVE_BYTES) tooLarge()
        val root = destination.canonicalFile
        if (Files.isSymbolicLink(destination.toPath()) || !root.isDirectory) {
            packageFailure(R.string.maple_plugin_packages_destination, "The package staging directory is invalid or is not empty.")
        }
        val paths = mutableMapOf<String, String>()
        var aliasExtracted = false
        var count = 0
        var bytes = 0L
        archive.inputStream().buffered().use { compressed ->
            if (aliasSri != null) verifyDependencyArchive(compressed, aliasSri)
            GZIPInputStream(compressed).use { gzip ->
                val expanded = PackageBoundedInputStream(gzip, MAX_EXPANDED_BYTES)
                TarArchiveInputStream(expanded).use { tar ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val entry = tar.nextEntry ?: break
                        if (++count > MAX_ENTRIES) {
                            packageFailure(R.string.maple_plugin_packages_entries, "The archive contains more than %1\$d entries.", MAX_ENTRIES)
                        }
                        val relative = path(entry.name)
                        if (relative.isEmpty() && entry.isDirectory) continue
                        if (!entry.isCheckSumOK || entry.isSymbolicLink || entry.isLink || entry.isSparse || (!entry.isDirectory && !entry.isFile)) {
                            packageFailure(R.string.maple_plugin_packages_entry, "The archive contains an unsupported entry: %1\$s", entry.name)
                        }
                        val previous = paths.putIfAbsent(relative, entry.name)
                        val alias = previous != null && aliasSri != null && !aliasExtracted && entry.isFile &&
                            relative == "dist/index.js" && previous != entry.name &&
                            previous in dependencyAliasPaths && entry.name in dependencyAliasPaths
                        if (relative == ORIGINAL_ARCHIVE || (previous != null && !alias)) duplicatePath(entry.name)
                        val target = File(root, relative).canonicalFile
                        if (target == root || !target.toPath().startsWith(root.toPath())) unsafePath(entry.name)
                        if (entry.size < 0 || entry.size > MAX_EXPANDED_BYTES - bytes) expandedTooLarge()
                        bytes += entry.size
                        if (relative == "package.json" && entry.size > MAX_MANIFEST_BYTES) {
                            packageFailure(R.string.maple_plugin_packages_manifest_size, "package.json exceeds the %1\$d KiB limit.", MAX_MANIFEST_BYTES / 1024)
                        }
                        if (alias) {
                            if (!target.isFile || target.length() != entry.size) duplicatePath(entry.name)
                            val original = target.readBytes()
                            val duplicate = ByteArray(original.size)
                            var remaining = entry.size
                            while (remaining > 0) {
                                coroutineContext.ensureActive()
                                val read = tar.read(duplicate, duplicate.size - remaining.toInt(), minOf(DEFAULT_BUFFER_SIZE.toLong(), remaining).toInt())
                                if (read <= 0) throw IOException(packageText(R.string.maple_plugin_packages_archive_truncated, "The package archive is truncated."))
                                remaining -= read
                                progress(bytes - remaining)
                            }
                            if (!original.contentEquals(duplicate)) duplicatePath(entry.name)
                            aliasExtracted = true
                            continue
                        }
                        if (entry.isDirectory) {
                            Files.createDirectories(target.toPath())
                        } else {
                            Files.createDirectories(target.parentFile!!.toPath())
                            if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                                duplicatePath(entry.name)
                            }
                            Files.newOutputStream(target.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { output ->
                                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                var remaining = entry.size
                                while (remaining > 0) {
                                    coroutineContext.ensureActive()
                                    val read = tar.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                                    if (read <= 0) throw IOException(packageText(R.string.maple_plugin_packages_archive_truncated, "The package archive is truncated."))
                                    output.write(buffer, 0, read)
                                    remaining -= read
                                    progress(bytes - remaining)
                                }
                            }
                            if (entry.mode and 0b001001001 != 0) target.setExecutable(true, true)
                        }
                    }
                    // Read through the gzip trailer as well, so a bad CRC or truncated gzip is a failure.
                    val tail = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = expanded.read(tail)
                        if (read < 0) break
                        if ((0 until read).any { tail[it] != 0.toByte() }) {
                            packageFailure(R.string.maple_plugin_packages_trailing, "The package contains data after the tar archive.")
                        }
                    }
                }
            }
        }
        val manifest = File(root, "package.json")
        if (!manifest.isFile || manifest.length() > MAX_MANIFEST_BYTES) {
            packageFailure(R.string.maple_plugin_packages_missing_manifest, "The archive must contain package/package.json.")
        }
        val parsed = try {
            JSONObject(manifest.readText(Charsets.UTF_8).removePrefix("\uFEFF"))
        } catch (error: Exception) {
            packageFailure(R.string.maple_plugin_packages_manifest_json, "package.json is invalid: %1\$s", error.message.orEmpty())
        }
        PluginPackageRules.validate(parsed)
        return parsed
    }

    private suspend fun verifyDependencyArchive(input: BufferedInputStream, expected: String) {
        // Keep the verified bytes buffered so extraction reads the same archive contents.
        input.mark(MAX_ARCHIVE_BYTES.toInt() + 1)
        val digest = MessageDigest.getInstance("SHA-512")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var count = 0L
        while (true) {
            coroutineContext.ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            if (count > MAX_ARCHIVE_BYTES - read) tooLarge()
            count += read
            digest.update(buffer, 0, read)
        }
        verifyIntegrity(expected, "sha512-" + Base64.getEncoder().encodeToString(digest.digest()))
        input.reset()
    }

    private fun path(raw: String): String {
        if (raw.length > 2048 || raw.startsWith('/') || '\\' in raw || ':' in raw || raw.any { it.code < 32 || it.code == 127 }) unsafePath(raw)
        val parts = raw.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.firstOrNull() != "package" || parts.any { it == ".." || it.endsWith(' ') || it.endsWith('.') || windowsDevice.matches(it) }) unsafePath(raw)
        return parts.drop(1).joinToString("/")
    }

    private fun unsafePath(path: String): Nothing =
        packageFailure(R.string.maple_plugin_packages_path, "The archive contains an invalid package path: %1\$s", path.take(160))

    private fun duplicatePath(path: String): Nothing =
        packageFailure(R.string.maple_plugin_packages_duplicate, "The archive contains a duplicate or reserved path: %1\$s", path)

    private fun tooLarge(): Nothing =
        packageFailure(R.string.maple_plugin_packages_compressed_size, "The compressed package exceeds the %1\$d MiB limit.", MAX_ARCHIVE_BYTES / 1024 / 1024)

    internal fun expandedTooLarge(): Nothing =
        packageFailure(R.string.maple_plugin_packages_expanded_size, "The expanded package exceeds the %1\$d MiB limit.", MAX_EXPANDED_BYTES / 1024 / 1024)
}

internal class PackageBoundedInputStream(input: InputStream, private val limit: Long) : FilterInputStream(input) {
    private var count = 0L

    override fun read(): Int {
        val value = `in`.read()
        if (value >= 0) add(1)
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val read = `in`.read(buffer, offset, minOf(length.toLong(), (limit - count + 1).coerceAtLeast(1)).toInt())
        if (read > 0) add(read.toLong())
        return read
    }

    override fun skip(amount: Long): Long {
        var remaining = amount
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (remaining > 0) {
            val read = read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) break
            remaining -= read
        }
        return amount - remaining
    }

    private fun add(amount: Long) {
        if (count > limit - amount) PluginPackageArchive.expandedTooLarge()
        count += amount
    }
}
