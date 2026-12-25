package io.github.mangi.eta.agent.plugin

import android.util.AtomicFile
import io.github.mangi.eta.R
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Never place the index or the private config inside a package's writable tree. */
internal data class PluginRecord(
    val entry: PluginEntry,
    val directory: String,
    val active: Boolean,
    val local: Boolean,
    val settings: JSONObject,
    val marketSource: String = "",
) {
    init {
        require(UUID.fromString(directory).toString() == directory)
    }

    fun encode(): JSONObject = JSONObject()
        .put("directory", directory).put("active", active).put("local", local).put("settings", settings)
        .put("name", entry.name).put("version", entry.version).put("title", entry.title)
        .put("description", entry.description).put("icon", entry.icon).put("web", entry.web)
        .put("needsConfig", entry.needsConfig)
        .put("marketSource", marketSource)
        .put("projectPath", entry.projectPath?.takeIf { entry.supportsProject && !local && marketSource.isEmpty() })
        .put("transcriptPreviewGrant", if (entry.supportsTranscriptPreview && entry.projectPath != null &&
            !local && marketSource.isEmpty()) JSONObject()
            .put("directory", directory).put("name", entry.name).put("version", entry.version)
            .put("local", local).put("marketSource", marketSource).put("projectPath", entry.projectPath) else null)
        .apply {
            put("transcriptImportGrant", if (entry.transcriptImportEnabled && entry.projectPath?.let { File(it).isAbsolute } == true)
                optJSONObject("transcriptPreviewGrant")?.let { JSONObject(it.toString()) } else null)
        }
        .put("disabledSurfaces", JSONArray(entry.disabledSurfaces.sorted()))
        .put("fileGuardGrant", if (entry.fileGuardEnabled) JSONObject()
            .put("directory", directory).put("name", entry.name).put("version", entry.version)
            .put("local", local).put("marketSource", marketSource) else null)
        .put("modelTextGrant", if (entry.modelTextEnabled) JSONObject()
            .put("directory", directory).put("name", entry.name).put("version", entry.version)
            .put("local", local).put("marketSource", marketSource) else null)
        .put("sessionDirectoryGrant", if (entry.sessionDirectoryEnabled && entry.supportsSessionDirectory &&
            !local && marketSource.isEmpty()) JSONObject()
            .put("directory", directory).put("name", entry.name).put("version", entry.version)
            .put("local", local).put("marketSource", marketSource) else null)
        .put("pluginCatalogGrant", if (entry.pluginCatalogEnabled && entry.supportsPluginCatalog &&
            !local && marketSource.isEmpty()) JSONObject()
            .put("directory", directory).put("name", entry.name).put("version", entry.version)
            .put("local", local).put("marketSource", marketSource) else null)
        .put("publicConfig", entry.config).put("schema", entry.schema).put("issues", JSONArray(entry.issues))

    fun withSurfaceEnabled(expected: PluginEntry, surface: String, enabled: Boolean): PluginRecord? {
        if (entry.name != expected.name || entry.generation != expected.generation ||
            entry.version != expected.version || entry.installedFrom != expected.installedFrom ||
            surface !in entry.registeredSwitches()) return null
        if (surface == "fileGuard") {
            if (!entry.enabled || entry.generation == 0L) return null
            return copy(entry = entry.copy(fileGuardEnabled = enabled))
        }
        if (surface == "modelText") {
            if (!active || !entry.enabled || entry.error != null || entry.generation <= 0) return null
            return copy(entry = entry.copy(modelTextEnabled = enabled))
        }
        if (surface == "sessionDirectory") {
            if (!active || local || marketSource.isNotEmpty() || !entry.enabled || entry.error != null || entry.generation <= 0) return null
            return copy(entry = entry.copy(sessionDirectoryEnabled = enabled))
        }
        if (surface == "pluginCatalog") {
            if (!active || local || marketSource.isNotEmpty() || !entry.enabled || entry.error != null || entry.generation <= 0 ||
                !expected.enabled || expected.error != null || surface !in expected.registeredSwitches()) return null
            return copy(entry = entry.copy(pluginCatalogEnabled = enabled))
        }
        if (surface == "transcriptImport") {
            if (!active || local || marketSource.isNotEmpty() || entry.projectPath != expected.projectPath ||
                encode().optJSONObject("transcriptPreviewGrant") == null) return null
            return copy(entry = entry.copy(transcriptImportEnabled = enabled))
        }
        val disabled = if (enabled) entry.disabledSurfaces - surface else entry.disabledSurfaces + surface
        return copy(entry = entry.copy(disabledSurfaces = disabled))
    }

    fun requireMarketSource(offer: PluginOffer?) {
        if (!local && offer != null && PluginMarketCatalog.normalizeSource(marketSource) != PluginMarketCatalog.normalizeSource(offer.marketSource)) {
            packageFailure(R.string.maple_plugin_packages_market_source_conflict, "This package is installed from another market source. Remove it before installing the version from the current source.")
        }
    }

    companion object {
        fun decode(json: JSONObject): PluginRecord = PluginRecord(
            entry = PluginEntry(
                name = json.getString("name"),
                version = json.getString("version"),
                title = json.getString("title"),
                description = json.optString("description"),
                icon = json.optString("icon"),
                web = json.optBoolean("web"),
                installedFrom = PluginMarketCatalog.normalizeSource(json.optString("marketSource")).takeUnless { json.getBoolean("local") },
                projectPath = projectPath(json),
                needsConfig = json.optBoolean("needsConfig"),
                config = json.optJSONObject("publicConfig") ?: JSONObject(),
                schema = json.optJSONObject("schema") ?: JSONObject(),
                issues = json.optJSONArray("issues").strings(),
                disabledSurfaces = json.optJSONArray("disabledSurfaces").strings().toSet(),
                // Consent belongs to this installation, never to package configuration or a replacement.
                fileGuardEnabled = json.optJSONObject("fileGuardGrant")?.let { grant ->
                    listOf("directory", "name", "version", "local", "marketSource").all { key ->
                        grant.has(key) && grant.opt(key) == json.opt(key)
                    }
                } == true,
                modelTextEnabled = json.optJSONObject("modelTextGrant")?.let { grant ->
                    listOf("directory", "name", "version", "local", "marketSource").all { key ->
                        grant.has(key) && grant.opt(key) == json.opt(key)
                    }
                } == true,
                sessionDirectoryEnabled = json.optJSONObject("sessionDirectoryGrant")?.let { grant ->
                    json.opt("local") == false && json.opt("marketSource") == "" &&
                        PluginEntry(json.getString("name"), json.getString("version"), "", installedFrom = "").supportsSessionDirectory &&
                        listOf("directory", "name", "version", "local", "marketSource").all { key ->
                            grant.has(key) && grant.opt(key) == json.opt(key)
                        }
                } == true,
                pluginCatalogEnabled = json.optJSONObject("pluginCatalogGrant")?.let { grant ->
                    json.opt("local") == false && json.opt("marketSource") == "" &&
                        PluginEntry(json.getString("name"), json.getString("version"), "", installedFrom = "").supportsPluginCatalog &&
                        listOf("directory", "name", "version", "local", "marketSource").all { key ->
                            grant.has(key) && grant.opt(key) == json.opt(key)
                        }
                } == true,
                transcriptImportEnabled = json.optJSONObject("transcriptImportGrant")?.let { grant ->
                    val preview = json.optJSONObject("transcriptPreviewGrant") ?: return@let false
                    projectPath(json) != null &&
                        listOf("directory", "name", "version", "local", "marketSource", "projectPath").all { key ->
                            grant.has(key) && preview.has(key) && grant.opt(key) == preview.opt(key) &&
                                grant.opt(key) == json.opt(key)
                        }
                } == true,
            ),
            directory = json.getString("directory"),
            active = json.getBoolean("active"),
            local = json.getBoolean("local"),
            settings = json.getJSONObject("settings"),
            marketSource = PluginMarketCatalog.normalizeSource(json.optString("marketSource")),
        )

        private fun projectPath(json: JSONObject): String? {
            val path = (json.opt("projectPath") as? String)?.takeIf { File(it).isAbsolute } ?: return null
            val source = PluginMarketCatalog.normalizeSource(json.optString("marketSource"))
            val identity = PluginEntry(json.getString("name"), json.getString("version"), "",
                installedFrom = source.takeUnless { json.getBoolean("local") })
            if (!identity.supportsProject || source.isNotEmpty()) return null
            if (!identity.supportsTranscriptPreview && !json.has("transcriptPreviewGrant")) return path
            if (!identity.supportsTranscriptPreview || json.opt("marketSource") != "" || json.opt("local") != false) return null
            val grant = json.optJSONObject("transcriptPreviewGrant") ?: return null
            return path.takeIf {
                listOf("directory", "name", "version", "local", "marketSource", "projectPath").all { key ->
                    grant.has(key) && grant.opt(key) == json.opt(key)
                }
            }
        }
    }
}

