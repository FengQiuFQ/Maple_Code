package io.github.mangi.eta.ui.components.plugin

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PluginChatBannerModelsTest {
    @Test
    fun bannerKeepsTheWholeBodyAndNoteWithLiveIconToneAndActions() {
        val body = "本会话上下文 ≈ 81.1k token · 刚刚使用 · 若缓存失效约 0.16 元\n第二行"
        val note = "新开约 0.002 元 · 高峰价"
        val banner = pluginChatBanner(JSONObject().put("icon", "info"), JSONObject()
            .put("text", body).put("note", note).put("icon", "wallet").put("tone", "warn")
            .put("actions", JSONArray("""[{"id":"open","label":"新开会话"},{"id":"dismiss","label":"知道了"}]""")))!!
        assertEquals(body, banner.text)
        assertEquals(note, banner.note)
        assertEquals("wallet", banner.icon)
        assertEquals("warn", banner.tone)
        assertEquals(listOf(PluginChatBannerAction("open", "新开会话"), PluginChatBannerAction("dismiss", "知道了")), banner.actions)
    }

    @Test
    fun absentOrDismissedLiveDataNeverFallsBackToManifestText() {
        val item = JSONObject().put("text", "Static placeholder")
        assertNull(pluginChatBanner(item, null))
        assertNull(pluginChatBanner(item, JSONObject()))
        assertNull(pluginChatBanner(item, JSONObject().put("text", "  ")))
        assertNull(pluginChatBanner(item, JSONObject().put("text", JSONObject.NULL)))
    }

    @Test
    fun actionIdsStayDistinctAndMalformedActionsNeverGetAButton() {
        val banner = pluginChatBanner(JSONObject().put("icon", "wallet"), JSONObject().put("text", "Context")
            .put("actions", JSONArray("""[
                {"id":"open","label":"New"},{"id":"open","label":"Duplicate"},
                {"id":"bad/id","label":"Bad"},{"id":"empty","label":" "},{"id":"dismiss","label":"Dismiss"}
            ]""")))!!
        assertEquals("wallet", banner.icon)
        assertEquals(listOf("open", "dismiss"), banner.actions.map { it.id })
    }
}
