package io.github.mangi.eta.ui.app

import io.github.mangi.eta.data.theme.ThemeAdjustments
import io.github.mangi.eta.data.theme.ThemeManifest
import io.github.mangi.eta.data.theme.ThemePackageFormat
import io.github.mangi.eta.data.theme.ThemePageSlot
import io.github.mangi.eta.data.theme.ThemePart
import io.github.mangi.eta.data.theme.ThemeRuntime
import io.github.mangi.eta.data.theme.ThemeVariant
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThemeRenderResourcesTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun bothModesAndFontArePreparedTogether() = runBlocking {
        val runtime = runtime()

        val prepared = ThemeRenderResources.load(runtime)

        assertSame(runtime, prepared.runtime)
        assertEquals(asset(runtime, "light.png"), prepared.sources(false)?.imageFor(ThemePageSlot.HOME))
        assertEquals(asset(runtime, "light-settings.png"), prepared.sources(false)?.imageFor(ThemePageSlot.SETTINGS))
        assertEquals(asset(runtime, "dark.png"), prepared.sources(true)?.imageFor(ThemePageSlot.HOME))
        assertEquals(asset(runtime, "dark-settings.png"), prepared.sources(true)?.imageFor(ThemePageSlot.SETTINGS))
        assertEquals(asset(runtime, "font.ttf"), prepared.fontFile)
        assertSame(prepared, ThemeRenderResources.cached(runtime.copy()))
    }

    @Test
    fun cachedLookupsKeepPreparedPathsWithoutRecheckingFiles() = runBlocking {
        val runtime = runtime()
        val prepared = ThemeRenderResources.load(runtime)
        assertTrue(asset(runtime, "light.png").delete())
        assertTrue(asset(runtime, "font.ttf").delete())

        repeat(20) {
            assertSame(prepared, ThemeRenderResources.cached(runtime))
            assertEquals(asset(runtime, "light.png"), ThemeRenderResources.cached(runtime)?.sources(false)?.imageFor(ThemePageSlot.HOME))
            assertEquals(asset(runtime, "font.ttf"), ThemeRenderResources.cached(runtime)?.fontFile)
        }

        val reinstalled = runtime.copy(manifest = runtime.manifest.copy(installedAt = 2L))
        assertNull(ThemeRenderResources.cached(reinstalled))
        val refreshed = ThemeRenderResources.load(reinstalled)
        assertNull(refreshed.sources(false)?.imageFor(ThemePageSlot.HOME))
        assertNull(refreshed.fontFile)
        assertNull(ThemeRenderResources.cached(runtime))
        assertSame(refreshed, ThemeRenderResources.cached(reinstalled))
    }

    @Test
    fun disabledPartsDoNotPublishExistingWallpaperOrFont() = runBlocking {
        val runtime = runtime().copy(parts = setOf(ThemePart.COLORS))

        val prepared = ThemeRenderResources.load(runtime)

        assertNull(prepared.sources(false))
        assertNull(prepared.sources(true))
        assertNull(prepared.fontFile)
        assertNull(ThemeRenderResources.cached(null))
    }

    private fun runtime(): ThemeRuntime {
        val directory = temporaryFolder.newFolder()
        File(directory, "assets").mkdirs()
        listOf("light.png", "light-settings.png", "dark.png", "dark-settings.png", "font.ttf").forEach {
            File(directory, "assets/$it").writeText(it)
        }
        return ThemeRuntime(
            manifest = ThemeManifest(
                id = directory.name,
                format = ThemePackageFormat.SUKISU,
                name = "Test theme",
                light = ThemeVariant(wallpaper = "light.png", pages = mapOf(ThemePageSlot.SETTINGS to "light-settings.png")),
                dark = ThemeVariant(wallpaper = "dark.png", pages = mapOf(ThemePageSlot.SETTINGS to "dark-settings.png")),
                font = "font.ttf",
                installedAt = 1L,
            ),
            directory = directory,
            parts = setOf(ThemePart.WALLPAPER, ThemePart.PAGE_WALLPAPERS, ThemePart.FONT),
            adjustments = ThemeAdjustments(),
        )
    }

    private fun asset(runtime: ThemeRuntime, name: String): File = File(runtime.directory, "assets/$name")
}
