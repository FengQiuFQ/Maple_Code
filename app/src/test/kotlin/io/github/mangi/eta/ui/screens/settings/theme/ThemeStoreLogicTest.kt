package io.github.mangi.eta.ui.screens.settings.theme

import io.github.mangi.eta.data.theme.InstalledTheme
import io.github.mangi.eta.data.theme.StoreTheme
import io.github.mangi.eta.data.theme.ThemeAdjustments
import io.github.mangi.eta.data.theme.ThemeCatalogDialect
import io.github.mangi.eta.data.theme.ThemeCatalogState
import io.github.mangi.eta.data.theme.ThemeDeviceType
import io.github.mangi.eta.data.theme.ThemeDownloadState
import io.github.mangi.eta.data.theme.ThemeFailureReason
import io.github.mangi.eta.data.theme.ThemeManifest
import io.github.mangi.eta.data.theme.ThemePackageFormat
import io.github.mangi.eta.data.theme.ThemePart
import io.github.mangi.eta.data.theme.ThemeRuntime
import io.github.mangi.eta.data.theme.ThemeStoreException
import io.github.mangi.eta.data.theme.ThemeVariant
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeStoreLogicTest {
    private fun store(
        key: String,
        name: String = key,
        author: String = "author",
        device: ThemeDeviceType = ThemeDeviceType.PHONE,
        adaptive: Boolean = false,
        dynamic: Boolean = false,
        tags: List<String> = emptyList(),
    ) = StoreTheme(
        key = key,
        sourceId = "finasu",
        id = key,
        name = name,
        author = author,
        version = "1",
        description = "",
        deviceType = device,
        tags = tags,
        adaptive = adaptive,
        dynamic = dynamic,
    )

    private fun installed(id: String, parts: Set<ThemePart>) = InstalledTheme(
        manifest = ThemeManifest(id = id, format = ThemePackageFormat.FINASU, name = id, parts = parts),
        directory = File("themes/$id"),
        sizeBytes = 0L,
        previewFile = null,
    )

    @Test
    fun `筛选项按目录格式给出`() {
        assertEquals(
            listOf(ThemeStoreFilter.ALL, ThemeStoreFilter.PHONE, ThemeStoreFilter.TABLET),
            themeFiltersFor(ThemeCatalogDialect.FINASU),
        )
        assertEquals(
            listOf(ThemeStoreFilter.ALL, ThemeStoreFilter.ADAPTIVE, ThemeStoreFilter.DYNAMIC),
            themeFiltersFor(ThemeCatalogDialect.SUKISU),
        )
    }

    @Test
    fun `关键词匹配名称作者与标签并叠加筛选`() {
        val themes = listOf(
            store("a", name = "Sakura"),
            store("b", author = "Maple", device = ThemeDeviceType.TABLET),
            store("c", tags = listOf("Night"), dynamic = true),
        )
        assertEquals(listOf("a"), filterStoreThemes(themes, " sak ", ThemeStoreFilter.ALL).map { it.key })
        assertEquals(listOf("b"), filterStoreThemes(themes, "maple", ThemeStoreFilter.ALL).map { it.key })
        assertEquals(listOf("c"), filterStoreThemes(themes, "night", ThemeStoreFilter.ALL).map { it.key })
        assertEquals(listOf("b"), filterStoreThemes(themes, "", ThemeStoreFilter.TABLET).map { it.key })
        assertEquals(listOf("c"), filterStoreThemes(themes, "", ThemeStoreFilter.DYNAMIC).map { it.key })
        assertTrue(filterStoreThemes(themes, "maple", ThemeStoreFilter.PHONE).isEmpty())
    }

    @Test
    fun `网格列数随格式与屏宽`() {
        assertEquals(2, themeGridColumns(ThemeCatalogDialect.FINASU, wideScreen = false))
        assertEquals(1, themeGridColumns(ThemeCatalogDialect.SUKISU, wideScreen = false))
        assertEquals(2, themeGridColumns(ThemeCatalogDialect.SUKISU, wideScreen = true))
    }

    @Test
    fun `目录状态映射到展示状态`() {
        val failure = ThemeStoreException(ThemeFailureReason.NETWORK, "timeout")
        val cached = listOf(store("a"))
        assertEquals(ThemeCatalogView.Loading, themeCatalogView(ThemeCatalogState.Loading("finasu"), "finasu"))
        assertEquals(
            ThemeCatalogView.Content(cached, refreshing = true),
            themeCatalogView(ThemeCatalogState.Loading("finasu", cached), "finasu"),
        )
        // 切换来源后旧来源的结果不展示。
        assertEquals(
            ThemeCatalogView.Loading,
            themeCatalogView(ThemeCatalogState.Loaded("finasu", cached, fetchedAt = 1L), "sukisu_nova"),
        )
        val stale = themeCatalogView(
            ThemeCatalogState.Loaded("finasu", cached, fetchedAt = 1L, fromCache = true, failure = failure),
            "finasu",
        ) as ThemeCatalogView.Content
        assertTrue(stale.stale)
        assertEquals(failure, stale.staleFailure)
        assertEquals(
            ThemeCatalogView.Failed(failure),
            themeCatalogView(ThemeCatalogState.Failed("finasu", failure), "finasu"),
        )
    }

    @Test
    fun `进入或切换来源时按需刷新`() {
        val loaded = ThemeCatalogState.Loaded("finasu", emptyList(), fetchedAt = 1L)
        assertTrue(shouldRefreshCatalog(loaded, "sukisu_nova"))
        assertTrue(!shouldRefreshCatalog(loaded, "finasu"))
        assertTrue(
            shouldRefreshCatalog(ThemeCatalogState.Failed("finasu", ThemeStoreException(ThemeFailureReason.HTTP)), "finasu"),
        )
    }

    @Test
    fun `下载任务优先于安装状态`() {
        val theme = installed("t", setOf(ThemePart.COLORS))
        assertEquals(StoreThemeStatus.NotDownloaded, storeThemeStatus(null, null, null))
        assertEquals(StoreThemeStatus.Downloaded(theme), storeThemeStatus(null, theme, "other"))
        assertEquals(StoreThemeStatus.InUse(theme), storeThemeStatus(null, theme, "t"))
        val downloading = storeThemeStatus(ThemeDownloadState.Downloading(50, 200), theme, "t")
        assertEquals(25, (downloading as StoreThemeStatus.Downloading).percent)
        assertTrue(downloading.isBusy)
        assertNull(StoreThemeStatus.Downloading(null).percent)
    }

    @Test
    fun `应用面板沿用正在使用的部分`() {
        val parts = setOf(ThemePart.COLORS, ThemePart.WALLPAPER, ThemePart.FONT)
        val theme = installed("t", parts)
        assertEquals(parts, initialApplyParts(theme, null))
        val runtime = ThemeRuntime(theme.manifest, theme.directory, setOf(ThemePart.WALLPAPER), ThemeAdjustments())
        assertEquals(setOf(ThemePart.WALLPAPER), initialApplyParts(theme, runtime))
        val other = installed("o", parts)
        assertEquals(parts, initialApplyParts(other, runtime))
    }

    @Test
    fun `调整项有效值依次取用户值主题值默认值`() {
        val manifest = ThemeManifest(
            id = "t",
            format = ThemePackageFormat.SUKISU,
            name = "t",
            shared = ThemeVariant(surfaceOpacity = 0.3f, dim = 0.1f),
            dark = ThemeVariant(dim = -0.2f),
        )
        val runtime = ThemeRuntime(manifest, File("t"), setOf(ThemePart.WALLPAPER), ThemeAdjustments(blurDp = 12f))
        val light = effectiveThemeAdjustments(runtime, dark = false)
        assertEquals(30, light.opacityPercent)
        assertEquals(10, light.dimPercent)
        assertEquals(12, light.blurDp)
        assertEquals(-20, effectiveThemeAdjustments(runtime, dark = true).dimPercent)
        val user = runtime.copy(adjustments = ThemeAdjustments(surfaceOpacity = 0.9f))
        assertEquals(90, effectiveThemeAdjustments(user, dark = false).opacityPercent)
        val bare = ThemeRuntime(manifest.copy(shared = ThemeVariant(), dark = null), File("t"), emptySet(), ThemeAdjustments())
        assertEquals(50, effectiveThemeAdjustments(bare, dark = false).opacityPercent)
        assertEquals(0, effectiveThemeAdjustments(bare, dark = false).blurDp)
    }

    @Test
    fun `自定义来源地址本地检查`() {
        assertNull(checkSourceUrl(""))
        assertNull(checkSourceUrl("https://themes.example.com/catalog.json"))
        assertEquals(SourceUrlProblem.NOT_HTTPS, checkSourceUrl("http://themes.example.com/"))
        assertEquals(SourceUrlProblem.MALFORMED, checkSourceUrl("https://"))
        assertEquals(SourceUrlProblem.MALFORMED, checkSourceUrl("https://user:pass@example.com/"))
        assertEquals("example.com", sourceHost("https://example.com/a.json"))
    }
}
