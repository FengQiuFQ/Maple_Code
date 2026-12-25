package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.R
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal data class PluginMarketFile(val text: String?, val etag: String? = null)
internal data class PluginMarketResult(val offers: List<PluginOffer>, val warning: String? = null)
internal class PluginMarketFileMissing(message: String) : IOException(message)
internal data class PluginCommunityMarketSource(val source: String, val label: Int, val indexes: List<String>)

internal object PluginMarketCatalog {
    val bases = listOf("https://dl.chimneys.ai/market/", "https://go.chimneys.ai/market/")
    val communitySources = listOf(
        PluginCommunityMarketSource("https://dsh-market-pro.com/", R.string.maple_plugin_source_pro, listOf(
            "https://dsh-market-pro.com/index.json",
            "https://fastly.jsdelivr.net/gh/bruc3van/awesome-dsh-plugin-pro@main/data/dsh-market-index.json",
            "https://cdn.jsdelivr.net/gh/bruc3van/awesome-dsh-plugin-pro@main/data/dsh-market-index.json",
            "https://bruc3van.com/dsh-plugins/index.json",
        )),
        PluginCommunityMarketSource("https://api.dshfind.com/market/", R.string.maple_plugin_source_find,
            listOf("https://api.dshfind.com/market/dsh-index.json")),
    )

    fun communitySource(source: String): PluginCommunityMarketSource? = communitySources.firstOrNull { it.source == source }
    fun isCommunitySource(source: String): Boolean = communitySource(source) != null
    fun isBuiltinSource(source: String): Boolean = source.isEmpty() || isCommunitySource(source)

    fun normalizeSource(input: String): String {
        val value = input.trim()
        if (value.isEmpty()) return ""
        val uri = runCatching { URI(value).normalize() }.getOrNull()
        if (uri == null || !uri.scheme.equals("https", true) || uri.host.isNullOrEmpty() ||
            uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null || uri.port !in -1..65535 ||
            uri.path.orEmpty().split('/').any { it == "." || it == ".." }) {
            invalidSource()
        }
        var path = uri.rawPath.orEmpty()
        if (path.isEmpty()) path = "/"
        val port = if (uri.port == -1 || uri.port == 443) "" else ":${uri.port}"
        val origin = "https://${uri.host.lowercase(Locale.ROOT)}$port"
        val url = origin + path
        communitySources.firstOrNull { url in it.indexes }?.let { return it.source }
        if (path.substringAfterLast('/') in setOf("index.json", "dsh-go.json")) path = path.substringBeforeLast('/') + "/"
        if (!path.endsWith('/')) path += "/"
        val directory = origin + path
        return if (directory in bases) "" else directory
    }

    fun parse(indexText: String, sidecarText: String, locale: Locale = Locale.getDefault()): List<PluginOffer> =
        parseDocuments(indexText, sidecarText, locale)

    /** A custom single-file index pins its digest on versions[0].integrity. */
    fun parseSingle(indexText: String, locale: Locale = Locale.getDefault()): List<PluginOffer> =
        parseDocuments(indexText, null, locale)

