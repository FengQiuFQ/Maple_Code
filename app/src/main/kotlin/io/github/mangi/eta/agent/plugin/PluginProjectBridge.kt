package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.agent.terminal.files.BlockedPaths
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Per-process, read-only directory under the host mount. Never mount the real workspace. */
internal class PluginProjectBridge(private val root: File, private val assets: File) {
    val mutex = Mutex()
    private var source: File? = null
    private var label: String? = null
    private var refreshed = 0L
    var revision = 0L
        private set

    suspend fun clear() = mutex.withLock { discard() }

    private fun discard() {
        source = null
        label = null
        deletePluginDirectory(root)
        // Original native.js copies gallery previews here. Never descend through a plugin-created link.
        if (Files.isDirectory(assets.toPath(), NOFOLLOW_LINKS)) deletePluginDirectory(File(assets, "preview"))
    }

    // Called under mutex, including the host request: an invocation cannot see a partially staged tree.
    fun prepare(folder: File?, displayName: String, operation: String, now: Long): String {
        val leaf = displayName.takeIf { it.isNotBlank() && it != "." && it != ".." &&
            it.toByteArray().size <= 240 && it.none { c -> c == '/' || c == '\\' || c.isISOControl() } } ?: "project"
        if (folder != source || leaf != label) discard()
        if (label != null && (folder == null || operation != "view" && operation != "tool" &&
                (operation != "feed" || now - refreshed < 30_000L))) return leaf

        val staging = Files.createTempDirectory(root.parentFile!!.parentFile!!.toPath(), "project-").toFile()
        try {
            val target = File(staging, leaf)
            if (folder == null) {
                for (path in pluginProjectTrees) Files.createDirectories(File(target, path).toPath())
            } else {
                val policy = BlockedPaths.policy()
                stagePluginProject(folder, target) { policy.match(it.absolutePath) != null }
            }
            deletePluginDirectory(root)
            Files.move(staging.toPath(), root.toPath(), ATOMIC_MOVE)
            if (label == null) revision++
            source = folder
            label = leaf
            refreshed = now
            return leaf
        } catch (failure: Exception) {
            discard()
            throw failure
        } finally {
            deletePluginDirectory(staging)
        }
    }
}
