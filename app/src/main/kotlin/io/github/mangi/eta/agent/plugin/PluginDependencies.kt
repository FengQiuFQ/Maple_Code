package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.R
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest
import java.util.Base64
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

/** Only complete, pinned trees bypass npm. Host peers remain the Node loader's responsibility. */
internal class PluginDependencies(index: JSONArray, private val locks: JSONObject? = null) {
    private val pins = List(index.length()) { index.getJSONObject(it) }
    private val supportedVersion = """[0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?"""
    private val supported = Regex("""(?:[~^]?$supportedVersion|\^[1-9][0-9]*(?:\.[0-9]+)?|[0-9]+|(?:>=|<=|>|<)\s*$supportedVersion(?:\s+(?:>=|<=|>|<)\s*$supportedVersion)*)""")

    private fun select(name: String, range: String): JSONObject? {
        if (name.startsWith("@deepseek-ai/") && name != "@deepseek-ai/schemastery" && name != "@deepseek-ai/cosmokit") return null
        if (range.length > 4096 ||
            range.split("||").any { !supported.matches(it.trim()) }
        ) return null
        return pins.firstOrNull { it.getString("name") == name && PluginSemver.satisfies(it.getString("version"), range) }
    }

    // A hoisted npm tree is private to one exact manifest. Never add its versions to select().
    private fun lockedPlan(manifest: JSONObject, raw: ByteArray): Map<String, JSONObject>? {
        val layout = locks?.getJSONObject("layouts")?.optJSONObject(manifest.optString("name")) ?: return null
        if (layout.getString("version") != manifest.optString("version")) return null
        val hash = MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it) }
        if (hash != layout.getString("manifestSha256")) return null
        val entries = locks.getJSONArray("pins")
        val index = (0 until entries.length()).map(entries::getJSONObject).associateBy {
            it.getString("name") to it.getString("version")
        }
        val paths = layout.getJSONObject("paths")
        val tree = linkedMapOf<String, JSONObject>()
        for (path in paths.keys().asSequence().sorted()) {
            val parts = path.split("/node_modules/")
            if (parts.any { !PluginPackageRules.validName(it) || it == "node_modules" }) return null
            if (parts.size > 1 && path.substringBeforeLast("/node_modules/") !in tree) return null
            val pin = index[parts.last() to paths.getString(path)] ?: return null
            if (!PluginSemver.valid(pin.getString("version")) || !PluginPackageArchive.validIntegrity(pin.getString("sri"))) return null
            tree[path] = pin
        }
        // Resolve the nearest visible version, including private overrides. Optional binaries
        // for other platforms are absent from the Linux/arm64 layout by design.
        fun resolves(owner: String, source: JSONObject): Boolean {
            for (field in listOf("dependencies", "optionalDependencies")) {
                val edges = source.optJSONObject(field) ?: continue
                for (name in edges.keys()) {
                    var parent = owner
                    while (parent.isNotEmpty() && "$parent/node_modules/$name" !in tree) {
                        parent = parent.substringBeforeLast("/node_modules/", "")
                    }
                    val path = if (parent.isEmpty()) name else "$parent/node_modules/$name"
                    val version = tree[path]?.getString("version") ?: layout.optJSONObject("bundled")?.opt(path) as? String
                    if (version == null && field == "optionalDependencies" && owner.isNotEmpty()) continue
                    if (version == null || !PluginSemver.satisfies(version, edges.getString(name))) return false
                }
            }
            return true
        }
        return tree.takeIf { resolves("", manifest) && tree.all { (owner, pin) -> resolves(owner, pin) } }
    }

    private fun plan(manifest: JSONObject): Map<String, JSONObject>? {
        if (manifest.has("bundledDependencies") || manifest.has("bundleDependencies")) return null
        val optional = if (manifest.has("optionalDependencies")) {
            manifest.optJSONObject("optionalDependencies") ?: return null
        } else JSONObject()
        val tree = linkedMapOf<String, JSONObject>()
        fun add(path: String, pin: JSONObject, ancestors: Set<String>): Boolean {
            val name = pin.getString("name")
            if (!PluginPackageRules.validName(name) || name in ancestors || unsupportedOptional(pin)) return false
            tree[path] = pin
            val edges = pin.getJSONObject("dependencies")
            for (child in edges.keys()) {
                val next = select(child, edges.optString(child)) ?: return false
                if (!add("$path/node_modules/$child", next, ancestors + name)) return false
            }
            return true
        }
        val direct = manifest.optJSONObject("dependencies") ?: JSONObject()
        for (name in direct.keys()) {
            if (optional.has(name)) continue
            // This audited media root uses the existing resolveDshHome host peer.
            if (name == "@deepseek-ai/dsh-home-paths" &&
                manifest.optString("name") == "@ccch1mneyyy/dsh-media" &&
                manifest.optString("version") == "0.4.0" &&
                direct.opt(name) == "0.2.1-rc.4 || >=0.2.2-rc.1 <0.3.0-0 || >=0.3.0-alpha.1 <0.4.0-0"
            ) continue
            if (!add(name, select(name, direct.optString(name)) ?: return null, emptySet())) return null
        }
        for (name in optional.keys()) {
            if (!add(name, select(name, optional.optString(name)) ?: return null, emptySet())) return null
        }
        val peers = manifest.optJSONObject("peerDependencies") ?: JSONObject()
        for (name in peers.keys()) {
            if (!direct.has(name) && !optional.has(name) && !name.startsWith("@deepseek-ai/")) {
                val pin = select(name, peers.optString(name)) ?: continue
                if (!add(name, pin, emptySet())) return null
            }
        }
        // Lucide's required React peer must be a sibling, not hidden under lucide-react.
        if (tree["lucide-react"]?.getString("version") == "0.468.0") {
            val react = tree["react"] ?: select("react", "18.3.1") ?: return null
            if (react.getString("version") != "18.3.1" ||
                peers.has("react") && !PluginSemver.satisfies("18.3.1", peers.optString("react"))
            ) return null
            if ("react" !in tree && !add("react", react, emptySet())) return null
        }
        return tree
    }

    private fun unsupportedOptional(manifest: JSONObject): Boolean = manifest.has("optionalDependencies") &&
        (manifest.optJSONObject("optionalDependencies")?.length() ?: -1) != 0

    suspend fun prepare(
        dir: File,
        fetch: suspend (name: String, version: String, destination: File) -> String,
        stage: (String, Float) -> Unit,
    ): Boolean {
        val modules = File(dir, "node_modules")
        if (Files.isSymbolicLink(modules.toPath())) {
            packageFailure(R.string.maple_plugin_process_package_invalid, "The plugin package directory is invalid.")
        }
        val raw = File(dir, "package.json").readBytes()
        val manifest = JSONObject(raw.toString(Charsets.UTF_8).removePrefix("\uFEFF"))
        val locked = lockedPlan(manifest, raw)
        val tree = locked ?: plan(manifest) ?: return false
        if (tree.isEmpty()) return true
        val receipt = ".maple-pins"
        val marker = File(modules, receipt)
        val bundleSri = if (locked == null) null else locks?.getJSONObject("layouts")
            ?.getJSONObject(manifest.getString("name"))?.opt("bundleSri") as? String
        val key = bundleSri.orEmpty() + tree.entries.sortedBy { it.key }.joinToString("\n") { (path, pin) -> path + ":" + pin.getString("sri") }
        val managed = Files.isRegularFile(marker.toPath(), NOFOLLOW_LINKS)
        if (modules.exists()) {
            if (!managed && bundleSri == null) return false
            if (managed && marker.length() <= 128 && marker.readText() == fingerprint(modules, receipt, key)) return true
        }

        val work = Files.createTempDirectory(dir.toPath(), ".maple-deps-").toFile()
        val staged = File(work, "node_modules")
        try {
            if (bundleSri != null) {
                // Start with the exact bundled files, not npm's newer versions. Never adopt an
                // unmarked tree that differs from the archived one (e.g. a prior npm install).
                val source = File(dir, PluginPackageArchive.ORIGINAL_ARCHIVE)
                if (!Files.isRegularFile(source.toPath(), NOFOLLOW_LINKS)) return false
                val original = File(work, "original.tgz")
                PluginPackageArchive.verifyIntegrity(bundleSri, source.inputStream().use { PluginPackageArchive.copy(it, original) })
                PluginPackageArchive.extract(original, work)
                if (!managed && modules.exists() && fingerprint(modules, "", key) != fingerprint(staged, "", key)) return false
            }
            val archives = mutableMapOf<String, File>()
            for ((i, entry) in tree.entries.withIndex()) {
                coroutineContext.ensureActive()
                val pin = entry.value
                val name = pin.getString("name")
                val version = pin.getString("version")
                val sri = pin.getString("sri")
                val progress = packageText(R.string.maple_plugin_process_dependency_item,
                    "Installing %1\$s@%2\$s (%3\$d/%4\$d)", name, version, i + 1, tree.size)
                stage(progress, i.toFloat() / tree.size)
                val archive = archives.getOrPut(sri) {
                    val file = File(work, "$i.tgz")
                    PluginPackageArchive.verifyIntegrity(sri, fetch(name, version, file))
                    file
                }
                val target = File(staged, entry.key)
                Files.createDirectories(target.toPath())
                val installed = if (locked != null) PluginPackageArchive.extractDependency(archive, target, sri)
                    else PluginPackageArchive.extract(archive, target)
                if (installed.optString("name") != name || installed.optString("version") != version ||
                    !matchesEdges(installed, pin, "dependencies") || !matchesEdges(installed, pin, "optionalDependencies")
                ) {
                    packageFailure(R.string.maple_plugin_process_dependency_mismatch,
                        "The contents of %1\$s@%2\$s differ from the dependency lock.", name, version)
                }
            }
            File(staged, receipt).writeText(checkNotNull(fingerprint(staged, receipt, key)))
            coroutineContext.ensureActive()
            val old = File(work, "previous")
            if (modules.exists()) Files.move(modules.toPath(), old.toPath(), ATOMIC_MOVE)
            try {
                Files.move(staged.toPath(), modules.toPath(), ATOMIC_MOVE)
            } catch (error: Exception) {
                if (old.exists()) Files.move(old.toPath(), modules.toPath(), ATOMIC_MOVE)
                throw error
            }
            stage(packageText(R.string.maple_plugin_process_dependencies_ready, "Plugin dependencies verified"), 1f)
            return true
        } finally {
            deletePluginDirectory(work)
        }
    }

    private fun matchesEdges(manifest: JSONObject, pin: JSONObject, field: String): Boolean {
        val expected = pin.optJSONObject(field) ?: JSONObject()
        val actual = if (manifest.has(field)) manifest.optJSONObject(field) ?: return false else JSONObject()
        return actual.length() == expected.length() && expected.keys().asSequence().all { actual.opt(it) == expected.getString(it) }
    }

    // A ready marker alone misses removed or changed files inside nested modules.
    private suspend fun fingerprint(root: File, receipt: String, key: String): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(key.toByteArray())
        val buffer = ByteArray(32 * 1024)
        val content = MessageDigest.getInstance("SHA-256")
        Files.walk(root.toPath()).use { paths ->
            for (path in paths.sorted().iterator()) {
                coroutineContext.ensureActive()
                if (Files.isDirectory(path, NOFOLLOW_LINKS)) continue
                if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return null
                val name = root.toPath().relativize(path).toString()
                if (name == receipt) continue
                digest.update(name.toByteArray())
                digest.update(0.toByte())
                Files.newInputStream(path).buffered().use { input ->
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        content.update(buffer, 0, count)
                    }
                }
                digest.update(content.digest())
            }
        }
        return Base64.getEncoder().encodeToString(digest.digest())
    }
}