    /** Community indexes pin an npm version or a Git revision, never a branch. */
    fun parseCommunity(indexText: String, source: String, locale: Locale = Locale.getDefault()): List<PluginOffer> {
        if (!isCommunitySource(source)) invalid("community source")
        try {
            val index = JSONObject(indexText)
            if (index.optInt("format") != 1) invalid("format")
            val entries = index.getJSONArray("plugins")
            if (entries.length() > 50_000) invalid("plugins")
            val names = mutableSetOf<String>()
            return (0 until entries.length()).mapNotNull { position ->
                val entry = entries.optJSONObject(position) ?: return@mapNotNull null
                val name = entry.optString("name")
                if (!PluginPackageRules.validName(name) || name in names) return@mapNotNull null
                val versions = entry.optJSONArray("versions") ?: return@mapNotNull null
                val candidates = (0 until versions.length()).mapNotNull { versionIndex ->
                    val version = versions.optJSONObject(versionIndex) ?: return@mapNotNull null
                    if (!PluginSemver.valid(version.optString("version"))) return@mapNotNull null
                    val origin = version.optJSONObject("source") ?: return@mapNotNull null
                    when (origin.optString("type")) {
                        "npm" -> {
                            val registry = runCatching { https(origin.optString("registry", "https://registry.npmjs.org/")) }.getOrNull()
                            val digest = version.optString("integrity")
                            if (registry == null || registry.rawQuery != null || (digest.isNotEmpty() && !PluginPackageArchive.validIntegrity(digest))) null else version
                        }
                        "git" -> {
                            val url = runCatching { https(origin.optString("url")) }.getOrNull()
                            val digest = version.optString("integrity")
                            if (url == null || !Regex("[a-fA-F0-9]{40}").matches(origin.optString("commit")) ||
                                (digest.isNotEmpty() && !PluginPackageArchive.validIntegrity(digest))) null else version
                        }
                        else -> null
                    }
                }
                val version = candidates.maxWithOrNull { first, second ->
                    PluginSemver.compare(first.getString("version"), second.getString("version")) ?: 0
                } ?: return@mapNotNull null
                val origin = version.getJSONObject("source")
                val npm = origin.getString("type") == "npm"
                val git = if (npm) null else PluginGitSource.from(origin)
                val pinned = version.getString("version")
                val registry = origin.optString("registry", "https://registry.npmjs.org/").trimEnd('/') + "/"
                names += name
                PluginOffer(
                    name = name,
                    version = pinned,
                    title = localized(entry.opt("title"), locale).ifEmpty { name },
                    description = localized(entry.opt("description"), locale),
                    category = entry.optJSONObject("metadata")?.optString("category").orEmpty(),
                    integrity = version.optString("integrity"),
                    url = if (npm) registry + name + "/-/" + name.substringAfterLast('/') + "-" + pinned + ".tgz" else git?.archiveUrl.orEmpty(),
                    homepage = entry.optString("homepage").ifEmpty { entry.optJSONObject("repository")?.optString("url").orEmpty() },
                    compatible = npm || git != null,
                    reason = if (npm || git != null) null else packageText(R.string.maple_plugin_source_git, "Git installation needs a public GitHub repository, a full commit ID and a valid package path."),
                    marketSource = source,
                    icon = pluginMarketIcon(entry.opt("icon")),
                    git = git,
                )
            }
        } catch (error: IOException) {
            throw error
        } catch (error: Exception) {
            invalid(error.message.orEmpty())
        }
    }

    fun validateInstallOffer(offer: PluginOffer) {
        if (!offer.compatible) throw IOException(offer.reason ?: packageText(R.string.maple_plugin_packages_unavailable, "This package version is unavailable for installation."))
        val registryDigest = isCommunitySource(offer.marketSource) && offer.integrity.isEmpty()
        if (!PluginPackageRules.validName(offer.name) || !PluginSemver.valid(offer.version) ||
            (!registryDigest && !PluginPackageArchive.validIntegrity(offer.integrity))) invalid(offer.name)
        https(offer.url)
        offer.git?.let {
            if (!isCommunitySource(offer.marketSource) || !it.isValid() || offer.url != it.archiveUrl) invalid("Git source")
            return
        }
        val suffix = "/-/" + offer.name.substringAfterLast('/') + "-" + offer.version + ".tgz"
        if (!offer.url.endsWith(suffix)) invalid("package URL")
    }

    /** Returns the SHA-512 that must be verified against the downloaded archive. */
    fun registryIntegrity(offer: PluginOffer, metadata: JSONObject): String {
        validateInstallOffer(offer)
        val dist = metadata.optJSONObject("dist")
        val integrity = dist?.optString("integrity").orEmpty()
        if (metadata.optString("name") != offer.name || metadata.optString("version") != offer.version ||
            (offer.integrity.isNotEmpty() && integrity != offer.integrity)) {
            packageFailure(R.string.maple_plugin_packages_registry_mismatch, "The registry metadata for %1\$s@%2\$s differs from the pinned market version or digest.", offer.name, offer.version)
        }
        if (!PluginPackageArchive.validIntegrity(integrity)) {
            packageFailure(R.string.maple_plugin_packages_registry_invalid, "The package registry response is invalid: %1\$s", "dist.integrity")
        }
        https(dist!!.optString("tarball"))
        return integrity
    }

