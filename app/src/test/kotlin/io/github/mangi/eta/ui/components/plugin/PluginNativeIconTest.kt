package io.github.mangi.eta.ui.components.plugin

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.ToggleOn
import io.github.mangi.eta.agent.plugin.PluginEntry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PluginNativeIconTest {
    @Test
    fun everyUpstreamProtocolNameResolves() {
        // Snapshot of native_icons.dart and ui_config_icons.dart in the audited upstream.
        val names = """
            account add agent alarm announcement archive article audio automation badge bell bolt book bookmark bot
            browser bug calendar camera chart chat chats check clear clock cloud code coin collapse color command
            community computer copy delete diagram diff discord document done download downloads edit error expand
            external favorite featured feedback file flag folder folder-open fork forum gallery generate-image
            generate-video globe goal group heart history home image info invite job lightbulb link list mail mention
            menu mic model money more music note notification palette panel paste pause pdf pending pet phone pin
            plan play play-video plugin poll power puzzle qq qr question quote reaction read refresh regenerate
            reminder remove repeat replay reply restart retry robot running save schedule school search select-text
            send server settings share sidebar skill slides sparkle speaker star stop storage success summary table
            team telegram terminal text text-size theme time timezone tip today todo tool trajectory translate travel
            user video video-file wallet warning web web-search wechat workflow workspace wrench write zip
        """.trimIndent().split(Regex("\\s+"))
        assertEquals(162, names.size)
        names.forEach { assertNotNull("Missing upstream icon: $it", pluginNativeIcon(it)) }
    }

    @Test
    fun realPackageCompatibilityNamesResolveToTheirMeaning() {
        assertEquals(Icons.Rounded.Add, pluginNativeIcon("plus"))
        assertEquals(Icons.AutoMirrored.Rounded.Label, pluginNativeIcon("tag"))
        assertEquals(Icons.AutoMirrored.Rounded.Undo, pluginNativeIcon("undo"))
        assertEquals(Icons.Rounded.Inbox, pluginNativeIcon("inbox"))
        assertEquals(Icons.Rounded.ToggleOn, pluginNativeIcon("toggle"))
        assertEquals(pluginNativeIcon("delete"), pluginNativeIcon("trash"))
    }

    @Test
    fun differentProtocolMeaningsKeepDistinctGlyphs() {
        listOf("flag" to "warning", "paste" to "copy", "quote" to "copy", "pin" to "bookmark",
            "robot" to "sparkle", "model" to "robot", "computer" to "server", "audio" to "video",
            "settings" to "tool", "bot" to "agent", "repeat" to "replay").forEach { (first, second) ->
            assertNotEquals("$first and $second should be distinguishable", pluginNativeIcon(first), pluginNativeIcon(second))
        }
    }

    @Test
    fun unknownNamesLeaveCompactSurfacesTheirOwnFallback() {
        listOf(null, "", "unknown-icon-name").forEach { assertNull(pluginNativeIcon(it)) }
        assertEquals(Icons.Rounded.Extension, pluginViewIcon("unknown-icon-name"))
    }

    @Test
    fun targetGlyphFallsBackFromUnknownItemToNativeRootThenPackage() {
        val entry = PluginEntry(name = "icon-fixture", version = "1.0.0", title = "Icons",
            native = JSONObject().put("icon", "folder"), icon = "archive")
        val target = PluginTarget(entry, "composer.tools", JSONObject().put("icon", "copy"))
        assertEquals(pluginNativeIcon("copy"), pluginTargetIcon(target))
        assertEquals(pluginNativeIcon("folder"), pluginTargetIcon(target, "unknown-icon-name"))
        assertEquals(pluginNativeIcon("archive"), pluginTargetIcon(target.copy(
            entry = entry.copy(native = JSONObject().put("icon", "unknown-icon-name"))), "unknown-icon-name"))
        assertNull(pluginTargetIcon(target.copy(entry = entry.copy(native = JSONObject(), icon = "assets/icon.png")),
            "unknown-icon-name"))
    }
}
