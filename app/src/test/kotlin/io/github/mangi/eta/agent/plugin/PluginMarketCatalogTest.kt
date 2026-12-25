package io.github.mangi.eta.agent.plugin

import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginMarketCatalogTest {
    @get:Rule val temporary = TemporaryFolder()
    private val integrity = "sha512-" + Base64.getEncoder().encodeToString(ByteArray(64))

    @Test
    fun directArchiveLinksKeepOptionalDigestOffTheRequest() {
        val url = "https://plugins.example/fixture.tgz"
        assertEquals(url to integrity, PluginPackages.archiveUrl("$url#$integrity"))
        assertEquals(url to "", PluginPackages.archiveUrl(url))
        for (invalid in listOf("http://plugins.example/pkg.tgz", "https://user@plugins.example/pkg.tgz",
            "$url?token=private", "$url#sha512-wrong", "https://plugins.example/file.js")) {
            assertThrows(IOException::class.java) { PluginPackages.archiveUrl(invalid) }
        }
    }

    @Test
    fun mergesOnlyMatchingPinnedNpmVersionsAndLocalizedMetadata() {
        val (index, sidecar) = documents()
        val offer = PluginMarketCatalog.parse(index, sidecar, Locale.SIMPLIFIED_CHINESE).single()
        assertEquals("测试插件", offer.title)
        assertEquals("1.2.3", offer.version)
        assertEquals(integrity, offer.integrity)
        assertEquals("https://registry.npmjs.org/@test/plugin/-/plugin-1.2.3.tgz", offer.url)
        assertEquals(listOf("panels"), offer.features)
        assertTrue(offer.compatible)
        val mismatched = JSONObject(sidecar).apply { getJSONObject("plugins").getJSONObject("@test/plugin").put("version", "1.2.4") }
        assertThrows(IOException::class.java) { PluginMarketCatalog.parse(index, mismatched.toString()) }
        val unsigned = JSONObject(sidecar).apply { getJSONObject("plugins").getJSONObject("@test/plugin").remove("integrity") }
        assertThrows(IOException::class.java) { PluginMarketCatalog.parse(index, unsigned.toString()) }
    }

    @Test
    fun iconsAcceptImageDataOrHttpsWithoutInterpretingPackagePathsAsUrls() {
        val (index, sidecar) = documents()
        val list = JSONObject(sidecar)
        val listing = list.getJSONObject("plugins").getJSONObject("@test/plugin")
        for (value in listOf("http://example.org/logo.png", "file:///a", "../a", "https://user@example.org/a", "wallet", "data:text/html;base64,YQ==")) {
            listing.put("icon", value)
            assertEquals(null, PluginMarketCatalog.parse(index, list.toString()).single().icon)
        }
        val data = "data:image/webp;base64,YQ=="
        val withIcon = JSONObject(index).apply { getJSONArray("plugins").getJSONObject(0).put("icon", data) }
        assertEquals(data, PluginMarketCatalog.parse(withIcon.toString(), sidecar).single().icon)
        listing.put("icon", "https://example.org/logo.png")
        assertEquals("https://example.org/logo.png", PluginMarketCatalog.parse(withIcon.toString(), list.toString()).single().icon)
    }

    @Test
    fun withdrawnAndNewerProtocolVersionsStayVisibleWithRealReason() {
        val (index, sidecar) = documents()
        val data = JSONObject(sidecar)
        val listing = data.getJSONObject("plugins").getJSONObject("@test/plugin")
        listing.put("blockedVersions", JSONArray(listOf("1.2.3")))
        val blocked = PluginMarketCatalog.parse(index, data.toString()).single()
        assertFalse(blocked.compatible)
        assertNotNull(blocked.reason)
        listing.put("blockedVersions", JSONArray()).getJSONObject("dshGo").put("minApp", "99.0.0")
        val newer = PluginMarketCatalog.parse(index, data.toString()).single()
        assertFalse(newer.compatible)
        assertTrue(newer.reason.orEmpty().contains("99.0.0"))
    }

    @Test
    fun cachePersistsPairUsesConditionalRequestsAndPreservesLastGoodPair() = runBlocking {
        val (index, sidecar) = documents()
        val folder = temporary.newFolder()
        var mismatch = false
        var requests = 0
        val cache = PluginMarketCache(folder, { url, tag ->
            requests++
            if (mismatch) PluginMarketFile(if (url.endsWith("index.json")) index else sidecar.replace("1.2.3", "1.2.4"), "bad")
            else if (tag != null) PluginMarketFile(null, tag)
            else PluginMarketFile(if (url.endsWith("index.json")) index else sidecar, "tag")
        }, { 1000L })
        assertEquals(1, cache.read(Locale.ENGLISH).size)
        val saved = File(folder, "official.json").readText()
        cache.read(Locale.ENGLISH)
        assertEquals(4, requests)
        mismatch = true
        assertEquals(1, cache.read(Locale.ENGLISH).size)
        assertNotNull(cache.warning)
        assertEquals(saved, File(folder, "official.json").readText())
        val restarted = PluginMarketCache(folder, { _, _ -> throw IOException("offline") }, { 1001L })
        assertEquals(1, restarted.read(Locale.ENGLISH).size)
    }

    @Test
    fun failedFetchWithoutCacheReportsFailureAndInvalidSourcesAreRejected() {
        val cache = PluginMarketCache(null, { _, _ -> throw IOException("offline") })
        val error = assertThrows(IOException::class.java) { runBlocking { cache.read(Locale.ENGLISH) } }
        assertEquals("offline", error.message)
        for (url in listOf("http://host/package.tgz", "file:///tmp/package.tgz", "https://user:secret@host/file", "https://host/file#part")) {
            assertThrows(IOException::class.java) { PluginMarketCatalog.https(url) }
        }
    }

    @Test
    fun marketSourcesNormalizeDirectoriesAndBothDocumentUrls() {
        assertEquals("", PluginMarketCatalog.normalizeSource("  "))
        for (input in listOf("https://MARKET.example:443/catalog", "https://market.example/catalog/",
            " https://market.example/catalog/index.json ", "https://market.example/catalog/dsh-go.json")) {
            assertEquals("https://market.example/catalog/", PluginMarketCatalog.normalizeSource(input))
        }
        assertEquals("https://market.example/", PluginMarketCatalog.normalizeSource("https://market.example"))
        assertEquals("https://market.example/catalog/", PluginMarketCatalog.normalizeSource("https://market.example/old/../catalog/index.json"))
        assertEquals("https://market.example:8443/catalog/", PluginMarketCatalog.normalizeSource("HTTPS://MARKET.example:8443/catalog/index.json"))
        for (input in listOf("http://market.example/", "file:///market/", "https://user:secret@market.example/",
            "https://market.example/?token=secret", "https://market.example/#fragment", "https://market.example:70000/",
            "https://market.example/../", "https://market.example/%2e%2e/")) {
            val error = assertThrows(IOException::class.java) { PluginMarketCatalog.normalizeSource(input) }
            assertTrue(error.message.orEmpty().contains("HTTPS"))
        }
    }

    @Test
    fun singleFileCatalogRequiresAnExactNpmVersionAndItsSha512Digest() {
        val (index, _) = documents()
        val data = JSONObject(index)
        val version = data.getJSONArray("plugins").getJSONObject(0).getJSONArray("versions").getJSONObject(0)
        assertThrows(IOException::class.java) { PluginMarketCatalog.parseSingle(data.toString()) }
        version.put("integrity", integrity)
        assertEquals(integrity, PluginMarketCatalog.parseSingle(data.toString()).single().integrity)
        version.put("integrity", "sha512-invalid")
        assertThrows(IOException::class.java) { PluginMarketCatalog.parseSingle(data.toString()) }
        version.put("integrity", integrity).getJSONObject("source").put("type", "git")
        assertThrows(IOException::class.java) { PluginMarketCatalog.parseSingle(data.toString()) }
    }

    @Test
    fun customSingleFileFallbackRequiresAMissingSidecarAndNeverWeakensOfficialValidation() = runBlocking {
        val (index, sidecar) = documents()
        val inline = JSONObject(index).apply {
            getJSONArray("plugins").getJSONObject(0).getJSONArray("versions").getJSONObject(0).put("integrity", integrity)
        }.toString()
        val source = "https://custom.example/market/"
        val cache = PluginMarketCache(temporary.newFolder(), { url, tag ->
            if (url.endsWith("dsh-go.json")) throw PluginMarketFileMissing("missing")
            PluginMarketFile(if (tag == null) inline else null, "custom-index")
        }, source = source)
        assertEquals(source, cache.read(Locale.ENGLISH).single().marketSource)
        assertEquals(integrity, cache.read(Locale.ENGLISH).single().integrity)
        val official = PluginMarketCache(null, { url, _ ->
            if (url.endsWith("dsh-go.json")) throw PluginMarketFileMissing("missing")
            PluginMarketFile(inline)
        })
        assertThrows(IOException::class.java) { runBlocking { official.read(Locale.ENGLISH) } }
        for (invalidSidecar in listOf("{}", sidecar.replace("1.2.3", "1.2.4"))) {
            val invalid = PluginMarketCache(null, { url, _ ->
                PluginMarketFile(if (url.endsWith("index.json")) inline else invalidSidecar)
            }, source = source)
            assertThrows(IOException::class.java) { runBlocking { invalid.read(Locale.ENGLISH) } }
        }
        val offline = PluginMarketCache(null, { url, _ ->
            if (url.endsWith("dsh-go.json")) throw IOException("offline")
            PluginMarketFile(inline)
        }, source = source)
        assertEquals("offline", assertThrows(IOException::class.java) { runBlocking { offline.read(Locale.ENGLISH) } }.message)
    }

    @Test
    fun cachedBodiesAndEtagsAreNeverReusedForAnotherSource() = runBlocking {
        val (index, sidecar) = documents()
        val folder = temporary.newFolder()
        val firstSource = "https://first.example/market/"
        val secondSource = "https://second.example/market/"
        val first = PluginMarketCache(folder, { url, _ ->
            PluginMarketFile(if (url.endsWith("index.json")) index else sidecar, "first-etag")
        }, source = firstSource)
        assertEquals(firstSource, first.read(Locale.ENGLISH).single().marketSource)
        val second = PluginMarketCache(folder, { url, tag ->
            assertTrue(url.startsWith(secondSource))
            assertEquals(null, tag)
            PluginMarketFile(if (url.endsWith("index.json")) index else sidecar, "second-etag")
        }, source = secondSource)
        assertEquals(secondSource, second.read(Locale.ENGLISH).single().marketSource)
        val offlineFirst = PluginMarketCache(folder, { _, tag ->
            assertEquals(null, tag)
            throw IOException("first offline")
        }, source = firstSource)
        assertThrows(IOException::class.java) { runBlocking { offlineFirst.read(Locale.ENGLISH) } }
        val restartedSecond = PluginMarketCache(folder, { _, _ -> throw IOException("offline") }, source = secondSource)
        assertEquals(secondSource, restartedSecond.read(Locale.ENGLISH).single().marketSource)
    }

    @Test
    fun officialMirrorFallbackKeepsTheTwoDocumentsOnTheSameMirror() = runBlocking {
        val (index, sidecar) = documents()
        val cache = PluginMarketCache(null, { url, tag ->
            assertEquals(null, tag)
            if (url.startsWith(PluginMarketCatalog.bases.first()) && url.endsWith("dsh-go.json")) throw IOException("mirror offline")
            PluginMarketFile(if (url.endsWith("index.json")) index else sidecar)
        })
        assertEquals(1, cache.read(Locale.ENGLISH).size)
        assertEquals(null, cache.warning)
    }

    private fun documents(): Pair<String, String> {
        val entry = JSONObject().put("name", "@test/plugin").put("title", JSONObject().put("en", "Test plugin").put("zh", "测试插件"))
            .put("versions", JSONArray().put(JSONObject().put("version", "1.2.3").put("source", JSONObject().put("type", "npm").put("registry", "https://registry.npmjs.org/"))))
        val listing = JSONObject().put("version", "1.2.3").put("integrity", integrity)
            .put("dshGo", JSONObject().put("features", JSONArray(listOf("panels"))))
        return JSONObject().put("format", 1).put("plugins", JSONArray().put(entry)).toString() to
            JSONObject().put("schema", 1).put("plugins", JSONObject().put("@test/plugin", listing)).toString()
    }
}