    private fun parseDocuments(indexText: String, sidecarText: String?, locale: Locale): List<PluginOffer> {
        try {
            val index = JSONObject(indexText)
            val sidecar = sidecarText?.let(::JSONObject)
            if (index.optInt("format") != 1 || (sidecar != null && sidecar.optInt("schema") != 1)) invalid("format/schema")
            val entries = index.getJSONArray("plugins")
            val listings = sidecar?.getJSONObject("plugins")
            if (entries.length() > 10_000) invalid("plugins")
            val names = mutableSetOf<String>()
            return (0 until entries.length()).map { i ->
                val entry = entries.getJSONObject(i)
                val name = entry.getString("name")
                if (!PluginPackageRules.validName(name) || !names.add(name)) invalid(name)
                val versions = entry.getJSONArray("versions")
                if (versions.length() != 1) invalid("$name versions")
                val version = versions.getJSONObject(0)
                val pinned = version.getString("version")
                val listing = if (listings == null) entry else listings.optJSONObject(name) ?: inconsistent(name)
                if (!PluginSemver.valid(pinned)) invalid("$name version")
                if (listings != null && listing.optString("version") != pinned) inconsistent(name)
                val integrity = if (listings == null) version.optString("integrity") else listing.optString("integrity")
                if (!PluginPackageArchive.validIntegrity(integrity)) {
                    if (listings == null) invalid("$name integrity") else inconsistent(name)
                }
                val source = version.getJSONObject("source")
                if (source.optString("type") != "npm") invalid("$name source")
                val registryUri = https(source.optString("registry", "https://registry.npmjs.org/"))
                if (registryUri.rawQuery != null) invalid("$name registry")
                val registry = registryUri.toString().trimEnd('/') + "/"
                val dshGo = PluginPackageRules.objectField(listing, "dshGo")
                val minApp = dshGo?.opt("minApp")
                if (minApp != null && (minApp !is String || !PluginSemver.valid(minApp))) invalid("$name minApp")
                val blocked = if (listing.has("blockedVersions")) PluginPackageRules.strings(listing, "blockedVersions") else emptyList()
                val reason = when {
                    pinned in blocked -> packageText(R.string.maple_plugin_packages_withdrawn, "Version %1\$s has been withdrawn from installation.", pinned)
                    minApp is String && (PluginSemver.compare(PluginPackageRules.APP_PROTOCOL_VERSION, minApp) ?: -1) < 0 ->
                        packageText(R.string.maple_plugin_packages_app_version, "This package requires plugin protocol app version %1\$s; the bridge supports %2\$s.", minApp, PluginPackageRules.APP_PROTOCOL_VERSION)
                    else -> null
                }
                PluginOffer(
                    name = name,
                    version = pinned,
                    title = localized(listing.opt("title"), locale).ifEmpty { localized(entry.opt("title"), locale) }.ifEmpty { name },
                    description = localized(listing.opt("summary"), locale).ifEmpty { localized(entry.opt("description"), locale) },
                    category = entry.optJSONObject("metadata")?.optString("category").orEmpty(),
                    integrity = integrity,
                    url = registry + name + "/-/" + name.substringAfterLast('/') + "-" + pinned + ".tgz",
                    features = if (dshGo?.has("features") == true) PluginPackageRules.strings(dshGo, "features") else emptyList(),
                    homepage = entry.optString("homepage"),
                    icon = pluginMarketIcon(listing.opt("icon")) ?: pluginMarketIcon(entry.opt("icon")),
                    compatible = reason == null,
                    reason = reason,
                )
            }
        } catch (error: IOException) {
            throw error
        } catch (error: Exception) {
            packageFailure(R.string.maple_plugin_packages_market_invalid, "The plugin market response is invalid: %1\$s", error.message.orEmpty())
        }
    }

    fun https(value: String): URI {
        val uri = runCatching { URI(value) }.getOrNull()
        if (uri == null || uri.scheme != "https" || uri.host.isNullOrEmpty() || uri.rawUserInfo != null || uri.rawFragment != null) {
            packageFailure(R.string.maple_plugin_packages_url, "The package source must be an HTTPS URL without embedded credentials.")
        }
        return uri
    }

    private fun localized(value: Any?, locale: Locale): String {
        if (value is String) return value
        val obj = value as? JSONObject ?: return ""
        val keys = if (locale.language == "zh") {
            if (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) listOf("zh-Hant", "zh-TW", "zh", "en")
            else listOf("zh-Hans", "zh-CN", "zh", "en")
        } else listOf(locale.toLanguageTag(), locale.language, "en", "zh")
        return keys.firstNotNullOfOrNull { key -> (obj.opt(key) as? String)?.takeIf(String::isNotBlank) }.orEmpty()
    }

    private fun invalid(field: String): Nothing =
        packageFailure(R.string.maple_plugin_packages_market_invalid, "The plugin market response is invalid: %1\$s", field)

    private fun invalidSource(): Nothing =
        packageFailure(R.string.maple_plugin_packages_market_source_url, "Enter an HTTPS market directory, index.json, or dsh-go.json URL without credentials, a query, or a fragment.")

    private fun inconsistent(name: String): Nothing =
        packageFailure(R.string.maple_plugin_packages_market_pair, "The market index and integrity listing disagree for %1\$s. Refresh the market and retry.", name)
}

