package io.github.mangi.eta.agent.plugin

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSurfaceSettingsTest {
    private val surfaces = listOf("message.actions", "composer.strip", "panels", "composer.tools", "session.actions", "turn.note")

    @Test
    fun everyBalanceSurfaceHasAnIndependentSwitchWithoutChangingItsRegistration() {
        val original = entry()
        assertEquals(surfaces, original.registeredSurfaces())
        for (surface in surfaces) {
            val updated = original.copy(disabledSurfaces = setOf(surface))
            assertFalse(updated.isSurfaceEnabled(surface))
            assertTrue(updated.contributions(surface).isEmpty())
            assertEquals(1, updated.registeredContributions(surface).size)
            assertEquals(surfaces, updated.registeredSurfaces())
            for (other in surfaces - surface) {
                assertTrue(updated.isSurfaceEnabled(other))
                assertEquals(1, updated.contributions(other).size)
            }
            assertEquals(original.native.toString(), updated.native.toString())
            assertEquals(original.generation, updated.generation)
        }
    }

    @Test
    fun disablingEverySurfaceKeepsTheRegisteredPluginAndItsSwitchesAvailable() {
        val disabled = entry().copy(disabledSurfaces = surfaces.toSet())
        assertTrue(surfaces.all { disabled.contributions(it).isEmpty() })
        assertEquals(surfaces, disabled.registeredSurfaces())
        assertTrue(disabled.hasRegistrations())
        val stopped = disabled.copy(enabled = false)
        assertEquals(surfaces, stopped.registeredSurfaces())
        assertTrue(surfaces.all { stopped.contributions(it).isEmpty() })
        val restored = disabled.copy(disabledSurfaces = disabled.disabledSurfaces - "panels")
        assertEquals(1, restored.contributions("panels").size)
        assertTrue((surfaces - "panels").all { restored.contributions(it).isEmpty() })
    }

    @Test
    fun surfacePreferencesPersistAcrossRestoreReloadAndVersionUpdates() {
        val original = entry().copy(disabledSurfaces = setOf("panels", "turn.note", "future.surface"))
        val record = PluginRecord(original, UUID.randomUUID().toString(), true, false, JSONObject())
        val restored = PluginRecord.decode(JSONObject(record.encode().toString())).entry
        assertEquals(original.disabledSurfaces, restored.disabledSurfaces)
        assertFalse(restored.enabled)
        val reloaded = restored.copy(enabled = true, generation = 17, native = original.native)
        assertTrue(reloaded.contributions("panels").isEmpty())
        assertTrue(reloaded.contributions("turn.note").isEmpty())
        assertEquals(1, reloaded.contributions("composer.strip").size)
        val updated = reloaded.copy(version = "2.0.0", generation = 18)
        assertEquals(original.disabledSurfaces, updated.disabledSurfaces)
        val legacy = PluginRecord.decode(record.encode().apply { remove("disabledSurfaces") }).entry
        assertTrue(legacy.disabledSurfaces.isEmpty())
        assertTrue(surfaces.all(legacy::isSurfaceEnabled))
    }

    @Test
    fun unfilteredRegistrationStillRequiresReadinessBackendAndNegotiatedFeatures() {
        val plugin = entry()
        val contributes = plugin.native.getJSONObject("contributes")
        contributes.put("files.actions", JSONArray().put(JSONObject().put("id", "files").put("ready", true).put("requires", JSONArray(listOf("files")))))
        contributes.put("diff.actions", JSONArray().put(JSONObject().put("id", "diff").put("ready", false)))
        contributes.put("artifacts.actions", JSONArray().put(JSONObject().put("id", "artifact").put("ready", true).put("backends", JSONArray(listOf("external")))))
        contributes.put("overlays", JSONArray().put(JSONObject().put("id", "overlay-definition").put("ready", true)))
        assertEquals(surfaces, plugin.registeredSurfaces())
        assertTrue(plugin.registeredContributions("files.actions").isEmpty())
        assertEquals(surfaces + "files.actions", plugin.copy(features = setOf("files")).registeredSurfaces())
        assertTrue(plugin.copy(native = JSONObject().put("state", "failed")).registeredSurfaces().isEmpty())
    }

    private fun entry(): PluginEntry {
        val contributes = JSONObject()
        for (surface in surfaces) contributes.put(surface, JSONArray().put(JSONObject().put("id", surface).put("ready", true)))
        return PluginEntry("balance", "1.0.0", "Balance", enabled = true, generation = 16,
            native = JSONObject().put("state", "ok").put("contributes", contributes))
    }
}
