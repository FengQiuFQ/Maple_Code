package io.github.mangi.eta.agent.plugin

import java.io.DataInputStream
import java.io.File
import java.util.Base64
import org.json.JSONObject

internal const val PLUGIN_ICON_LIMIT = 512 * 1024

/** Resolve the package avatar, never the dshGo.icon glyph used by native surfaces. */
internal fun pluginPackageIcon(directory: File, manifest: JSONObject? = null): File? = try {
    val root = directory.canonicalFile
    val json = manifest ?: File(root, "package.json").let { file ->
        require(file.canonicalFile == file && file.length() in 1..PluginPackageArchive.MAX_MANIFEST_BYTES)
        JSONObject(file.readText().removePrefix("\uFEFF"))
    }
    val path = json.optString("icon").removePrefix("./")
    require(path.length in 1..512 && '\\' !in path && ':' !in path && path.split('/').none { it.isEmpty() || it == "." || it == ".." })
    require(path.substringAfterLast('.').lowercase() in setOf("png", "jpg", "jpeg", "webp", "svg"))
    File(root, path).takeIf { file ->
        file.canonicalFile == file && file.isFile && file.length() in 1..PLUGIN_ICON_LIMIT.toLong()
    }
} catch (_: Exception) {
    null
}

internal fun readPluginPackageIcon(file: File): ByteArray {
    require(file.canonicalFile == file)
    val size = file.length()
    require(size in 1..PLUGIN_ICON_LIMIT.toLong())
    return DataInputStream(file.inputStream()).use { input -> ByteArray(size.toInt()).also { input.readFully(it) } }
}

private val dataIcon = Regex("^data:image/(?:png|jpe?g|webp|svg\\+xml);base64,", RegexOption.IGNORE_CASE)

internal fun pluginMarketIcon(value: Any?): String? {
    val source = value as? String ?: return null
    return when {
        source.length <= 4096 && source.startsWith("https://") &&
            runCatching { PluginMarketCatalog.https(source) }.isSuccess -> source
        source.length <= PLUGIN_ICON_LIMIT * 4 / 3 + 64 && dataIcon.containsMatchIn(source) -> source
        else -> null
    }
}

internal suspend fun readPluginMarketIcon(source: String): ByteArray {
    require(pluginMarketIcon(source) != null)
    return if (source.startsWith("https://")) PluginPackages.fetchIcon(source)
    else Base64.getDecoder().decode(source.substringAfter(',')).also { require(it.size <= PLUGIN_ICON_LIMIT) }
}
