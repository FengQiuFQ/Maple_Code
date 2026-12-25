package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.DirectoryIteratorException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.SPARSE
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import org.json.JSONArray
import org.json.JSONObject

internal enum class PluginProjectProblem(val text: Int, val fallback: String) {
    SOURCE(R.string.maple_plugin_project_source, "The selected workspace is not an accessible folder: %1\$s"),
    BLOCKED(R.string.maple_plugin_project_blocked, "The selected workspace is excluded from plugin access: %1\$s"),
    DESTINATION(R.string.maple_plugin_project_destination, "The project staging folder is invalid or is not empty."),
    READ(R.string.maple_plugin_project_read, "The workspace item could not be read: %1\$s"),
    LINK(R.string.maple_plugin_project_link, "The workspace item is a symbolic link: %1\$s"),
    TYPE(R.string.maple_plugin_project_type, "The workspace item is not a regular file or folder: %1\$s"),
    LIMIT(R.string.maple_plugin_project_limit, "The project exceeds the snapshot depth, file count, or size limit: %1\$s"),
    JSON(R.string.maple_plugin_project_json, "The project JSON is invalid: %1\$s"),
    IMAGE(R.string.maple_plugin_project_image, "The preview image format does not match its file extension: %1\$s"),
    CHANGED(R.string.maple_plugin_project_changed, "The workspace item changed during the snapshot. Refresh to try again: %1\$s"),
    SPACE(R.string.maple_plugin_project_space, "There is not enough available storage for the project snapshot."),
    WRITE(R.string.maple_plugin_project_write, "The project snapshot could not be written: %1\$s"),
}

internal class PluginProjectSnapshotException(
    val problem: PluginProjectProblem,
    val relativePath: String,
    cause: Throwable? = null,
) : IOException(AppStrings.get(problem.text, problem.fallback, relativePath), cause)

private const val PROJECT_MAX_DEPTH = 12
private const val PROJECT_MAX_ENTRIES = 2048
private const val PROJECT_MAX_FILE_BYTES = 64L * 1024 * 1024
private const val PROJECT_MAX_TOTAL_BYTES = 256L * 1024 * 1024
private const val PROJECT_MAX_IMAGE_BYTES = 8L * 1024 * 1024
private const val PROJECT_MAX_IMAGES_BYTES = 32L * 1024 * 1024
private const val PROJECT_MAX_JSON_BYTES = 256L * 1024
private const val PROJECT_STORAGE_RESERVE = 16L * 1024 * 1024
internal val pluginProjectTrees = listOf("结果文件/manuscript", "结果文件/figures", "手稿文书")
private val projectJsonFiles = listOf("00_pipeline_state.json", ".ddj_conclusions.json", "citation_verification.json")
private val projectImageExtensions = setOf("png", "jpg", "jpeg", "webp", "gif")

/**
 * Builds an unpublished, bounded projection for dsh-ddj-go's native panels. Call on an IO thread.
 * Document bytes are never read: their names, sizes and mtimes are represented by zero-filled sparse files.
 * Only supported images and the fields consumed by native.js enter the projection as content.
 * A failed destination remains unpublished and belongs to the caller for cleanup.
 */
