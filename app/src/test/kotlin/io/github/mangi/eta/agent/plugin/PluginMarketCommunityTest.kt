package io.github.mangi.eta.agent.plugin

import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.Locale
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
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

class PluginMarketCommunityTest {
    @get:Rule val temporary = TemporaryFolder()
    private val pro = PluginMarketCatalog.communitySources[0]
    private val find = PluginMarketCatalog.communitySources[1]
    private val integrity = "sha512-" + Base64.getEncoder().encodeToString(ByteArray(64))

    @Test
    fun twoCommunityCatalogsHaveTheirOwnIdentitiesAndOfficialMirrorsKeepTheLegacyIdentity() {
        assertEquals(listOf("https://dsh-market-pro.com/", "https://api.dshfind.com/market/"), PluginMarketCatalog.communitySources.map { it.source })
        assertEquals(listOf("dsh-market-pro.com", "fastly.jsdelivr.net", "cdn.jsdelivr.net", "bruc3van.com"), pro.indexes.map { java.net.URI(it).host })
        assertEquals(listOf("https://api.dshfind.com/market/dsh-index.json"), find.indexes)
        for (url in pro.indexes) assertEquals(pro.source, PluginMarketCatalog.normalizeSource(url))
        assertEquals(find.source, PluginMarketCatalog.normalizeSource(find.indexes.single()))
        for (base in PluginMarketCatalog.bases) {
            for (url in listOf(base, base + "index.json", base + "dsh-go.json")) {
                assertEquals("", PluginMarketCatalog.normalizeSource(url))
            }
        }
        assertFalse(PluginMarketCatalog.isCommunitySource(""))
        assertFalse(PluginMarketCatalog.isCommunitySource("https://custom.example/"))
    }

    @Test
    fun communityParsingSelectsTheHighestExactVersionAndRetainsIconsAndGitStatus() {
        val npm = entry("npm-plugin", JSONArray().put(version("1.0.0")).put(version("2.0.0-rc.1")).put(version("2.0.0")))
            .put("title", JSONObject().put("en", "Test").put("zh", "测试"))
            .put("icon", "data:image/webp;base64,YQ==")
        val git = entry("git-plugin", JSONArray().put(JSONObject().put("version", "1.0.0")
            .put("source", JSONObject().put("type", "git").put("url", "https://example.org/plugin").put("commit", "a".repeat(40)))))
        val offers = PluginMarketCatalog.parseCommunity(index(JSONArray().put(npm).put(git)), pro.source, Locale.SIMPLIFIED_CHINESE)
        val selected = offers.first()
        assertEquals("2.0.0", selected.version)
        assertEquals("测试", selected.title)
        assertEquals("data:image/webp;base64,YQ==", selected.icon)
        assertEquals("", selected.integrity)
        assertEquals(pro.source, selected.marketSource)
        assertTrue(selected.compatible)
        assertFalse(offers.last().compatible)
        assertNotNull(offers.last().reason)
        assertThrows(IOException::class.java) { PluginMarketCatalog.validateInstallOffer(offers.last()) }
    }

