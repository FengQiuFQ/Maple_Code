package io.github.mangi.eta.ui.theme

import io.github.mangi.eta.data.theme.ThemeAdjustments
import io.github.mangi.eta.data.theme.ThemeManifest
import io.github.mangi.eta.data.theme.ThemeMusicSpec
import io.github.mangi.eta.data.theme.ThemePackageFormat
import io.github.mangi.eta.data.theme.ThemePart
import io.github.mangi.eta.data.theme.ThemeRuntime
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeMusicPlaybackTest {
    private val manifest = ThemeManifest(
        id = "m",
        format = ThemePackageFormat.FINASU,
        name = "M",
        music = ThemeMusicSpec(file = "background_music_1.mp3", volume = 0.4f, loop = false, autoplay = false),
        parts = setOf(ThemePart.COLORS, ThemePart.MUSIC),
    )

    private fun runtime(parts: Set<ThemePart>, adjustments: ThemeAdjustments = ThemeAdjustments()) =
        ThemeRuntime(manifest, File("theme"), parts, adjustments)

    @Test
    fun themeDefaultsApplyUntilTheUserAdjusts() {
        val defaults = runtime(setOf(ThemePart.MUSIC)).musicPlayback()!!
        assertEquals("background_music_1.mp3", defaults.fileName)
        assertFalse(defaults.enabled)
        assertEquals(0.4f, defaults.volume)
        assertFalse(defaults.loop)

        val adjusted = runtime(setOf(ThemePart.MUSIC), ThemeAdjustments(musicEnabled = true, musicVolume = 0.9f)).musicPlayback()!!
        assertTrue(adjusted.enabled)
        assertEquals(0.9f, adjusted.volume)
    }

    @Test
    fun noPlaybackWithoutTheMusicPartOrMusic() {
        assertNull(runtime(setOf(ThemePart.COLORS)).musicPlayback())
        assertNull(ThemeRuntime(manifest.copy(music = null), File("theme"), setOf(ThemePart.MUSIC), ThemeAdjustments()).musicPlayback())
    }

    @Test
    fun musicPathStaysInsideTheThemeAssets() {
        val theme = runtime(setOf(ThemePart.MUSIC))
        assertEquals(File(File("theme"), "assets/background_music_1.mp3"), theme.path("background_music_1.mp3"))
        assertNull(theme.path("../escape.mp3"))
        assertNull(theme.path(null))
    }
}
