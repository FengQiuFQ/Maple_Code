package io.github.mangi.eta.data.theme

import io.github.mangi.eta.core.DownloadSources
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ThemeCatalogParserTest {
    private val finasuCatalog = """
        [
          {"author":"Matsuzaka Yuki","description":"This is a beautiful night.",
           "download_mirrors":["https://github.com/m/FolkPatch-Mod/releases/download/v3/Night-Sky.fpt",
                               "http://folk.mysqil.com/download/themes/374","http://example.com/insecure.fpt"],
           "download_sha256":"12D8DAECDE593BDD02ED54E87D33B4ACA0330387E4B0A10BF5B4DF55C6D66EF8",
           "download_url":"https://github.com/m/FolkPatch-Mod/releases/download/v3/Night-Sky.fpt",
           "id":374,"name":"Night Sky","preview_url":"http://folk.mysqil.com/images/e7b0.webp",
           "source":"github","type":"phone","version":"1.0"},
          {"id":12,"name":"Pad","type":"tablet","version":"2","download_url":"http://cdn.folk.mysqil.com/t/12.fpt",
           "preview_url":"http://other.example/p.webp","download_sha256":"","source":"official"},
          {"id":13,"name":"Broken","download_url":"ftp://example.com/x.fpt"},
          {"name":"No id","download_url":"https://example.com/x.fpt"}
        ]
    """.trimIndent()

    @Test
    fun finasuCatalogRewritesHttpOnlyForFolkHost() {
        val themes = ThemeCatalogParser.parse(
            finasuCatalog,
            ThemeCatalogDialect.FINASU,
            ThemeSource.FINASU_ID,
            ThemeSources.FINASU_CATALOG,
        )

        assertEquals(listOf("374", "12"), themes.map { it.id })
        val night = themes[0]
        assertEquals("https://folk.mysqil.com/images/e7b0.webp", night.previewUrl)
        assertEquals(
            listOf(
                "https://github.com/m/FolkPatch-Mod/releases/download/v3/Night-Sky.fpt",
                "https://folk.mysqil.com/download/themes/374",
            ),
            night.downloadUrls,
        )
        assertEquals("12d8daecde593bdd02ed54e87d33b4aca0330387e4b0a10bf5b4df55c6d66ef8", night.sha256)
        assertEquals("github", night.origin)
        assertEquals(ThemeDeviceType.PHONE, night.deviceType)

        val pad = themes[1]
        assertEquals(ThemeDeviceType.TABLET, pad.deviceType)
        assertEquals(listOf("https://cdn.folk.mysqil.com/t/12.fpt"), pad.downloadUrls)
        assertNull(pad.previewUrl)
        assertNull(pad.sha256)
    }

    @Test
    fun rewriteLeavesOtherHostsAlone() {
        assertEquals(
            "https://folk.mysqil.com/a",
            ThemeCatalogParser.rewriteFinasuHttp("http://folk.mysqil.com/a".toHttpUrl()).toString(),
        )
        assertEquals(
            "https://folk.mysqil.com:8080/a",
            ThemeCatalogParser.rewriteFinasuHttp("http://folk.mysqil.com:8080/a".toHttpUrl()).toString(),
        )
        assertEquals(
            "http://notfolk.mysqil.com.evil/a",
            ThemeCatalogParser.rewriteFinasuHttp("http://notfolk.mysqil.com.evil/a".toHttpUrl()).toString(),
        )
        assertEquals(
            "http://xfolk.mysqil.com/a",
            ThemeCatalogParser.rewriteFinasuHttp("http://xfolk.mysqil.com/a".toHttpUrl()).toString(),
        )
    }

    @Test
    fun storeKeyDependsOnVersionAndChecksum() {
        val a = ThemeCatalogParser.storeKey("finasu", "1", "1.0", null)
        assertEquals(a, ThemeCatalogParser.storeKey("finasu", "1", "1.0", null))
        assertNotEquals(a, ThemeCatalogParser.storeKey("finasu", "1", "1.1", null))
        assertNotEquals(a, ThemeCatalogParser.storeKey("sukisu_nova", "1", "1.0", null))
        assertNotEquals(a, ThemeCatalogParser.storeKey("finasu", "1", "1.0", "ab".repeat(32)))
        assertEquals(16, a.length)
        assertTrue(ThemeInstaller.isSafeId(a))
    }

    private val sha = "a44d6e1df09831c43650e6594b5b5bded73db3a5484266c5aeb44bd32e91077b"

    private fun sukisuCatalog(themes: String, schema: Int = 1, maintenance: Boolean = false) = """
        {"schema":$schema,"formatVersion":6,"minFormatVersion":1,"supportedFormats":[1,2,3,4,5,6],
         "generatedAt":"2026-12-09T05:44:23Z","maintenance":$maintenance,"themes":[$themes]}
    """.trimIndent()

    private fun entry(
        id: String,
        format: Int = 5,
        r18: Boolean = false,
        tags: String = "[]",
        path: String = "themes/$id-v1.sukisu",
        preview: String = "previews/$id-v1.webp",
    ) = """
        {"id":"$id","version":1,"formatVersion":$format,"name":"Theme $id","author":"A","description":"D",
         "tags":$tags,"adaptive":true,"dynamic":${format == 6},"r18":$r18,"license":"CC-BY-4.0","size":4843422,
         "sha256":"$sha","path":"$path","previewPath":"$preview",
         "screenshotPaths":["screenshots/$id-01.webp"],"updatedAt":"2026-11-26T06:47:55Z","changelog":"c","downloads":6767}
    """.trimIndent()

    @Test
    fun sukisuCatalogResolvesRelativePathsAndFilters() {
        val text = sukisuCatalog(
            listOf(
                entry("11281-02"),
                entry("11401-01", format = 6),
                entry("x-r18", r18 = true),
                entry("x-tag", tags = """["Cute","NSFW"]"""),
                entry("x-tag-cn", tags = """["成人"]"""),
                entry("x-format", format = 7),
                entry("x-cross", path = "https://evil.example/themes/a.sukisu"),
                entry("x-scheme", path = "//themes.neko.shirkneko.top:9999/x.sukisu"),
            ).joinToString(","),
        )
        val mirrors = ThemeSources.sukisuMirrorBases(mainland = true)

        val themes = ThemeCatalogParser.parse(
            text,
            ThemeCatalogDialect.SUKISU,
            ThemeSource.SUKISU_NOVA_ID,
            "https://themes.neko.shirkneko.top:8443/catalog.json",
            mirrors,
        )

        assertEquals(listOf("11281-02", "11401-01"), themes.map { it.id })
        val first = themes[0]
        assertEquals("https://themes.neko.shirkneko.top:8443/themes/11281-02-v1.sukisu", first.downloadUrls.first())
        // 其余镜像同一路径作为备用，按地区顺序。
        assertEquals(
            listOf(
                "https://themes.zako.shirkneko.top:20005/themes/11281-02-v1.sukisu",
                "https://themes.shirkneko.top:41112/themes/11281-02-v1.sukisu",
                "https://themes.oddnexus.top/themes/11281-02-v1.sukisu",
            ),
            first.downloadUrls.drop(1),
        )
        assertEquals("https://themes.neko.shirkneko.top:8443/previews/11281-02-v1.webp", first.previewUrl)
        assertEquals(listOf("https://themes.neko.shirkneko.top:8443/screenshots/11281-02-01.webp"), first.screenshotUrls)
        assertEquals(sha, first.sha256)
        assertEquals(4843422L, first.sizeBytes)
        assertEquals(6767L, first.downloads)
        assertEquals("1", first.version)
        assertEquals(5, first.formatVersion)
        assertTrue(first.adaptive)
        assertTrue(themes[1].dynamic)
    }

    @Test
    fun sukisuResolveSameOriginRejectsOtherHosts() {
        val base = "https://themes.oddnexus.top/catalog.json".toHttpUrl()
        assertEquals("https://themes.oddnexus.top/a/b.webp", ThemeCatalogParser.resolveSameOrigin(base, "a/b.webp"))
        assertEquals("https://themes.oddnexus.top/a.webp", ThemeCatalogParser.resolveSameOrigin(base, "/a.webp"))
        assertNull(ThemeCatalogParser.resolveSameOrigin(base, "https://cnb.cool/a.webp"))
        assertNull(ThemeCatalogParser.resolveSameOrigin(base, "//cnb.cool/a.webp"))
        assertNull(ThemeCatalogParser.resolveSameOrigin(base, "https://themes.oddnexus.top:444/a.webp"))
        assertNull(ThemeCatalogParser.resolveSameOrigin(base, "http://themes.oddnexus.top/a.webp"))
        assertNull(ThemeCatalogParser.resolveSameOrigin(base, "https://u:p@themes.oddnexus.top/a.webp"))
    }

    @Test
    fun sukisuSchemaAndMaintenance() {
        expect(ThemeFailureReason.CATALOG_INVALID) {
            ThemeCatalogParser.parse(sukisuCatalog("", schema = 2), ThemeCatalogDialect.SUKISU, "s", "https://a.example/catalog.json")
        }
        expect(ThemeFailureReason.MAINTENANCE) {
            ThemeCatalogParser.parse(
                sukisuCatalog("", maintenance = true),
                ThemeCatalogDialect.SUKISU,
                "s",
                "https://a.example/catalog.json",
            )
        }
        expect(ThemeFailureReason.CATALOG_INVALID) {
            ThemeCatalogParser.parse("<html>", ThemeCatalogDialect.FINASU, "f", "https://a.example/")
        }
    }

    @Test
    fun dialectDetection() {
        assertEquals(ThemeCatalogDialect.FINASU, ThemeCatalogParser.detectDialect("[]"))
        assertEquals(ThemeCatalogDialect.SUKISU, ThemeCatalogParser.detectDialect(sukisuCatalog("")))
        expect(ThemeFailureReason.CATALOG_INVALID) { ThemeCatalogParser.detectDialect("""{"themes":[]}""") }
        expect(ThemeFailureReason.CATALOG_INVALID) { ThemeCatalogParser.detectDialect("nope") }
    }

    @Test
    fun mirrorOrderFollowsRegion() {
        assertEquals("https://themes.oddnexus.top/", ThemeSources.sukisuMirrorBases(mainland = false).first())
        assertEquals("https://themes.neko.shirkneko.top:8443/", ThemeSources.sukisuMirrorBases(mainland = true).first())
        assertEquals("https://themes.shirkneko.top:41112/", ThemeSources.sukisuMirrorBases(mainland = false).last())
        assertTrue(DownloadSources.isMainlandRegion(timeZone = "Asia/Shanghai", country = "US"))
        assertTrue(DownloadSources.isMainlandRegion(timeZone = "Europe/Berlin", country = "CN"))
        assertEquals(false, DownloadSources.isMainlandRegion(timeZone = "Asia/Tokyo", country = "JP"))
        val nova = ThemeSources.builtIns(mainland = false).single { it.id == ThemeSource.SUKISU_NOVA_ID }
        assertEquals("https://themes.oddnexus.top/catalog.json", nova.urls.first())
        assertEquals(4, nova.urls.size)
    }

    @Test
    fun customSourceUrlValidation() {
        assertEquals("https://example.com/themes.json", ThemeSources.validateCustomUrl(" https://example.com/themes.json ").toString())
        listOf("http://example.com/a", "https://u:p@example.com/a", "https://example.com/a#x", "not a url").forEach { url ->
            expect(ThemeFailureReason.SOURCE_URL_INVALID) { ThemeSources.validateCustomUrl(url) }
        }
        assertEquals(
            "https://example.com/store/",
            ThemeSources.sukisuBaseFor("https://example.com/store/catalog.json".toHttpUrl()),
        )
    }

    private fun expect(reason: ThemeFailureReason, block: () -> Unit) {
        try {
            block()
            fail("expected $reason")
        } catch (error: ThemeStoreException) {
            assertEquals(reason, error.reason)
        }
    }
}
