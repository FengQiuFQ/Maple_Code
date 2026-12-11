package io.github.mangi.eta.ui.components.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class AppContextPromptCodecTest {
    private val wechat = AttachedApp("WeChat", "com.tencent.mm", "8.0.50", 2580)
    private val notes = AttachedApp("Notes\nApp", "com.example.notes", "", 7)

    @Test
    fun roundTripKeepsRequestAndAppsInOrder() {
        val text = AppContextPromptCodec.append("Why does it crash?", listOf(wechat, notes))
        val parsed = AppContextPromptCodec.parse(text)
        assertEquals("Why does it crash?", parsed.request)
        assertEquals(listOf(wechat, notes.copy(label = "Notes App")), parsed.apps)
    }

    @Test
    fun phoneControlBlockRoundTripsAfterApps() {
        val text = AppContextPromptCodec.append("Open settings", listOf(wechat), phoneControl = true)
        val parsed = AppContextPromptCodec.parse(text)
        assertEquals("Open settings", parsed.request)
        assertEquals(listOf(wechat), parsed.apps)
        assertEquals(true, parsed.phoneControl)
        assertEquals(false, AppContextPromptCodec.parse(AppContextPromptCodec.append("Open settings", listOf(wechat))).phoneControl)
    }

    @Test
    fun appsOnlyAndPlainTextAreHandled() {
        val parsed = AppContextPromptCodec.parse(AppContextPromptCodec.append("", listOf(wechat)))
        assertEquals("", parsed.request)
        assertEquals(listOf(wechat), parsed.apps)
        assertEquals(AppContextPromptCodec.Parsed("hello", emptyList()), AppContextPromptCodec.parse("hello"))
        assertEquals("hello", AppContextPromptCodec.append("hello", emptyList()))
    }
}
