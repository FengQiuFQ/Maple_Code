package io.github.mangi.eta.agent.plugin

import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes

private const val TRANSCRIPT_MAX_FILES = 20
private const val TRANSCRIPT_MAX_SCANNED = 256
private const val TRANSCRIPT_MAX_FILE_BYTES = 2L * 1024 * 1024
private const val TRANSCRIPT_MAX_TOTAL_BYTES = 8L * 1024 * 1024
private val transcriptExtensions = setOf("json", "jsonl", "md")

/** Copies selected workspace transcripts into an existing, empty unpublished staging directory. */
internal fun stagePluginTranscripts(
    source: File,
    destination: File,
    file: String?,
    isBlocked: (File) -> Boolean = { false },
) {
    if (file != null && !transcriptName(file)) projectFailure(PluginProjectProblem.TYPE, "transcripts")
    val sourcePath = source.toPath().toAbsolutePath().normalize()
    if (isBlocked(sourcePath.toFile())) projectFailure(PluginProjectProblem.BLOCKED, source.name)
    val sourceAttributes = transcriptDirectory(sourcePath, source.name, PluginProjectProblem.SOURCE)
    val root = projectIo(PluginProjectProblem.SOURCE, source.name) { sourcePath.toRealPath() }
    if (isBlocked(root.toFile())) projectFailure(PluginProjectProblem.BLOCKED, source.name)
    val input = root.resolve("transcripts")
    if (isBlocked(input.toFile())) projectFailure(PluginProjectProblem.BLOCKED, "transcripts")
    val directoryAttributes = transcriptDirectory(input, "transcripts", PluginProjectProblem.SOURCE)
    val outputPath = destination.toPath().toAbsolutePath().normalize()
    val outputAttributes = transcriptAttributes(outputPath, "", PluginProjectProblem.DESTINATION)
    if (outputAttributes.isSymbolicLink) projectFailure(PluginProjectProblem.LINK, "")
    if (!outputAttributes.isDirectory) projectFailure(PluginProjectProblem.DESTINATION, "")
    val output = projectIo(PluginProjectProblem.DESTINATION, "") { outputPath.toRealPath() }
    if (output.startsWith(root) || root.startsWith(output)) projectFailure(PluginProjectProblem.DESTINATION, "")
    projectIo(PluginProjectProblem.DESTINATION, "") {
        Files.newDirectoryStream(output).use { if (it.iterator().hasNext()) projectFailure(PluginProjectProblem.DESTINATION, "") }
    }
    val selected = ArrayList<Pair<Path, BasicFileAttributes>>()
    var total = 0L

    fun select(path: Path) {
        val name = path.fileName.toString()
        if (!transcriptName(name)) return
        val relative = "transcripts/$name"
        if (path.parent != input) projectFailure(PluginProjectProblem.TYPE, relative)
        if (isBlocked(path.toFile())) projectFailure(PluginProjectProblem.BLOCKED, relative)
        val attributes = transcriptAttributes(path, relative)
        if (attributes.isSymbolicLink) projectFailure(PluginProjectProblem.LINK, relative)
        if (attributes.isDirectory && file == null) return
        if (!attributes.isRegularFile) projectFailure(PluginProjectProblem.TYPE, relative)
        if (projectIo(PluginProjectProblem.READ, relative) { Files.isHidden(path) }) {
            if (file != null) projectFailure(PluginProjectProblem.TYPE, relative)
            return
        }
        if (!Files.isReadable(path)) projectFailure(PluginProjectProblem.READ, relative)
        val size = attributes.size()
        if (selected.size >= TRANSCRIPT_MAX_FILES || size !in 0..TRANSCRIPT_MAX_FILE_BYTES || size > TRANSCRIPT_MAX_TOTAL_BYTES - total) {
            projectFailure(PluginProjectProblem.LIMIT, relative)
        }
        total += size
        selected += path to attributes
    }

    if (file != null) select(input.resolve(file)) else projectIo(PluginProjectProblem.READ, "transcripts") {
        var scanned = 0
        Files.newDirectoryStream(input).use { children ->
            for (child in children) {
                if (++scanned > TRANSCRIPT_MAX_SCANNED) projectFailure(PluginProjectProblem.LIMIT, "transcripts")
                select(child)
            }
        }
    }
    for ((path, attributes) in selected) {
        val relative = "transcripts/${path.fileName}"
        transcriptUnchanged(sourcePath, source.name, sourceAttributes)
        transcriptUnchanged(input, "transcripts", directoryAttributes)
        transcriptUnchanged(path, relative, attributes)
        val content = projectIo(PluginProjectProblem.READ, relative) {
            FileChannel.open(path, READ, NOFOLLOW_LINKS).use { channel ->
                if (channel.size() != attributes.size()) projectFailure(PluginProjectProblem.CHANGED, relative)
                projectReadBytes(channel, attributes.size(), relative)
            }
        }
        transcriptUnchanged(path, relative, attributes)
        transcriptUnchanged(input, "transcripts", directoryAttributes)
        val currentOutput = transcriptAttributes(outputPath, "", PluginProjectProblem.DESTINATION)
        if (!currentOutput.isDirectory || currentOutput.isSymbolicLink ||
            outputAttributes.fileKey()?.let { it != currentOutput.fileKey() } == true) {
            projectFailure(PluginProjectProblem.DESTINATION, "")
        }
        projectIo(PluginProjectProblem.WRITE, relative) {
            FileChannel.open(output.resolve(path.fileName), CREATE_NEW, WRITE, NOFOLLOW_LINKS).use { channel ->
                val buffer = ByteBuffer.wrap(content)
                while (buffer.hasRemaining()) channel.write(buffer)
            }
            Files.setLastModifiedTime(output.resolve(path.fileName), attributes.lastModifiedTime())
        }
    }
    transcriptUnchanged(sourcePath, source.name, sourceAttributes)
    transcriptUnchanged(input, "transcripts", directoryAttributes)
}

private fun transcriptName(name: String): Boolean = name.isNotBlank() && !name.startsWith('.') &&
    name.none { it == '/' || it == '\\' || it == ':' || it.isISOControl() } &&
    name.substringAfterLast('.', "").lowercase() in transcriptExtensions

private fun transcriptAttributes(path: Path, relative: String, problem: PluginProjectProblem = PluginProjectProblem.READ): BasicFileAttributes =
    projectIo(problem, relative) { Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS) }

private fun transcriptDirectory(path: Path, relative: String, problem: PluginProjectProblem): BasicFileAttributes =
    transcriptAttributes(path, relative, problem).also {
        if (it.isSymbolicLink) projectFailure(PluginProjectProblem.LINK, relative)
        if (!it.isDirectory) projectFailure(PluginProjectProblem.TYPE, relative)
        if (!Files.isReadable(path)) projectFailure(PluginProjectProblem.READ, relative)
    }

private fun transcriptUnchanged(path: Path, relative: String, before: BasicFileAttributes) {
    val after = transcriptAttributes(path, relative, PluginProjectProblem.CHANGED)
    if (after.isSymbolicLink || before.isDirectory != after.isDirectory || before.isRegularFile != after.isRegularFile ||
        before.size() != after.size() || before.lastModifiedTime() != after.lastModifiedTime() ||
        before.fileKey()?.let { it != after.fileKey() } == true) projectFailure(PluginProjectProblem.CHANGED, relative)
}