/** Each source's validated documents and validators are replaced as one cache record. */
internal class PluginMarketCache(
    private val directory: File?,
    private val fetch: suspend (String, String?) -> PluginMarketFile,
    private val now: () -> Long = System::currentTimeMillis,
    private val source: String = "",
) {
    private val mutex = Mutex()
    private var firstRead = true
    private var memory: JSONObject? = null
    var warning: String? = null
        private set

    suspend fun read(locale: Locale): List<PluginOffer> = readResult(locale).offers

    suspend fun readResult(locale: Locale): PluginMarketResult = mutex.withLock {
        warning = null
        val community = PluginMarketCatalog.communitySource(source)
        val bases = community?.indexes ?: if (source.isEmpty()) PluginMarketCatalog.bases else listOf(source)
        val copy = (memory ?: load())?.takeIf { it.optString("source") == source && it.optString("base") in bases }
        val cached = copy?.let { runCatching { parse(it, locale) }.getOrNull() }
        val age = now() - (copy?.optLong("at") ?: 0)
        if (firstRead && cached != null && age in 0 until 6L * 60 * 60 * 1000) {
            firstRead = false
            return@withLock PluginMarketResult(cached)
        }
        firstRead = false
        var failure: Exception? = null
        for (base in bases) {
            try {
                val previous = copy?.takeIf { cached != null && it.optString("base") == base }
                val record = if (community != null) {
                    val file = fetch(base, previous?.optString("indexTag")?.takeIf(String::isNotEmpty))
                    val index = file.text ?: previous?.getString("index") ?: throw IOException("304 index")
                    JSONObject().put("source", source).put("base", base).put("at", now()).put("index", index)
                        .put("indexTag", file.etag)
                } else {
                    val pair = coroutineScope {
                        val index = async { fetch(base + "index.json", previous?.optString("indexTag")?.takeIf(String::isNotEmpty)) }
                        val sidecar = async {
                            try {
                                fetch(base + "dsh-go.json", previous?.optString("sidecarTag")?.takeIf(String::isNotEmpty))
                            } catch (error: PluginMarketFileMissing) {
                                if (source.isEmpty()) throw error else null
                            }
                        }
                        index.await() to sidecar.await()
                    }
                    val index = pair.first.text ?: previous?.getString("index") ?: throw IOException("304 index")
                    val sidecar = pair.second?.let { it.text ?: previous?.getString("sidecar") ?: throw IOException("304 sidecar") }
                    JSONObject().put("source", source).put("base", base).put("at", now()).put("index", index).put("sidecar", sidecar)
                        .put("indexTag", pair.first.etag).put("sidecarTag", pair.second?.etag)
                }
                val offers = parse(record, locale)
                memory = record
                try {
                    save(record)
                } catch (error: IOException) {
                    warning = packageText(R.string.maple_plugin_packages_cache_write, "The market loaded, but its cache could not be saved: %1\$s", error.message.orEmpty())
                }
                return@withLock PluginMarketResult(offers, warning)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                failure = error
            }
        }
        if (cached != null) {
            warning = packageText(R.string.maple_plugin_packages_cached, "Showing the saved market. Refresh failed: %1\$s", failure?.message.orEmpty())
            return@withLock PluginMarketResult(cached, warning)
        }
        throw failure ?: IOException(packageText(R.string.maple_plugin_packages_market_unavailable, "The plugin market is unavailable."))
    }

    private fun parse(record: JSONObject, locale: Locale): List<PluginOffer> {
        val index = record.getString("index")
        val sidecar = record.opt("sidecar") as? String
        val offers = if (PluginMarketCatalog.isCommunitySource(source)) PluginMarketCatalog.parseCommunity(index, source, locale)
        else if (sidecar != null) PluginMarketCatalog.parse(index, sidecar, locale)
        else if (source.isNotEmpty()) PluginMarketCatalog.parseSingle(index, locale)
        else throw IOException(packageText(R.string.maple_plugin_packages_market_invalid, "The plugin market response is invalid: %1\$s", "sidecar"))
        return offers.map { it.copy(marketSource = source) }
    }

    private fun load(): JSONObject? = runCatching {
        val file = directory?.let { File(it, "official.json") } ?: return null
        if (file.length() > 20L * 1024 * 1024) return null
        JSONObject(file.readText()).also { memory = it }
    }.getOrNull()

    private fun save(record: JSONObject) {
        val dir = directory ?: return
        Files.createDirectories(dir.toPath())
        val pending = File(dir, "official.pending")
        pending.writeText(record.toString())
        val target = File(dir, "official.json").toPath()
        try {
            Files.move(pending.toPath(), target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(pending.toPath(), target, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
