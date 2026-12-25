package io.github.mangi.eta.ui.components.plugin

import androidx.compose.ui.graphics.Color
import io.github.mangi.eta.data.theme.pluginContentArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginViewStyleTest {
    @Test
    fun namedAndHexRequestsPreserveExactAuthorColors() {
        assertEquals(pluginContentArgb("#D04545"), pluginContentArgb("red"))
        assertEquals(pluginContentArgb("#167F84"), pluginContentArgb("teal"))
        assertEquals(pluginContentArgb("#3D6FD6"), pluginContentArgb("blue"))
        assertEquals(0xFF12AB45.toInt(), pluginContentArgb("#12aB45"))
        assertEquals(null, pluginContentArgb("#0012ab45"))
        assertEquals(null, pluginContentArgb("not-a-color"))
    }

    @Test
    fun contrastCorrectionUsesTheActualLightAndDarkSurface() {
        assertEquals(21f, pluginViewContrast(Color.Black, Color.White), 0.01f)
        val light = pluginViewReadableColor(Color.Yellow, Color.White)
        val dark = pluginViewReadableColor(Color.Blue, Color.Black)
        assertTrue(pluginViewContrast(light, Color.White) >= 4.5f)
        assertTrue(pluginViewContrast(dark, Color.Black) >= 4.5f)
        val custom = Color(0xFF003355)
        assertEquals(custom, pluginViewReadableColor(custom, Color.White))
    }

    @Test
    fun restrictedTextPreservesStrongCodeAndLabelsWithoutClickAnnotations() {
        val rich = pluginViewRestrictedText("**Strong** `code` [Label](https://example.test) ![Image](asset:a.png)")
        assertEquals("Strong code Label Image", rich.text)
        assertEquals(2, rich.spanStyles.size)
        assertTrue(rich.getStringAnnotations(0, rich.length).isEmpty())
        assertEquals("Unclosed **marker", pluginViewRestrictedText("Unclosed **marker").text)
    }
}
