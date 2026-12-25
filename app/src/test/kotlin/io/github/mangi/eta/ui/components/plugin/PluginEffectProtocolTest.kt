package io.github.mangi.eta.ui.components.plugin

import io.github.mangi.eta.agent.plugin.PluginEntry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PluginEffectProtocolTest {
    private val entry = PluginEntry("fixture", "1.0.0", "Fixture", enabled = true, generation = 7L)
    private fun target(surface: String = "composer.actions", session: String = "session-a") =
        PluginTarget(entry, surface, JSONObject().put("id", "action"), sessionId = session)

    @Test
    fun delayedResultIsBoundToPackageVersionGenerationAndConversation() {
        val target = target()
        assertTrue(pluginEffectCurrent(target, listOf(entry), "session-a"))
        assertFalse(pluginEffectCurrent(target, listOf(entry), "session-b"))
        assertFalse(pluginEffectCurrent(target, listOf(entry.copy(generation = 8)), "session-a"))
        assertFalse(pluginEffectCurrent(target, listOf(entry.copy(version = "2.0.0")), "session-a"))
        assertFalse(pluginEffectCurrent(target, listOf(entry.copy(enabled = false)), "session-a"))
        assertFalse(pluginEffectCurrent(target, listOf(entry.copy(error = "stopped")), "session-a"))
        assertFalse(pluginEffectCurrent(target, emptyList(), "session-a"))
        val disabledPanel = listOf(entry.copy(disabledSurfaces = setOf("panels")))
        assertFalse(pluginEffectCurrent(target("panels"), disabledPanel, "session-a"))
        assertTrue(pluginEffectCurrent(target, disabledPanel, "session-a"))
        assertTrue(pluginEffectCurrent(target(session = ""), listOf(entry), "session-b"))
    }

    @Test
    fun changingCatalogConsentInvalidatesAlreadyOpenPluginPanels() {
        val alias = entry.copy(name = "dsh-go-plugin-alias", version = "1.0.2", installedFrom = "")
        val granted = alias.copy(pluginCatalogEnabled = true)
        val panel = target("panels").copy(entry = granted)
        assertTrue(pluginEffectCurrent(panel, listOf(granted), "session-a"))
        assertFalse(pluginEffectCurrent(panel, listOf(alias), "session-a"))
        assertFalse(pluginEffectCurrent(panel.copy(entry = alias), listOf(granted), "session-a"))
    }

    @Test
    fun contextOnlyIncludesDeclaredFieldsForTheInitiatingSurface() {
        val declared = entry.copy(native = JSONObject().put("wants", JSONArray(listOf("draft", "clipboard", "message", "diff"))))
        assertEquals(listOf("draft", "clipboard"), pluginEffectWants(target().copy(entry = declared)))
        assertEquals(listOf("message"), pluginEffectWants(target("message.actions").copy(entry = declared)))
        assertEquals(listOf("diff"), pluginEffectWants(target("diff.actions").copy(entry = declared)))
        assertTrue(pluginEffectWants(target("panels").copy(entry = declared)).isEmpty())
        assertTrue(pluginEffectWants(target()).isEmpty())
    }

    @Test
    fun scopeUsesStableTargetIdsAndDropsUnrelatedExtraFields() {
        val scope = pluginEffectScope(target().copy(
            messageId = "message-a", turnId = "turn-a",
            extra = JSONObject().put("sessionId", "wrong-session").put("draft", "private")
                .put("scope", JSONObject().put("path", "src/Main.kt").put("cwd", "/workspace")
                    .put("sessionId", "also-wrong").put("token", "secret")),
        ))
        assertEquals("session-a", scope.getString("sessionId"))
        assertEquals("message-a", scope.getString("messageId"))
        assertEquals("turn-a", scope.getString("turnId"))
        assertEquals("src/Main.kt", scope.getString("path"))
        assertEquals("/workspace", scope.getString("cwd"))
        assertFalse(scope.has("token"))
        assertFalse(scope.has("draft"))
    }

    @Test
    fun utf8ContextLimitPreservesEmojiAndWholeCharacters() {
        assertEquals("中😀", pluginEffectContextText("中😀文", 7))
        assertEquals("中", pluginEffectContextText("中😀文", 6))
        assertEquals("", pluginEffectContextText("😀", 3))
        val long = "中😀".repeat(4_000)
        val capped = pluginEffectContextText(long)
        assertTrue(capped.toByteArray(Charsets.UTF_8).size <= 16_384)
        assertFalse(capped.last().isHighSurrogate())
    }

    @Test
    fun normalizedEffectsPreserveTextAndOpenParameters() {
        val result = pluginEffectList(JSONArray().put(JSONObject().put("copy", "line 1\n中文 😀"))
            .put(JSONObject().put("open", JSONObject().put("page", "panel:editor")
                .put("params", JSONObject().put("tab", "details")))))
        assertEquals("copy", result[0].getString("type"))
        assertEquals("line 1\n中文 😀", result[0].getString("text"))
        assertEquals("panel:editor", result[1].getString("page"))
        assertEquals("details", result[1].getJSONObject("params").getString("tab"))
    }

    @Test
    fun unsupportedAndMalformedEffectsDoNotBecomeSuccess() {
        expectFailure("unsupported-effect") { pluginEffectList(JSONObject().put("type", "audio")) }
        expectFailure("invalid-effect") { pluginEffectList(JSONArray().put("copy text")) }
        expectFailure("invalid-effect") { pluginEffectList(JSONObject().put("copy", "")) }
        expectFailure("too-many-effects") {
            pluginEffectList(JSONArray((0..4).map { JSONObject().put("toast", "message $it") }))
        }
    }

    @Test
    fun linkEffectsRequireAnActualHttpsHostAndNoEmbeddedCredentials() {
        assertEquals(1, pluginEffectList(JSONObject().put("link", "https://example.com/a?q=1")).size)
        listOf("file:///data/sample", "javascript:alert(1)", "https:/missing-host", "https://user:pass@example.com/").forEach {
            expectFailure("invalid-effect") { pluginEffectList(JSONObject().put("link", it)) }
        }
    }

    @Test
    fun commandNamesAndPermissionChangesAreValidatedBeforeDispatch() {
        assertEquals("fixture.run", pluginEffectList(JSONObject().put("command", "fixture.run")).single().getString("name"))
        listOf("permission", "/permission", "bad command", "").forEach {
            expectFailure("invalid-effect") { pluginEffectList(JSONObject().put("command", it)) }
        }
    }

    @Test
    fun overlayEffectsRequireAValidLeaseAndDeclaredResourceIdentity() {
        val effect = JSONObject().put("type", "overlay").put("op", "show")
            .put("id", "status").put("instance", "current").put("lease", "a".repeat(32))
        assertEquals("overlay", pluginEffectList(effect).single().getString("type"))
        expectFailure("invalid-effect") { pluginEffectList(JSONObject(effect.toString()).put("lease", "expired")) }
        expectFailure("invalid-effect") { pluginEffectList(JSONObject(effect.toString()).put("op", "execute")) }
        expectFailure("invalid-effect") { pluginEffectList(JSONObject(effect.toString()).put("id", "../status")) }
    }

    @Test
    fun mergePatchDeletesNestedKeysReplacesArraysAndLeavesInputsUntouched() {
        val original = JSONObject("""{"profile":{"name":"Maple","old":1},"items":[1,2],"remove":true}""")
        val patch = JSONObject("""{"profile":{"old":null,"saved":true},"items":[3],"remove":null}""")
        val merged = pluginEffectMerge(original, patch)
        assertEquals("Maple", merged.getJSONObject("profile").getString("name"))
        assertTrue(merged.getJSONObject("profile").getBoolean("saved"))
        assertFalse(merged.getJSONObject("profile").has("old"))
        assertEquals("[3]", merged.getJSONArray("items").toString())
        assertFalse(merged.has("remove"))
        assertTrue(original.has("remove"))
        assertEquals(1, original.getJSONObject("profile").getInt("old"))
        assertTrue(patch.getJSONObject("profile").isNull("old"))
    }

    @Test
    fun immediatePatchSurvivesFeedSnapshotUntilTheRevisionChanges() {
        val initial = PluginPanelSnapshot(JSONObject().put("type", "metric"), JSONObject().put("value", 40), "epoch.1", true)
        val patched = initial.patch(JSONObject().put("value", 65))
        val stale = patched.update(JSONObject().put("data", JSONObject().put("value", 40)).put("rev", "epoch.1"))!!
        assertEquals(65, stale.data.getInt("value"))
        assertTrue(stale.awaitingPatch)
        val acknowledged = stale.update(JSONObject().put("data", JSONObject().put("value", 65)).put("rev", "epoch.2"))!!
        assertEquals(65, acknowledged.data.getInt("value"))
        assertFalse(acknowledged.awaitingPatch)
        assertEquals("epoch.2", acknowledged.rev)
    }

    @Test
    fun streamedDeltaWithTheWrongBaseRequestsAFullSnapshot() {
        val snapshot = PluginPanelSnapshot(JSONObject(), JSONObject().put("count", 3), "epoch.3", true)
        val wrong = JSONObject().put("t", "patch").put("base", "epoch.2").put("rev", "epoch.4")
            .put("merge", JSONObject().put("count", 4))
        assertNull(snapshot.update(wrong))
        val matching = JSONObject(wrong.toString()).put("base", "epoch.3")
        assertEquals(4, snapshot.update(matching)!!.data.getInt("count"))
    }

    @Test
    fun fullSnapshotsOrderSequenceNumbersNumericallyWithinAnEpoch() {
        val snapshot = PluginPanelSnapshot(JSONObject(), JSONObject().put("value", 10), "epoch.10", true)
        val old = snapshot.update(JSONObject().put("rev", "epoch.9").put("data", JSONObject().put("value", 9)))!!
        assertEquals(10, old.data.getInt("value"))
        val restarted = snapshot.update(JSONObject().put("rev", "new-epoch.1").put("data", JSONObject().put("value", 1)))!!
        assertEquals(1, restarted.data.getInt("value"))
    }

    @Test
    fun terminalInsertionRemovesOneEndingAndNeverIncludesAnExecutionCharacter() {
        assertEquals("pwd", pluginEffectTerminalText(" pwd \r\n"))
        listOf("pwd\nwhoami", "pwd\n\r\n", "pwd\u001b[31m", "pwd\u2028whoami", " ", "x".repeat(513)).forEach {
            expectFailure("terminal-input") { pluginEffectTerminalText(it) }
        }
    }

    private fun expectFailure(code: String, block: () -> Unit) {
        try {
            block()
            fail("Expected $code")
        } catch (failure: PluginEffectFailure) {
            assertEquals(code, failure.code)
        }
    }
}