    @Test
    fun gitOffersKeepTheExactCommitAndPackagePathAndCannotImpersonateOfficialArchives() {
        val commit = "1234567890abcdef".repeat(2) + "ab12cd34"
        val source = JSONObject().put("type", "git").put("url", "https://github.com/example/my-plugin.git")
            .put("commit", commit).put("path", "packages/plugin")
        val item = JSONObject().put("version", "1.2.3").put("source", source)
        fun parse() = PluginMarketCatalog.parseCommunity(
            index(JSONArray().put(entry("test-plugin", JSONArray().put(item)))), pro.source,
        )
        val offer = parse().single()
        assertTrue(offer.compatible)
        assertEquals("https://codeload.github.com/example/my-plugin/tar.gz/$commit", offer.url)
        assertEquals("packages/plugin", offer.git?.path)
        PluginMarketCatalog.validateInstallOffer(offer)
        assertThrows(IOException::class.java) { PluginMarketCatalog.validateInstallOffer(offer.copy(marketSource = "", integrity = integrity)) }
        assertThrows(IOException::class.java) { PluginMarketCatalog.validateInstallOffer(offer.copy(url = offer.url.replace(commit, "main"))) }
        assertThrows(IOException::class.java) { PluginMarketCatalog.validateInstallOffer(offer.copy(git = null)) }
        item.put("integrity", integrity)
        assertEquals(integrity, parse().single().integrity)
        item.put("integrity", "invalid")
        assertTrue(parse().isEmpty())
        item.remove("integrity")
        for (badPath in listOf("../other", "/absolute", "pkg/../../pkg", "a\\b", "%2e%2e/sub", "a//b")) {
            source.put("path", badPath)
            assertFalse(parse().single().compatible)
        }
        source.remove("path")
        source.put("commit", "main")
        assertTrue(parse().isEmpty())
    }

    @Test
    fun gitExtractionChecksTheRevisionAndSelectsOnlyThePinnedPackageDirectory() {
        val commit = "a".repeat(40)
        val source = PluginGitSource("owner/repo", commit, "packages/plugin")
        val archive = temporary.newFile()
        fun writeArchive(revision: String, path: String) {
            TarArchiveOutputStream(GZIPOutputStream(archive.outputStream())).use { tar ->
                for (file in listOf("package.json", path)) {
                    val bytes = """{"name":"git-plugin","version":"1.0.0","marker":"$file"}""".toByteArray()
                    tar.putArchiveEntry(TarArchiveEntry("repo-$commit/$file").apply {
                        addPaxHeader("comment", revision)
                        size = bytes.size.toLong()
                    })
                    tar.write(bytes)
                    tar.closeArchiveEntry()
                }
            }
        }
        fun extract() = runBlocking { source.extract(archive, temporary.newFolder()) {} }
        val manifest = "packages/plugin/package.json"
        writeArchive(commit, manifest)
        assertEquals(manifest, extract().getString("marker"))
        writeArchive("b".repeat(40), manifest)
        assertThrows(IOException::class.java) { extract() }
        writeArchive(commit, "packages/plugin/../package.json")
        assertThrows(IOException::class.java) { extract() }
    }

    @Test
    fun realCommunitySizeAboveTenThousandIsSupportedWithoutWeakeningTheOfficialParser() {
        val entries = JSONArray()
        repeat(12_504) { entries.put(entry("plugin-$it", JSONArray().put(version("1.0.0")))) }
        val text = index(entries)
        assertEquals(12_504, PluginMarketCatalog.parseCommunity(text, find.source).size)
        assertThrows(IOException::class.java) { PluginMarketCatalog.parse(text, """{"schema":1,"plugins":{}}""") }
        assertThrows(IOException::class.java) { PluginMarketCatalog.parseCommunity(text, "https://custom.example/") }
    }

    @Test
    fun communityMirrorFallbackAndConditionalRequestsNeverChangeCatalogIdentity() = runBlocking {
        val text = index(JSONArray().put(entry("test-plugin", JSONArray().put(version("1.0.0")))))
        val requests = mutableListOf<Pair<String, String?>>()
        var offline = false
        val folder = temporary.newFolder()
        val cache = PluginMarketCache(folder, { url, tag ->
            requests += url to tag
            if (offline || url != pro.indexes[2]) throw IOException("mirror offline")
            PluginMarketFile(if (tag == null) text else null, "pro-etag")
        }, { 1000L }, pro.source)
        assertEquals(pro.source, cache.read(Locale.ENGLISH).single().marketSource)
        assertEquals(pro.indexes.take(3), requests.map { it.first })
        requests.clear()
        assertEquals(pro.source, cache.read(Locale.ENGLISH).single().marketSource)
        assertEquals(listOf(null, null, "pro-etag"), requests.map { it.second })
        val saved = File(folder, "official.json").readText()
        offline = true
        assertEquals(pro.source, cache.read(Locale.ENGLISH).single().marketSource)
        assertNotNull(cache.warning)
        assertEquals(saved, File(folder, "official.json").readText())
        val other = PluginMarketCache(folder, { url, tag ->
            assertEquals(find.indexes.single(), url)
            assertEquals(null, tag)
            throw IOException("find offline")
        }, { 1001L }, find.source)
        assertThrows(IOException::class.java) { runBlocking { other.read(Locale.ENGLISH) } }
        val restarted = PluginMarketCache(folder, { _, _ -> throw IOException("offline") }, { 1001L }, pro.source)
        assertEquals(pro.source, restarted.read(Locale.ENGLISH).single().marketSource)
    }

