package io.github.mangi.eta.ui.components.chat

import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InlineWidgetSizeTest {
    @Test
    fun cssHeightUsesTheActualViewportScaleRatherThanTheSystemDensity() {
        val report = """{"height":510,"width":320}"""
        assertEquals(2_066, widgetContentHeightPx(report, viewWidthPx = 1296, fallbackDensity = 3.75f))
        assertEquals(510, widgetContentHeightPx(report, viewWidthPx = 320, fallbackDensity = 3.75f))
    }

    @Test
    fun reportedPixelsRoundUpAndComposeScaleDoesNotCropTheCard() {
        val pixels = widgetContentHeightPx("""{"height":511,"width":344}""", 1296, 3.75f)!!
        assertEquals(1_926, pixels)
        for (uiScale in listOf(0.8f, 1f, 1.25f, 1.5f)) {
            with(Density(3.75f * uiScale)) {
                assertEquals(pixels, pixels.toDp().roundToPx())
            }
        }
    }

    @Test
    fun updatedWidthAndTallCustomLayoutsKeepTheirFullHeight() {
        assertEquals(900, widgetContentHeightPx("""{"height":900,"width":768}""", 768, 1f))
        assertEquals(1_800, widgetContentHeightPx("""{"height":900,"width":384}""", 768, 1f))
        assertEquals(1_450, widgetContentHeightPx("""{"height":1450,"width":320}""", 320, 1f))
    }

    @Test
    fun legacyReportsStillWorkAndIncompleteSizesDoNotRemoveContent() {
        assertEquals(1_913, widgetContentHeightPx("510", 1296, 3.75f))
        listOf("", "{}", "NaN", "-1", "0", """{"height":999999}""").forEach {
            assertNull(it, widgetContentHeightPx(it, 1296, 3.75f))
        }
    }
}
