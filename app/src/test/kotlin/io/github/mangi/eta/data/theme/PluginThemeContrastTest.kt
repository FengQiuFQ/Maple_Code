package io.github.mangi.eta.data.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginThemeContrastTest {
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    @Test
    fun readablePluginColorsRemainExact() {
        val ink = 0xFF263348.toInt()
        val pale = 0xFFDBE7F0.toInt()
        assertEquals(ink, pluginThemeReadableArgb(ink, white))
        assertEquals(pale, pluginThemeReadableArgb(pale, black))
    }

    @Test
    fun lowContrastColorsAreAdjustedWithoutDiscardingTheirHue() {
        for ((foreground, background) in listOf(0xFFADC3DF.toInt() to white, 0xFF303B65.toInt() to black)) {
            val adjusted = pluginThemeReadableArgb(foreground, background)
            assertTrue(pluginThemeContrastRatio(adjusted, background) >= 4.5)
            assertNotEquals(black, adjusted)
            assertNotEquals(white, adjusted)
        }
    }

    @Test
    fun transparencyIsIncludedInContrastMeasurement() {
        val faintInk = 0x08000000
        assertTrue(pluginThemeContrastRatio(faintInk, white) < 1.2)
        val adjusted = pluginThemeReadableArgb(faintInk, white)
        assertTrue(pluginThemeContrastRatio(adjusted, white) >= 4.5)
    }

    @Test
    fun lightDarkAndColoredSurfacesAllRemainReadable() {
        val colors = listOf(0xFF123456.toInt(), 0xFF7C8455.toInt(), 0xFFCCCCCC.toInt(), 0xFFF8C9DE.toInt())
        for (foreground in colors) for (background in colors + listOf(white, black)) {
            val adjusted = pluginThemeReadableArgb(foreground, background)
            assertTrue(pluginThemeContrastRatio(adjusted, background) >= 4.5)
        }
    }
}