internal fun stagePluginProject(source: File, destination: File, isBlocked: (File) -> Boolean = { false }) {
    val sourcePath = source.toPath().toAbsolutePath().normalize()
    if (isBlocked(sourcePath.toFile())) projectFailure(PluginProjectProblem.BLOCKED, source.name)
    projectDirectory(sourcePath, source.name) ?: projectFailure(PluginProjectProblem.SOURCE, source.name)
    val root = projectIo(PluginProjectProblem.SOURCE, source.name) { sourcePath.toRealPath() }
    val output = projectIo(PluginProjectProblem.DESTINATION, "") { destination.canonicalFile.toPath() }
    val destinationAttributes = projectAttributes(destination.toPath(), "")
    if (destinationAttributes?.isSymbolicLink == true) projectFailure(PluginProjectProblem.LINK, "")
    if (output.startsWith(root) || root.startsWith(output) || destinationAttributes?.isDirectory == false) {
        projectFailure(PluginProjectProblem.DESTINATION, "")
    }
    projectIo(PluginProjectProblem.DESTINATION, "") {
        Files.createDirectories(output)
        Files.newDirectoryStream(output).use { if (it.iterator().hasNext()) projectFailure(PluginProjectProblem.DESTINATION, "") }
    }
    val available = projectIo(PluginProjectProblem.SPACE, "") { output.toFile().usableSpace } - PROJECT_STORAGE_RESERVE
    if (available < 0) projectFailure(PluginProjectProblem.SPACE, "")
    var entries = 0
    var scanned = 0
    var bytes = 0L
    var imageBytes = 0L

    fun account(relative: String, attributes: BasicFileAttributes, image: Boolean = false) {
        val size = if (attributes.isRegularFile) attributes.size() else 0L
        if (++entries > PROJECT_MAX_ENTRIES || size !in 0..PROJECT_MAX_FILE_BYTES ||
            size > PROJECT_MAX_TOTAL_BYTES - bytes || image &&
            (size > PROJECT_MAX_IMAGE_BYTES || size > PROJECT_MAX_IMAGES_BYTES - imageBytes)) {
            projectFailure(PluginProjectProblem.LIMIT, relative)
        }
        bytes += size
        if (image) imageBytes += size
        // Budget the full logical size even when SPARSE is ignored by the destination filesystem.
        if (bytes > available) projectFailure(PluginProjectProblem.SPACE, relative)
    }

    fun tree(relative: String, depth: Int) {
        val input = root.resolve(relative)
        val target = output.resolve(relative)
        if (isBlocked(input.toFile())) {
            if (depth == 0) projectIo(PluginProjectProblem.WRITE, relative) { Files.createDirectories(target) }
            return
        }
        if (depth > PROJECT_MAX_DEPTH) projectFailure(PluginProjectProblem.LIMIT, relative)
        val attributes = projectAttributes(input, relative)
        if (attributes == null) {
            projectIo(PluginProjectProblem.WRITE, relative) { Files.createDirectories(target) }
            return
        }
        projectReadable(input, relative, attributes)
        if (depth == 0 && !attributes.isDirectory) projectFailure(PluginProjectProblem.TYPE, relative)
        if (attributes.isDirectory) {
            account(relative, attributes)
            projectIo(PluginProjectProblem.WRITE, relative) { Files.createDirectories(target) }
            projectIo(PluginProjectProblem.READ, relative) {
                Files.newDirectoryStream(input).use { children ->
                    for (child in children) {
                        val name = child.fileName.toString()
                        if (++scanned > PROJECT_MAX_ENTRIES) projectFailure(PluginProjectProblem.LIMIT, relative)
                        if (!name.startsWith('.')) tree("$relative/$name", depth + 1)
                    }
                }
            }
        } else {
            val extension = input.fileName.toString().substringAfterLast('.', "").lowercase()
            val image = extension in projectImageExtensions
            account(relative, attributes, image)
            val content = projectIo(PluginProjectProblem.READ, relative) {
                FileChannel.open(input, READ, NOFOLLOW_LINKS).use { channel ->
                    if (channel.size() != attributes.size()) projectFailure(PluginProjectProblem.CHANGED, relative)
                    if (image) projectReadBytes(channel, attributes.size(), relative) else null
                }
            }
            if (content != null && !projectImageMatches(extension, content)) projectFailure(PluginProjectProblem.IMAGE, relative)
            projectIo(PluginProjectProblem.WRITE, relative) {
                FileChannel.open(target, CREATE_NEW, WRITE, SPARSE).use { channel ->
                    if (content != null) {
                        val buffer = ByteBuffer.wrap(content)
                        while (buffer.hasRemaining()) channel.write(buffer)
                    } else if (attributes.size() > 0) {
                        channel.position(attributes.size() - 1)
                        channel.write(ByteBuffer.wrap(byteArrayOf(0)))
                    }
                }
            }
        }
        projectUnchanged(input, relative, attributes)
        projectIo(PluginProjectProblem.WRITE, relative) { Files.setLastModifiedTime(target, attributes.lastModifiedTime()) }
    }

    // Validate each named parent before resolving a child; never enumerate the workspace root.
    val results = if (isBlocked(root.resolve("结果文件").toFile())) null else projectDirectory(root.resolve("结果文件"), "结果文件")
    for (relative in pluginProjectTrees) {
        if (relative.startsWith("结果文件/") && results == null) {
            projectIo(PluginProjectProblem.WRITE, relative) { Files.createDirectories(output.resolve(relative)) }
        } else tree(relative, 0)
    }
    val engineering = "工程文件"
    projectIo(PluginProjectProblem.WRITE, engineering) { Files.createDirectories(output.resolve(engineering)) }
    if (!isBlocked(root.resolve(engineering).toFile()) && projectDirectory(root.resolve(engineering), engineering) != null) {
        for (name in projectJsonFiles) {
            val relative = "$engineering/$name"
            val input = root.resolve(relative)
            if (isBlocked(input.toFile())) continue
            val attributes = projectAttributes(input, relative) ?: continue
            projectReadable(input, relative, attributes)
            if (!attributes.isRegularFile) projectFailure(PluginProjectProblem.TYPE, relative)
            if (attributes.size() > PROJECT_MAX_JSON_BYTES) projectFailure(PluginProjectProblem.LIMIT, relative)
            account(relative, attributes)
            val content = projectIo(PluginProjectProblem.READ, relative) {
                FileChannel.open(input, READ, NOFOLLOW_LINKS).use { projectReadBytes(it, attributes.size(), relative) }
            }
            val projected = projectIo(PluginProjectProblem.JSON, relative) {
                try {
                    val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(content)).toString()
                    projectJson(name, JSONObject(text.removePrefix("\uFEFF")), relative).toString().toByteArray(Charsets.UTF_8)
                } catch (failure: org.json.JSONException) {
                    projectFailure(PluginProjectProblem.JSON, relative, failure)
                }
            }
            projectUnchanged(input, relative, attributes)
            projectIo(PluginProjectProblem.WRITE, relative) {
                Files.write(output.resolve(relative), projected, CREATE_NEW, WRITE)
                Files.setLastModifiedTime(output.resolve(relative), attributes.lastModifiedTime())
            }
        }
    }
}

