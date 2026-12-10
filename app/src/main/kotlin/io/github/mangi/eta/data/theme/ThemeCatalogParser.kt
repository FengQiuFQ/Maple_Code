/*
 * 主题目录解析。FinaSU 目录（JSON 数组）的字段与 folk.mysqil.com 地址改写规则参考
 * LyraVoid/FinaSU（https://github.com/LyraVoid/FinaSU，GPL-3.0）；SukiSU 目录（catalog.json schema 1）
 * 的字段、相对路径与过滤规则参考 SukiSU-Nova/SukiSU-Nova（https://github.com/SukiSU-Nova/SukiSU-Nova，GPL-3.0）。
 */
package io.github.mangi.eta.data.theme

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object ThemeCatalogParser {
    private val r18Tags = setOf("r18", "r-18", "18+", "nsfw", "adult", "成人", "成人向", "限制级")
    private val sha256Pattern = Regex("[0-9a-fA-F]{64}")

    /** 按内容识别目录格式；无法识别时抛 CATALOG_INVALID。 */
    fun detectDialect(text: String): ThemeCatalogDialect {
        val element = parse(text)
        return when {
            element is JsonArray -> ThemeCatalogDialect.FINASU
            element is JsonObject && "schema" in element && element["themes"] is JsonArray -> ThemeCatalogDialect.SUKISU
            else -> throw ThemeStoreException(ThemeFailureReason.CATALOG_INVALID, "Unrecognized catalog structure")
        }
    }

    /**
     * 解析目录。[catalogUrl] 为实际提供目录的地址，用于解析相对路径；
     * [mirrorBases] 为 SukiSU 内置镜像的站点根（按顺序），同一路径在其它镜像上作为备用下载地址。
     */
    fun parse(
        text: String,
        dialect: ThemeCatalogDialect,
        sourceId: String,
        catalogUrl: String,
        mirrorBases: List<String> = emptyList(),
    ): List<StoreTheme> {
        val base = catalogUrl.toHttpUrlOrNull()
            ?: throw ThemeStoreException(ThemeFailureReason.CATALOG_INVALID, "Invalid catalog URL")
        val element = parse(text)
        return when (dialect) {
            ThemeCatalogDialect.FINASU -> parseFinasu(element, sourceId, base)
            ThemeCatalogDialect.SUKISU -> parseSukisu(element, sourceId, base, mirrorBases)
        }
    }

    private fun parse(text: String): JsonElement = try {
        ThemeJson.parseToJsonElement(text.removePrefix("\uFEFF"))
    } catch (error: Exception) {
        throw ThemeStoreException(ThemeFailureReason.CATALOG_INVALID, error.detailText(), error)
    }

    // ---- FinaSU ----

    private fun parseFinasu(element: JsonElement, sourceId: String, base: HttpUrl): List<StoreTheme> {
        val array = element as? JsonArray
            ?: throw ThemeStoreException(ThemeFailureReason.CATALOG_INVALID, "FinaSU catalog is not an array")
        val themes = array.mapNotNull { item ->
            runCatching { finasuEntry(item as? JsonObject ?: return@mapNotNull null, sourceId, base) }.getOrNull()
        }
        if (array.isNotEmpty() && themes.isEmpty()) {
            throw ThemeStoreException(ThemeFailureReason.CATALOG_INVALID, "No usable entries")
        }
        return themes.distinctBy { it.key }
    }

    private fun finasuEntry(item: JsonObject, sourceId: String, base: HttpUrl): StoreTheme? {
        val id = item.idString("id") ?: return null
        val name = item.string("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        fun url(value: String?): String? {
            val trimmed = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val resolved = base.resolve(trimmed) ?: return null
            val normalized = rewriteFinasuHttp(resolved)
            return normalized.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }?.toString()
        }
        val mirrors = item.array("download_mirrors")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val downloads = (listOf(item.string("download_url")) + mirrors).mapNotNull(::url).distinct()
        if (downloads.isEmpty()) return null
        val version = item.idString("version").orEmpty()
        val sha = item.string("download_sha256")?.trim()?.takeIf { it.matches(sha256Pattern) }?.lowercase()
        val type = when (item.string("type")?.trim()?.lowercase()) {
            "tablet", "pad" -> ThemeDeviceType.TABLET
            else -> ThemeDeviceType.PHONE
        }
        return StoreTheme(
            key = storeKey(sourceId, id, version, sha),
            sourceId = sourceId,
            id = id,
            name = name,
            author = item.string("author")?.trim().orEmpty(),
            version = version,
            description = item.string("description")?.trim().orEmpty(),
            deviceType = type,
            previewUrl = url(item.string("preview_url")),
            downloadUrls = downloads,
            sha256 = sha,
            origin = item.string("source")?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    /** FinaSU 目录里 folk.mysqil.com 的 http 地址改写为 https；其它主机原样保留。 */
    fun rewriteFinasuHttp(url: HttpUrl): HttpUrl {
        if (url.scheme != "http") return url
        val host = url.host.lowercase()
        if (host != FINASU_HOST && !host.endsWith(".$FINASU_HOST")) return url
        return url.newBuilder().scheme("https").port(if (url.port == 80) 443 else url.port).build()
    }

    // ---- SukiSU ----

    private fun parseSukisu(element: JsonElement, sourceId: String, base: HttpUrl, mirrorBases: List<String>): List<StoreTheme> {
        val root = element as? JsonObject
            ?: throw ThemeStoreException(ThemeFailureReason.CATALOG_INVALID, "SukiSU catalog is not an object")
        val schema = root.long("schema")
            ?: throw ThemeStoreException(ThemeFailureReason.CATALOG_INVALID, "Missing catalog schema")
        if (schema != 1L) throw ThemeStoreException(ThemeFailureReason.CATALOG_INVALID, "Catalog schema $schema")
        if (root.bool("maintenance") == true) {
            throw ThemeStoreException(ThemeFailureReason.MAINTENANCE, root.string("message")?.take(200))
        }
        val array = root.array("themes")
            ?: throw ThemeStoreException(ThemeFailureReason.CATALOG_INVALID, "Missing themes")
        val mirrors = mirrorBases.mapNotNull { it.toHttpUrlOrNull() }
        return array.mapNotNull { item ->
            runCatching { sukisuEntry(item as? JsonObject ?: return@mapNotNull null, sourceId, base, mirrors) }.getOrNull()
        }.distinctBy { it.key }
    }

    /** 是否属于需要排除的成人内容。 */
    fun isRestricted(item: JsonObject): Boolean {
        if (item.bool("r18") == true) return true
        val tags = item.array("tags")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() }.orEmpty()
        return tags.any { it in r18Tags }
    }

    private fun sukisuEntry(item: JsonObject, sourceId: String, base: HttpUrl, mirrors: List<HttpUrl>): StoreTheme? {
        if (isRestricted(item)) return null
        val format = item.long("formatVersion")?.toInt() ?: return null
        if (format !in SukisuThemeNormalizer.MIN_FORMAT..SukisuThemeNormalizer.MAX_FORMAT) return null
        val id = item.idString("id") ?: return null
        val name = item.string("name")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val path = item.string("path")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val primary = resolveSameOrigin(base, path) ?: return null
        val sha = item.string("sha256")?.trim()?.takeIf { it.matches(sha256Pattern) }?.lowercase() ?: return null
        val version = item.idString("version").orEmpty()
        val alternates = if (mirrors.any { sameOrigin(it, base) }) {
            mirrors.filterNot { sameOrigin(it, base) }.mapNotNull { mirror -> resolveSameOrigin(mirror, path) }
        } else {
            emptyList()
        }
        val tags = item.array("tags")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        return StoreTheme(
            key = storeKey(sourceId, id, version, sha),
            sourceId = sourceId,
            id = id,
            name = name,
            author = item.string("author")?.trim().orEmpty(),
            version = version,
            description = item.string("description")?.trim().orEmpty(),
            deviceType = ThemeDeviceType.PHONE,
            tags = tags,
            adaptive = item.bool("adaptive") == true,
            dynamic = item.bool("dynamic") == true,
            previewUrl = item.string("previewPath")?.let { resolveSameOrigin(base, it) },
            screenshotUrls = item.array("screenshotPaths")
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let { value -> resolveSameOrigin(base, value) } }
                .orEmpty(),
            downloadUrls = (listOf(primary) + alternates).distinct(),
            sha256 = sha,
            sizeBytes = item.long("size")?.takeIf { it > 0 },
            downloads = item.long("downloads")?.takeIf { it >= 0 },
            updatedAt = item.string("updatedAt")?.trim()?.takeIf { it.isNotEmpty() },
            license = item.string("license")?.trim()?.takeIf { it.isNotEmpty() },
            changelog = item.string("changelog")?.trim()?.takeIf { it.isNotEmpty() },
            formatVersion = format,
        )
    }

    /** 站点相对路径解析为绝对地址；只接受与目录同协议、同主机、同端口的 HTTPS 地址。 */
    fun resolveSameOrigin(base: HttpUrl, path: String): String? {
        val trimmed = path.trim().takeIf { it.isNotEmpty() } ?: return null
        val resolved = base.resolve(trimmed) ?: return null
        if (!resolved.isHttps || !sameOrigin(resolved, base)) return null
        if (resolved.username.isNotEmpty() || resolved.password.isNotEmpty() || resolved.fragment != null) return null
        return resolved.toString()
    }

    fun sameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.scheme == b.scheme && a.host.equals(b.host, ignoreCase = true) && a.port == b.port

    /** [StoreTheme.key]：来源 + 主题 id + 版本 + 校验值的短摘要。 */
    fun storeKey(sourceId: String, id: String, version: String, sha256: String?): String =
        ThemeHash.short("$sourceId\n$id\n$version\n${sha256.orEmpty()}")

    const val FINASU_HOST = "folk.mysqil.com"
}