internal class PluginRegistry(file: File) {
    private val index = AtomicFile(file)

    fun load(): List<PluginRecord> {
        val text = try {
            index.readFully().toString(Charsets.UTF_8)
        } catch (_: FileNotFoundException) {
            return emptyList()
        }
        val entries = JSONArray(text)
        return List(entries.length()) { PluginRecord.decode(entries.getJSONObject(it)) }
    }

    fun save(records: Collection<PluginRecord>) {
        val serialized = JSONArray(records.map { it.encode() }).toString().toByteArray()
        val stream = index.startWrite()
        try {
            stream.write(serialized)
            index.finishWrite(stream)
        } catch (failure: Throwable) {
            index.failWrite(stream)
            throw failure
        }
    }
}

/** Empty password fields are not edits. An absent optional public key, in contrast, was cleared. */
internal fun pluginConfigWithSecrets(draft: JSONObject, current: JSONObject, schema: JSONObject): JSONObject {
    val merged = JSONObject(draft.toString())
    val fields = schema.optJSONObject("properties") ?: return merged
    for (key in fields.keys()) {
        val spec = fields.optJSONObject(key) ?: continue
        if (!current.has(key)) continue
        if (spec.optBoolean("secret") || spec.optBoolean("writeOnly") || spec.optString("format") == "password") {
            if (merged.optString(key).isEmpty()) merged.put(key, current.get(key))
        } else if (spec.has("properties")) {
            val child = pluginConfigWithSecrets(merged.optJSONObject(key) ?: JSONObject(), current.optJSONObject(key) ?: continue, spec)
            if (child.length() > 0) merged.put(key, child)
        }
    }
    return merged
}

internal fun publicPluginConfig(settings: JSONObject, schema: JSONObject): JSONObject {
    val result = JSONObject()
    val fields = schema.optJSONObject("properties") ?: return result
    for (key in fields.keys()) {
        val spec = fields.optJSONObject(key) ?: continue
        if (!settings.has(key) || spec.optBoolean("secret") || spec.optBoolean("writeOnly") || spec.optString("format") == "password") continue
        val child = settings.optJSONObject(key)
        result.put(key, if (child != null && spec.has("properties")) publicPluginConfig(child, spec) else settings.get(key))
    }
    return result
}

/** Do not follow symlinks created by a package or its dependencies. */
internal fun deletePluginDirectory(dir: File) {
    if (Files.isDirectory(dir.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
        dir.listFiles()?.forEach(::deletePluginDirectory)
    }
    Files.deleteIfExists(dir.toPath())
}

internal fun copyPluginData(source: File, destination: File) {
    if (Files.isSymbolicLink(source.toPath()) || !source.exists()) return
    if (source.isDirectory) {
        Files.createDirectory(destination.toPath())
        source.listFiles()?.forEach { copyPluginData(it, File(destination, it.name)) }
    } else if (source.isFile) {
        Files.copy(source.toPath(), destination.toPath())
    }
}