    @Test
    fun onlyBuiltinCommunityOffersCanResolveAMissingDigestFromThePinnedRegistryVersion() {
        val offer = communityOffer()
        PluginMarketCatalog.validateInstallOffer(offer)
        assertEquals(integrity, PluginMarketCatalog.registryIntegrity(offer, metadata(offer)))
        for (source in listOf("", "https://custom.example/")) {
            val unsigned = offer.copy(marketSource = source)
            assertThrows(IOException::class.java) { PluginMarketCatalog.validateInstallOffer(unsigned) }
            assertThrows(IOException::class.java) { PluginMarketCatalog.registryIntegrity(unsigned, metadata(unsigned)) }
        }
        val malformed = offer.copy(integrity = "sha512-invalid")
        assertThrows(IOException::class.java) { PluginMarketCatalog.registryIntegrity(malformed, metadata(malformed)) }
        for (field in listOf("name", "version")) {
            val mismatched = metadata(offer).put(field, "different")
            assertThrows(IOException::class.java) { PluginMarketCatalog.registryIntegrity(offer, mismatched) }
        }
        for (digest in listOf("", "sha1-value", "sha512-invalid")) {
            val unsigned = metadata(offer).apply { getJSONObject("dist").put("integrity", digest) }
            assertThrows(IOException::class.java) { PluginMarketCatalog.registryIntegrity(offer, unsigned) }
        }
    }

    @Test
    fun pinnedDigestsRemainMandatoryAndUnchangedForOfficialCustomAndCommunityOffers() {
        val base = communityOffer()
        for (source in listOf("", "https://custom.example/", pro.source, find.source)) {
            val pinned = base.copy(marketSource = source, integrity = integrity)
            assertEquals(integrity, PluginMarketCatalog.registryIntegrity(pinned, metadata(pinned)))
            val mismatch = metadata(pinned).apply { getJSONObject("dist").put("integrity", "sha512-" + Base64.getEncoder().encodeToString(ByteArray(64) { 1 })) }
            assertThrows(IOException::class.java) { PluginMarketCatalog.registryIntegrity(pinned, mismatch) }
            val insecure = metadata(pinned).apply { getJSONObject("dist").put("tarball", "http://example.org/plugin.tgz") }
            assertThrows(IOException::class.java) { PluginMarketCatalog.registryIntegrity(pinned, insecure) }
        }
    }

    private fun metadata(offer: PluginOffer) = JSONObject().put("name", offer.name).put("version", offer.version)
        .put("dist", JSONObject().put("integrity", integrity).put("tarball", offer.url))
    private fun communityOffer(): PluginOffer {
        val entries = JSONArray().put(entry("test-plugin", JSONArray().put(version("1.0.0"))))
        return PluginMarketCatalog.parseCommunity(index(entries), pro.source).single()
    }
    private fun index(entries: JSONArray) = JSONObject().put("format", 1).put("plugins", entries).toString()
    private fun entry(name: String, versions: JSONArray) = JSONObject().put("name", name).put("versions", versions)
    private fun version(value: String) = JSONObject().put("version", value).put("source", JSONObject().put("type", "npm"))
}