private fun projectAttributes(path: Path, relative: String): BasicFileAttributes? = projectIo(PluginProjectProblem.READ, relative) {
    try { Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS) }
    catch (_: NoSuchFileException) { null }
}

private fun projectReadable(path: Path, relative: String, attributes: BasicFileAttributes) {
    if (attributes.isSymbolicLink) projectFailure(PluginProjectProblem.LINK, relative)
    if (!attributes.isDirectory && !attributes.isRegularFile) projectFailure(PluginProjectProblem.TYPE, relative)
    if (!Files.isReadable(path)) projectFailure(PluginProjectProblem.READ, relative)
}

private fun projectDirectory(path: Path, relative: String): BasicFileAttributes? = projectAttributes(path, relative)?.also {
    projectReadable(path, relative, it)
    if (!it.isDirectory) projectFailure(PluginProjectProblem.TYPE, relative)
}

private fun projectUnchanged(path: Path, relative: String, before: BasicFileAttributes) {
    val after = projectAttributes(path, relative) ?: projectFailure(PluginProjectProblem.CHANGED, relative)
    if (after.isSymbolicLink || before.size() != after.size() || before.lastModifiedTime() != after.lastModifiedTime() ||
        before.fileKey()?.let { it != after.fileKey() } == true) projectFailure(PluginProjectProblem.CHANGED, relative)
}

internal fun projectReadBytes(channel: FileChannel, size: Long, relative: String): ByteArray {
    val content = ByteArray(size.toInt())
    val buffer = ByteBuffer.wrap(content)
    while (buffer.hasRemaining()) if (channel.read(buffer) < 0) projectFailure(PluginProjectProblem.CHANGED, relative)
    if (channel.read(ByteBuffer.allocate(1)) >= 0) projectFailure(PluginProjectProblem.CHANGED, relative)
    return content
}

private fun projectImageMatches(extension: String, content: ByteArray): Boolean {
    fun matches(offset: Int, vararg bytes: Int): Boolean = content.size >= offset + bytes.size &&
        bytes.indices.all { content[offset + it].toInt() and 255 == bytes[it] }
    return when (extension) {
        "png" -> matches(0, 137, 80, 78, 71, 13, 10, 26, 10)
        "jpg", "jpeg" -> matches(0, 255, 216, 255)
        "gif" -> matches(0, 71, 73, 70, 56, 55, 97) || matches(0, 71, 73, 70, 56, 57, 97)
        "webp" -> matches(0, 82, 73, 70, 70) && matches(8, 87, 69, 66, 80)
        else -> false
    }
}

private fun projectJson(name: String, source: JSONObject, relative: String): JSONObject {
    fun fields(value: JSONObject, keys: List<String>): JSONObject = JSONObject().apply {
        for (key in keys) {
            val text = value.opt(key) as? String ?: continue
            if (text.length > 512) projectFailure(PluginProjectProblem.LIMIT, relative)
            put(key, text)
        }
    }
    fun rows(key: String, keys: List<String>): JSONArray? = source.optJSONArray(key)?.let { items ->
        if (items.length() > PROJECT_MAX_ENTRIES) projectFailure(PluginProjectProblem.LIMIT, relative)
        JSONArray().apply { for (i in 0 until items.length()) put(fields(items.optJSONObject(i) ?: JSONObject(), keys)) }
    }
    return when (name) {
        "00_pipeline_state.json" -> fields(source, listOf("project", "scenario", "updated", "current_step")).apply {
            rows("steps", listOf("id", "label", "status", "module"))?.let { put("steps", it) }
        }
        ".ddj_conclusions.json" -> JSONObject().apply { rows("conclusions", listOf("status"))?.let { put("conclusions", it) } }
        else -> JSONObject().apply {
            source.optJSONObject("counts")?.let { counts ->
                put("counts", JSONObject().apply {
                    for (key in listOf("conflict", "not_found", "needs_review")) {
                        val value = counts.opt(key)
                        val number = (value as? Number)?.toDouble() ?: (value as? String)?.toDoubleOrNull() ?: continue
                        if (!number.isFinite() || number < 0 || number > 9_007_199_254_740_991.0 || number % 1.0 != 0.0) {
                            projectFailure(PluginProjectProblem.JSON, relative)
                        }
                        put(key, number.toLong())
                    }
                })
            }
        }
    }
}

internal fun projectFailure(problem: PluginProjectProblem, relative: String, cause: Throwable? = null): Nothing =
    throw PluginProjectSnapshotException(problem, relative, cause)

internal inline fun <T> projectIo(problem: PluginProjectProblem, relative: String, operation: () -> T): T = try {
    operation()
} catch (failure: PluginProjectSnapshotException) {
    throw failure
} catch (failure: IOException) {
    projectFailure(problem, relative, failure)
} catch (failure: DirectoryIteratorException) {
    projectFailure(problem, relative, failure.cause ?: failure)
} catch (failure: SecurityException) {
    projectFailure(problem, relative, failure)
}
