package io.github.mangi.eta.agent.plugin

import android.content.Context
import android.net.Uri
import io.github.mangi.eta.R
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject

internal data class PluginOffer(
    val name: String,
    val version: String,
    val title: String,
    val description: String,
    val category: String,
    val integrity: String,
    val url: String,
    val features: List<String> = emptyList(),
    val homepage: String = "",
    val compatible: Boolean = true,
    val reason: String? = null,
    val marketSource: String = "",
    val icon: String? = null,
    val git: PluginGitSource? = null,
)

internal object PluginPackages {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build()
    @Volatile private var application: Context? = null
    private val markets = ConcurrentHashMap<String, PluginMarketCache>()

    fun initialize(context: Context) {
        val app = context.applicationContext ?: context
        synchronized(this) {
            if (application == null) {
                application = app
                markets.clear()
            }
        }
    }

    suspend fun market(source: String): PluginMarketResult = withContext(Dispatchers.IO) {
        val locale = application?.resources?.configuration?.locales?.get(0) ?: Locale.getDefault()
        val normalized = PluginMarketCatalog.normalizeSource(source)
        val cache = markets.getOrPut(normalized) {
            val key = if (normalized.isEmpty()) "official" else MessageDigest.getInstance("SHA-256")
                .digest(normalized.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
            val limit = if (PluginMarketCatalog.isCommunitySource(normalized)) 16L * 1024 * 1024 else 8L * 1024 * 1024
            PluginMarketCache(application?.let { File(it.cacheDir, "plugin-market/$key") },
                { url, etag -> fetchMarketFile(url, etag, limit) }, source = normalized)
        }
        cache.readResult(locale)
    }

    fun compatibilityIssues(manifest: JSONObject): List<String> = PluginPackageRules.compatibilityIssues(manifest)

    /** A pasted URL has the same ownership as a local import, never an official market identity. */
    fun archiveUrl(input: String): Pair<String, String> {
        val url = input.substringBefore('#')
        val uri = PluginMarketCatalog.https(url)
        val digest = input.substringAfter('#', "")
        if (uri.rawQuery != null || uri.port !in -1..65535 || uri.port == 0 ||
            !(uri.path.endsWith(".tgz", true) || uri.path.endsWith(".tar.gz", true)) ||
            ('#' in input && !PluginPackageArchive.validIntegrity(digest))
        ) packageFailure(R.string.maple_plugin_archive_url_invalid, "Enter a direct HTTPS .tgz or .tar.gz link, optionally followed by #sha512-…")
        return url to digest
    }

    suspend fun stage(
        context: Context,
        offer: PluginOffer?,
        uri: Uri?,
        dir: File,
        progress: (String, Float?) -> Unit,
    ): JSONObject = withContext(Dispatchers.IO) {
        if ((offer == null) == (uri == null)) {
            packageFailure(R.string.maple_plugin_packages_source, "Choose one market package or one local .tgz archive.")
        }
        if (Files.isSymbolicLink(dir.toPath()) || (dir.exists() && (!dir.isDirectory || dir.list()?.isNotEmpty() != false))) {
            packageFailure(R.string.maple_plugin_packages_destination, "The package staging directory is invalid or is not empty.")
        }
        Files.createDirectories(dir.toPath())
        val archive = File(dir, PluginPackageArchive.ORIGINAL_ARCHIVE)
        val digest = if (offer != null || uri?.scheme == "https") {
            if (offer != null) PluginMarketCatalog.validateInstallOffer(offer)
            val (tarball, integrity) = if (offer == null) archiveUrl(uri.toString())
            else if (offer.git != null) offer.url to offer.integrity else {
                progress(packageText(R.string.maple_plugin_packages_checking_registry, "Checking the pinned registry version"), null)
                val suffix = "/-/" + offer.name.substringAfterLast('/') + "-" + offer.version + ".tgz"
                val metadataUrl = offer.url.removeSuffix(suffix) + "/" + offer.version
                val metadata = try {
                    JSONObject(response(metadataUrl) { readText(it, 2L * 1024 * 1024) })
                } catch (error: org.json.JSONException) {
                    packageFailure(R.string.maple_plugin_packages_registry_invalid, "The package registry response is invalid: %1\$s", error.message.orEmpty())
                }
                val expected = PluginMarketCatalog.registryIntegrity(offer, metadata)
                metadata.getJSONObject("dist").optString("tarball") to expected
            }
            progress(packageText(R.string.maple_plugin_packages_downloading, "Downloading package"), 0f)
            response(tarball) { reply ->
                var lastBytes = 0L
                var lastPercent = -1
                val length = reply.body.contentLength()
                reply.body.byteStream().use { input ->
                    PluginPackageArchive.copy(input, archive, length) { bytes, total ->
                        val percent = if (total > 0) (bytes * 100 / total).toInt() else -1
                        if ((percent >= 0 && percent != lastPercent) || bytes - lastBytes >= 256 * 1024) {
                            progress(packageText(R.string.maple_plugin_packages_download_bytes, "Downloading package (%1\$d KiB)", bytes / 1024), if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else null)
                            lastBytes = bytes
                            lastPercent = percent
                        }
                    }
                }
            }.also { actual ->
                if (integrity.isNotEmpty()) {
                    progress(packageText(R.string.maple_plugin_packages_verifying, "Verifying package SHA-512"), null)
                    PluginPackageArchive.verifyIntegrity(integrity, actual)
                }
            }
        } else {
            progress(packageText(R.string.maple_plugin_packages_reading, "Reading local package archive"), null)
            val input = context.contentResolver.openInputStream(uri!!)
                ?: packageFailure(R.string.maple_plugin_packages_open, "The selected package archive could not be opened.")
            var lastBytes = 0L
            input.use {
                PluginPackageArchive.copy(it, archive) { bytes, _ ->
                    if (bytes - lastBytes >= 256 * 1024) {
                        progress(packageText(R.string.maple_plugin_packages_read_bytes, "Reading package archive (%1\$d KiB)", bytes / 1024), null)
                        lastBytes = bytes
                    }
                }
            }
        }
        progress(packageText(R.string.maple_plugin_packages_digest, "Package digest: %1\$s", digest), null)
        progress(packageText(R.string.maple_plugin_packages_extracting, "Checking and extracting package files"), null)
        var lastExpanded = 0L
        val onExtract: (Long) -> Unit = { bytes ->
            if (bytes - lastExpanded >= 1024 * 1024) {
                progress(packageText(R.string.maple_plugin_packages_extract_bytes, "Extracting package (%1\$d KiB)", bytes / 1024), null)
                lastExpanded = bytes
            }
        }
        val manifest = offer?.git?.extract(archive, dir, onExtract) ?: PluginPackageArchive.extract(archive, dir, onExtract)
        if (offer != null && (manifest.optString("name") != offer.name || manifest.optString("version") != offer.version)) {
            packageFailure(R.string.maple_plugin_packages_manifest_mismatch, "The archive package name or version differs from %1\$s@%2\$s.", offer.name, offer.version)
        }
        compatibilityIssues(manifest).forEach { progress(it, null) }
        progress(packageText(R.string.maple_plugin_packages_staged, "Package files validated"), 1f)
        manifest
    }

    suspend fun fetchDependency(name: String, version: String, destination: File): String {
        val filename = name.substringAfterLast('/') + "-" + version + ".tgz"
        return response("https://registry.npmjs.org/$name/-/$filename") { reply ->
            reply.body.byteStream().use { PluginPackageArchive.copy(it, destination, reply.body.contentLength()) }
        }
    }

    suspend fun fetchIcon(url: String): ByteArray = response(url, accept = "image/png, image/jpeg, image/webp, image/svg+xml") { reply ->
        val body = reply.body
        require(body.contentLength() <= PLUGIN_ICON_LIMIT && !body.source().request(PLUGIN_ICON_LIMIT + 1L))
        body.source().readByteArray()
    }

    private suspend fun fetchMarketFile(url: String, etag: String?, limit: Long): PluginMarketFile = response(url, etag) { reply ->
        if (reply.code == 304) PluginMarketFile(null, etag)
        else PluginMarketFile(readText(reply, limit), reply.header("ETag"))
    }

    private suspend fun readText(reply: Response, limit: Long): String {
        if (reply.body.contentLength() > limit) responseTooLarge(limit)
        val output = ByteArrayOutputStream()
        reply.body.byteStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                coroutineContext.ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                if (output.size().toLong() + read > limit) responseTooLarge(limit)
                output.write(buffer, 0, read)
            }
        }
        return output.toString(Charsets.UTF_8)
    }

    private fun responseTooLarge(limit: Long): Nothing =
        packageFailure(R.string.maple_plugin_packages_response_size, "The package server response exceeds %1\$d MiB.", limit / 1024 / 1024)

    private suspend fun <T> response(
        url: String,
        etag: String? = null,
        accept: String = "application/json, application/octet-stream",
        consume: suspend (Response) -> T,
    ): T = coroutineScope {
        PluginMarketCatalog.https(url)
        val request = Request.Builder().url(url).header("Accept", accept)
        if (!etag.isNullOrEmpty()) request.header("If-None-Match", etag)
        val call = client.newCall(request.build())
        val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            call.execute().use { reply ->
                if (!reply.isSuccessful && !(reply.code == 304 && !etag.isNullOrEmpty())) {
                    val reason = when (reply.code) {
                        401, 403 -> packageText(R.string.maple_plugin_packages_http_denied, "The package server denied access to this file.")
                        404 -> packageText(R.string.maple_plugin_packages_http_missing, "The requested package or market file was not found.")
                        408, 504 -> packageText(R.string.maple_plugin_packages_http_timeout, "The package server timed out. Retry the request.")
                        429 -> packageText(R.string.maple_plugin_packages_http_busy, "The package server is receiving too many requests. Retry later.")
                        in 500..599 -> packageText(R.string.maple_plugin_packages_http_server, "The package server could not complete the request: %1\$s", reply.message)
                        else -> packageText(R.string.maple_plugin_packages_http, "The package request failed: %1\$s", reply.message)
                    }
                    if (reply.code == 404) throw PluginMarketFileMissing(reason)
                    throw IOException(reason)
                }
                consume(reply)
            }
        } finally {
            cancellation.cancel()
        }
    }
}
