package io.github.mangi.eta.agent.plugin

import java.io.File
import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginRegistryTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun persistedRecordRestoresIntentNotASyntheticRunningPlugin() {
        val original = PluginRecord(
            PluginEntry("test", "1.2.3", "Test", enabled = true, generation = 2,
                tools = listOf(JSONObject().put("name", "echo"))),
            UUID.randomUUID().toString(), true, false, JSONObject().put("mode", "manual"),
        )
        val restored = PluginRecord.decode(JSONObject(original.encode().toString()))
        assertTrue(restored.active)
        assertFalse(restored.entry.enabled)
        assertEquals(0L, restored.entry.generation)
        assertTrue(restored.entry.tools.isEmpty())
        assertEquals("manual", restored.settings.getString("mode"))
        assertThrows(IllegalArgumentException::class.java) { original.copy(directory = "../other") }
    }

    @Test
    fun fileGuardsAreRegisteredWithoutGrantingAccessToRegularChatTools() {
        val entry = PluginEntry("guard", "1", "Guard", enabled = true, generation = 7, registeredToolGuards = 2)
        assertTrue(entry.hasRegistrations())
        assertEquals(listOf("fileGuard"), entry.registeredSwitches())
        assertFalse(entry.fileGuardEnabled)
        assertFalse(entry.isSurfaceEnabled("fileGuard"))
        assertFalse(entry.copy(disabledSurfaces = emptySet()).isSurfaceEnabled("fileGuard"))
        assertFalse(entry.copy(registeredToolGuards = 0).hasRegistrations())
        assertTrue(entry.copy(registeredToolGuards = 0).registeredSwitches().isEmpty())

        val record = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject())
        val granted = record.withSurfaceEnabled(entry, "fileGuard", true)!!
        assertTrue(granted.entry.fileGuardEnabled)
        assertEquals(2, granted.entry.registeredToolGuards)
        assertEquals(record.entry.disabledSurfaces, granted.entry.disabledSurfaces)
        assertFalse(granted.withSurfaceEnabled(granted.entry, "fileGuard", false)!!.entry.fileGuardEnabled)
    }

    @Test
    fun fileGuardConsentRestoresOnlyForTheSameInstallationWithoutRestoringRegistrations() {
        val entry = PluginEntry("guard", "1", "Guard", enabled = true, generation = 7,
            registeredToolGuards = 2, fileGuardEnabled = true)
        val record = PluginRecord(entry, UUID.randomUUID().toString(), true, true, JSONObject())
        val restored = PluginRecord.decode(JSONObject(record.encode().toString()))
        assertTrue(restored.entry.fileGuardEnabled)
        assertFalse(restored.entry.enabled)
        assertEquals(0L, restored.entry.generation)
        assertEquals(0, restored.entry.registeredToolGuards)
        assertTrue(restored.entry.registeredSwitches().isEmpty())
        assertFalse(restored.entry.hasRegistrations())
        assertTrue(PluginRecord.decode(restored.encode()).entry.fileGuardEnabled)

        val old = record.encode().apply { remove("fileGuardGrant") }
        assertFalse(PluginRecord.decode(old).entry.fileGuardEnabled)
        assertFalse(PluginRecord.decode(old.put("fileGuardEnabled", true)).entry.fileGuardEnabled)
        assertFalse(PluginRecord.decode(record.encode().put("fileGuardGrant", true)).entry.fileGuardEnabled)
        assertFalse(PluginRecord.decode(record.encode().put("fileGuardGrant", JSONObject())).entry.fileGuardEnabled)
    }

    @Test
    fun fileGuardConsentDoesNotCrossInstallationVersionOrSourceBoundaries() {
        val record = PluginRecord(PluginEntry("guard", "1", "Guard", fileGuardEnabled = true),
            UUID.randomUUID().toString(), true, false, JSONObject())
        for ((key, replacement) in listOf(
            "directory" to UUID.randomUUID().toString(), "name" to "another", "version" to "2",
            "marketSource" to "https://other.test/", "local" to true,
        )) {
            assertFalse(key, PluginRecord.decode(record.encode().put(key, replacement)).entry.fileGuardEnabled)
        }
        val replacement = PluginEntry("guard", "1", "Guard", disabledSurfaces = record.entry.disabledSurfaces)
        val reinstalled = PluginRecord(replacement, UUID.randomUUID().toString(), true, false, record.settings)
        assertFalse(reinstalled.entry.fileGuardEnabled)
        assertFalse(PluginRecord.decode(reinstalled.encode()).entry.fileGuardEnabled)
        assertFalse(reinstalled.encode().has("fileGuardGrant"))
    }

    @Test
    fun oldPluginDetailsCannotGrantFileGuardAccessToANewInstance() {
        val old = PluginEntry("guard", "1", "Guard", enabled = true, generation = 7, registeredToolGuards = 1)
        val fresh = old.copy(generation = 8)
        val record = PluginRecord(fresh, UUID.randomUUID().toString(), true, true, JSONObject())
        assertNull(record.withSurfaceEnabled(old, "fileGuard", true))
        assertFalse(record.entry.fileGuardEnabled)
        assertTrue(record.withSurfaceEnabled(fresh, "fileGuard", true)!!.entry.fileGuardEnabled)
        assertNull(record.copy(entry = fresh.copy(registeredToolGuards = 0))
            .withSurfaceEnabled(fresh, "fileGuard", true))
        val stopped = fresh.copy(enabled = false, generation = 0)
        assertNull(record.copy(entry = stopped).withSurfaceEnabled(stopped, "fileGuard", true))
        assertNull(record.withSurfaceEnabled(fresh.copy(name = "another"), "fileGuard", true))
        assertNull(record.withSurfaceEnabled(fresh.copy(version = "2"), "fileGuard", true))
        assertNull(record.withSurfaceEnabled(fresh.copy(installedFrom = "https://other.test/"), "fileGuard", true))
    }

    @Test
    fun onlyThePinnedOfficialBatchArchiveSupportsModelText() {
        val entry = modelTextEntry()
        assertTrue(entry.supportsModelText)
        assertFalse(entry.copy(name = "other").supportsModelText)
        assertFalse(entry.copy(version = "1.0.2").supportsModelText)
        assertFalse(entry.copy(installedFrom = null).supportsModelText)
        assertFalse(entry.copy(installedFrom = "https://other.test/").supportsModelText)
    }

    @Test
    fun registeredBatchPanelDoesNotGrantModelTextWithoutConsent() {
        val entry = modelTextEntry()
        assertEquals(listOf("panels", "modelText"), entry.registeredSwitches())
        assertFalse(entry.modelTextEnabled)
        assertFalse(entry.isSurfaceEnabled("modelText"))
        assertFalse(entry.matchesModelText(entry))
        assertFalse(entry.copy(disabledSurfaces = emptySet()).isSurfaceEnabled("modelText"))

        val record = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject())
        val granted = record.withSurfaceEnabled(entry, "modelText", true)!!
        assertTrue(granted.entry.modelTextEnabled)
        assertTrue(granted.entry.isSurfaceEnabled("modelText"))
        assertEquals(entry.disabledSurfaces, granted.entry.disabledSurfaces)
        assertEquals(entry.native, granted.entry.native)
        assertFalse(granted.withSurfaceEnabled(granted.entry, "modelText", false)!!.entry.modelTextEnabled)
    }

    @Test
    fun modelTextConsentRestoresOnlyForTheSameInstallationWithoutRestoringRegistrations() {
        val entry = modelTextEntry().copy(modelTextEnabled = true)
        val record = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject())
        val restored = PluginRecord.decode(JSONObject(record.encode().toString()))
        assertTrue(restored.entry.modelTextEnabled)
        assertFalse(restored.entry.enabled)
        assertEquals(0L, restored.entry.generation)
        assertTrue(restored.entry.registeredSwitches().isEmpty())
        assertFalse(restored.entry.hasRegistrations())
        assertFalse(restored.entry.matchesModelText(entry))
        assertTrue(PluginRecord.decode(restored.encode()).entry.modelTextEnabled)

        val old = record.encode().apply { remove("modelTextGrant") }
        assertFalse(PluginRecord.decode(old).entry.modelTextEnabled)
        assertFalse(PluginRecord.decode(old.put("modelTextEnabled", true)).entry.modelTextEnabled)
        assertFalse(PluginRecord.decode(record.encode().put("modelTextGrant", true)).entry.modelTextEnabled)
        assertFalse(PluginRecord.decode(record.encode().put("modelTextGrant", JSONObject())).entry.modelTextEnabled)
        for (key in listOf("directory", "name", "version", "local", "marketSource")) {
            val missingIdentity = record.encode()
            missingIdentity.getJSONObject("modelTextGrant").remove(key)
            assertFalse(key, PluginRecord.decode(missingIdentity).entry.modelTextEnabled)
        }
    }

    @Test
    fun modelTextConsentDoesNotCrossInstallationVersionOrSourceBoundaries() {
        val record = PluginRecord(modelTextEntry().copy(modelTextEnabled = true),
            UUID.randomUUID().toString(), true, false, JSONObject())
        for ((key, replacement) in listOf(
            "directory" to UUID.randomUUID().toString(), "name" to "another", "version" to "1.0.2",
            "marketSource" to "https://other.test/", "local" to true,
        )) {
            assertFalse(key, PluginRecord.decode(record.encode().put(key, replacement)).entry.modelTextEnabled)
        }
        val reinstalled = PluginRecord(modelTextEntry(), UUID.randomUUID().toString(), true, false, record.settings)
        assertFalse(reinstalled.entry.modelTextEnabled)
        assertFalse(PluginRecord.decode(reinstalled.encode()).entry.modelTextEnabled)
        assertFalse(reinstalled.encode().has("modelTextGrant"))
    }

    @Test
    fun modelTextSwitchRequiresARunningReadyBatchPanel() {
        val entry = modelTextEntry()
        for (unavailable in listOf(
            entry.copy(enabled = false), entry.copy(generation = 0), entry.copy(generation = -1),
            entry.copy(error = "failed"), entry.copy(native = JSONObject()),
            entry.copy(name = "other"), entry.copy(version = "1.0.2"), entry.copy(installedFrom = null),
        )) {
            assertFalse(unavailable.toString(), "modelText" in unavailable.registeredSwitches())
        }
        for (native in listOf(
            """{"state":"failed","contributes":{"panels":[{"id":"batch","ready":true}]}}""",
            """{"contributes":{"panels":[{"id":"other","ready":true}]}}""",
            """{"contributes":{"panels":[{"id":"batch","ready":false}]}}""",
            """{"contributes":{"panels":[{"id":"batch","ready":true,"backends":["other"]}]}}""",
            """{"contributes":{"panels":[{"id":"batch","ready":true,"requires":["missing"]}]}}""",
        )) {
            assertFalse(native, "modelText" in entry.copy(native = JSONObject(native)).registeredSwitches())
        }
    }

    @Test
    fun oldPluginDetailsCannotGrantModelTextToANewInstance() {
        val old = modelTextEntry()
        val fresh = old.copy(generation = old.generation + 1)
        val record = PluginRecord(fresh, UUID.randomUUID().toString(), true, false, JSONObject())
        assertNull(record.withSurfaceEnabled(old, "modelText", true))
        assertFalse(record.entry.modelTextEnabled)
        assertTrue(record.withSurfaceEnabled(fresh, "modelText", true)!!.entry.modelTextEnabled)
        assertNull(record.copy(active = false).withSurfaceEnabled(fresh, "modelText", true))
        for (changed in listOf(
            fresh.copy(name = "other"), fresh.copy(version = "1.0.2"),
            fresh.copy(installedFrom = "https://other.test/"),
        )) {
            assertNull(record.withSurfaceEnabled(changed, "modelText", true))
        }
        for (unavailable in listOf(
            fresh.copy(enabled = false), fresh.copy(generation = 0), fresh.copy(error = "failed"),
            fresh.copy(native = JSONObject()),
        )) {
            assertNull(record.copy(entry = unavailable).withSurfaceEnabled(unavailable, "modelText", true))
        }
    }

    @Test
    fun modelTextUsesCurrentConsentAndOnlyChecksTheOpenedPanelsIdentity() {
        val opened = modelTextEntry()
        val granted = opened.copy(modelTextEnabled = true)
        assertTrue(granted.matchesModelText(opened))
        assertTrue(granted.matchesModelText(opened.copy(enabled = false, error = "old", native = JSONObject())))
        assertFalse(opened.matchesModelText(granted))
        for (replaced in listOf(
            opened.copy(name = "other"), opened.copy(version = "1.0.2"),
            opened.copy(installedFrom = "https://other.test/"), opened.copy(installedFrom = null),
            opened.copy(generation = opened.generation + 1),
        )) {
            assertFalse(replaced.toString(), granted.matchesModelText(replaced))
        }
    }

    @Test
    fun modelTextStopsWhenTheCurrentPluginOrBatchPanelIsUnavailable() {
        val entry = modelTextEntry().copy(modelTextEnabled = true)
        assertTrue(entry.matchesModelText(entry))
        assertTrue(entry.copy(disabledSurfaces = setOf("settings.items")).matchesModelText(entry))
        for (unavailable in listOf(
            entry.copy(enabled = false), entry.copy(generation = 0), entry.copy(error = "failed"),
            entry.copy(modelTextEnabled = false), entry.copy(disabledSurfaces = setOf("panels")),
            entry.copy(native = JSONObject()),
            entry.copy(native = JSONObject("""{"contributes":{"panels":[{"id":"other","ready":true}]}}""")),
            entry.copy(native = JSONObject("""{"contributes":{"panels":[{"id":"batch","ready":false}]}}""")),
        )) {
            assertFalse(unavailable.toString(), unavailable.matchesModelText(entry))
        }
    }

    @Test
    fun onlyThePinnedOfficialPromptRewriterSupportsDraftRewrite() {
        val entry = draftRewriteEntry()
        assertTrue(entry.supportsDraftRewrite)
        assertTrue(entry.supportsModelText)
        for (other in listOf(
            entry.copy(name = "other"), entry.copy(version = "1.13.0"), entry.copy(version = "1.14.1"),
            entry.copy(version = "1.14.0+build"), entry.copy(installedFrom = null),
            entry.copy(installedFrom = "https://other.test/"),
        )) {
            assertFalse(other.toString(), other.supportsDraftRewrite)
            assertFalse(other.toString(), other.supportsModelText)
        }
        assertFalse(modelTextEntry().supportsDraftRewrite)
        assertTrue(modelTextEntry().supportsModelText)
    }

    @Test
    fun draftRewriteConsentDefaultsOffPersistsAndCanBeRevoked() {
        val entry = draftRewriteEntry()
        assertEquals(listOf("composer.actions", "modelText"), entry.registeredSwitches())
        assertFalse(entry.modelTextEnabled)
        assertFalse(entry.matchesModelText(entry))
        val record = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject())
        val granted = record.withSurfaceEnabled(entry, "modelText", true)!!
        assertTrue(granted.entry.matchesModelText(entry))
        assertEquals(entry.disabledSurfaces, granted.entry.disabledSurfaces)
        val restored = PluginRecord.decode(JSONObject(granted.encode().toString()))
        assertTrue(restored.entry.modelTextEnabled)
        assertFalse(restored.entry.enabled)
        assertEquals(0L, restored.entry.generation)
        assertTrue(restored.entry.registeredSwitches().isEmpty())
        assertFalse(restored.entry.matchesModelText(entry))
        val reactivated = restored.entry.copy(enabled = true, generation = 8, installedFrom = "", native = entry.native)
        assertTrue(reactivated.matchesModelText(reactivated))
        assertFalse(reactivated.matchesModelText(entry))
        val revoked = granted.withSurfaceEnabled(granted.entry, "modelText", false)!!
        assertFalse(revoked.entry.modelTextEnabled)
        assertFalse(revoked.entry.matchesModelText(granted.entry))
        assertFalse(revoked.encode().has("modelTextGrant"))
        assertFalse(PluginRecord.decode(revoked.encode()).entry.modelTextEnabled)
    }

    @Test
    fun draftRewriteConsentDoesNotCrossInstallationIdentityOrLegacySettings() {
        val record = PluginRecord(draftRewriteEntry().copy(modelTextEnabled = true),
            UUID.randomUUID().toString(), true, false, JSONObject())
        for ((key, replacement) in listOf(
            "directory" to UUID.randomUUID().toString(), "name" to "another", "version" to "1.14.1",
            "marketSource" to "https://other.test/", "local" to true,
        )) {
            assertFalse(key, PluginRecord.decode(record.encode().put(key, replacement)).entry.modelTextEnabled)
        }
        val legacy = record.encode().apply { remove("modelTextGrant") }.put("modelTextEnabled", true)
        assertFalse(PluginRecord.decode(legacy).entry.modelTextEnabled)
        assertFalse(PluginRecord.decode(record.encode().put("modelTextGrant", JSONObject())).entry.modelTextEnabled)
        val replacement = PluginRecord(draftRewriteEntry(), UUID.randomUUID().toString(), true, false, record.settings)
        assertFalse(replacement.entry.modelTextEnabled)
        assertFalse(PluginRecord.decode(replacement.encode()).entry.modelTextEnabled)
    }

    @Test
    fun draftRewriteSwitchRequiresItsRunningReadyNativeAction() {
        val entry = draftRewriteEntry().copy(modelTextEnabled = true)
        for (unavailable in listOf(
            entry.copy(enabled = false), entry.copy(generation = 0), entry.copy(generation = -1),
            entry.copy(error = "failed"), entry.copy(native = JSONObject()),
        )) {
            assertFalse(unavailable.toString(), "modelText" in unavailable.registeredSwitches())
            assertFalse(unavailable.toString(), unavailable.matchesModelText(entry))
        }
        for (native in listOf(
            """{"state":"failed","contributes":{"composer.actions":[{"id":"rewrite-draft","ready":true}]}}""",
            """{"contributes":{"composer.actions":[{"id":"other","ready":true}]}}""",
            """{"contributes":{"composer.actions":[{"id":"rewrite-draft","ready":false}]}}""",
            """{"contributes":{"composer.actions":[{"id":"rewrite-draft","ready":true,"backends":["other"]}]}}""",
            """{"contributes":{"composer.actions":[{"id":"rewrite-draft","ready":true,"requires":["missing"]}]}}""",
        )) {
            val unavailable = entry.copy(native = JSONObject(native))
            assertFalse(native, "modelText" in unavailable.registeredSwitches())
            assertFalse(native, unavailable.matchesModelText(entry))
        }
    }

    @Test
    fun draftRewriteStopsWhenComposerActionsAreTurnedOffAndStillAllowsRevocation() {
        val entry = draftRewriteEntry().copy(modelTextEnabled = true)
        val record = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject())
        val hidden = record.withSurfaceEnabled(entry, "composer.actions", false)!!
        assertFalse(hidden.entry.matchesModelText(entry))
        assertTrue("modelText" in hidden.entry.registeredSwitches())
        assertTrue(PluginRecord.decode(hidden.encode()).entry.modelTextEnabled)
        assertEquals(setOf("composer.actions"), PluginRecord.decode(hidden.encode()).entry.disabledSurfaces)
        assertFalse(hidden.withSurfaceEnabled(hidden.entry, "modelText", false)!!.entry.modelTextEnabled)
        val shown = hidden.withSurfaceEnabled(hidden.entry, "composer.actions", true)!!
        assertTrue(shown.entry.matchesModelText(entry))
        assertTrue(entry.copy(disabledSurfaces = setOf("panels")).matchesModelText(entry))
    }

    @Test
    fun draftRewriteChecksCurrentConsentAndTheExpectedInstallationGeneration() {
        val opened = draftRewriteEntry()
        val current = opened.copy(modelTextEnabled = true)
        assertTrue(current.matchesModelText(opened))
        assertTrue(current.matchesModelText(opened.copy(enabled = false, error = "old", native = JSONObject())))
        assertFalse(opened.matchesModelText(current))
        for (changed in listOf(
            opened.copy(name = "other"), opened.copy(version = "1.14.1"),
            opened.copy(installedFrom = null), opened.copy(installedFrom = "https://other.test/"),
            opened.copy(generation = opened.generation + 1),
        )) {
            assertFalse(changed.toString(), current.matchesModelText(changed))
        }
    }

    @Test
    fun batchAndDraftRewriteNeverSubstituteEachOthersNativeSurface() {
        val batch = modelTextEntry().copy(modelTextEnabled = true)
        val rewrite = draftRewriteEntry().copy(modelTextEnabled = true)
        assertTrue(batch.matchesModelText(batch))
        assertTrue(rewrite.matchesModelText(rewrite))
        assertFalse(batch.matchesModelText(rewrite))
        assertFalse(rewrite.matchesModelText(batch))
        for (mismatched in listOf(
            rewrite.copy(native = batch.native), batch.copy(native = rewrite.native),
            rewrite.copy(native = JSONObject("""{"contributes":{"panels":[{"id":"rewrite-draft","ready":true}]}}""")),
            batch.copy(native = JSONObject("""{"contributes":{"composer.actions":[{"id":"batch","ready":true}]}}""")),
        )) {
            assertFalse(mismatched.toString(), "modelText" in mismatched.registeredSwitches())
            assertFalse(mismatched.toString(), mismatched.matchesModelText(mismatched))
        }
    }

    @Test
    fun staleOrInactiveDraftRewriteDetailsDoNotGrantModelAccess() {
        val opened = draftRewriteEntry()
        val current = opened.copy(generation = opened.generation + 1)
        val record = PluginRecord(current, UUID.randomUUID().toString(), true, false, JSONObject())
        assertNull(record.withSurfaceEnabled(opened, "modelText", true))
        assertNull(record.copy(active = false).withSurfaceEnabled(current, "modelText", true))
        for (changed in listOf(
            current.copy(version = "1.14.1"), current.copy(installedFrom = null),
            current.copy(installedFrom = "https://other.test/"), current.copy(name = "other"),
        )) {
            assertNull(record.withSurfaceEnabled(changed, "modelText", true))
        }
        for (unavailable in listOf(
            current.copy(enabled = false), current.copy(generation = 0), current.copy(error = "failed"),
            current.copy(native = modelTextEntry().native),
        )) {
            assertNull(record.copy(entry = unavailable).withSurfaceEnabled(unavailable, "modelText", true))
        }
        assertTrue(record.withSurfaceEnabled(current, "modelText", true)!!.entry.matchesModelText(current))
    }

    @Test
    fun onlyThePinnedOfficialSessionAdminOffersDirectoryAccessAndDefaultsOff() {
        val entry = sessionDirectoryEntry()
        assertTrue(entry.supportsSessionDirectory)
        assertFalse(entry.sessionDirectoryEnabled)
        assertFalse(entry.isSurfaceEnabled("sessionDirectory"))
        assertFalse(entry.matchesSessionDirectory(entry))
        assertEquals(listOf("sessionDirectory"), entry.registeredSwitches())
        for (other in listOf(
            entry.copy(name = "other"), entry.copy(version = "0.2.0"), entry.copy(version = "0.2.2"),
            entry.copy(version = "0.2.1+build"), entry.copy(installedFrom = null),
            entry.copy(installedFrom = "https://other.test/"),
        )) {
            assertFalse(other.toString(), other.supportsSessionDirectory)
            assertFalse(other.toString(), "sessionDirectory" in other.registeredSwitches())
        }
    }

    @Test
    fun sessionDirectoryConsentIsIndependentAndRevocationStopsOldSnapshots() {
        val entry = sessionDirectoryEntry()
        val record = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject())
        val granted = record.withSurfaceEnabled(entry, "sessionDirectory", true)!!
        assertTrue(granted.entry.sessionDirectoryEnabled)
        assertTrue(granted.entry.isSurfaceEnabled("sessionDirectory"))
        assertTrue(granted.entry.matchesSessionDirectory(granted.entry))
        assertFalse(granted.entry.matchesSessionDirectory(entry))
        assertFalse(granted.entry.fileGuardEnabled)
        assertFalse(granted.entry.modelTextEnabled)
        assertEquals(entry.disabledSurfaces, granted.entry.disabledSurfaces)
        val revoked = granted.withSurfaceEnabled(granted.entry, "sessionDirectory", false)!!
        assertFalse(revoked.entry.sessionDirectoryEnabled)
        assertFalse(revoked.entry.matchesSessionDirectory(granted.entry))
        assertFalse(granted.entry.matchesSessionDirectory(revoked.entry))
        assertFalse(revoked.encode().has("sessionDirectoryGrant"))
        assertFalse(PluginRecord.decode(revoked.encode()).entry.sessionDirectoryEnabled)
    }

    @Test
    fun sessionDirectoryConsentPersistsWithoutRestoringARunningPluginOrTools() {
        val entry = sessionDirectoryEntry().copy(sessionDirectoryEnabled = true)
        val record = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject())
        val restored = PluginRecord.decode(JSONObject(record.encode().toString()))
        assertTrue(restored.entry.sessionDirectoryEnabled)
        assertTrue(restored.entry.supportsSessionDirectory)
        assertFalse(restored.entry.enabled)
        assertEquals(0L, restored.entry.generation)
        assertTrue(restored.entry.tools.isEmpty())
        assertTrue(restored.entry.registeredSwitches().isEmpty())
        assertFalse(restored.entry.matchesSessionDirectory(entry))
        assertTrue(PluginRecord.decode(restored.encode()).entry.sessionDirectoryEnabled)
    }

    @Test
    fun sessionDirectoryRejectsLegacyFlagsMalformedGrantsAndMissingIdentityFields() {
        val record = PluginRecord(sessionDirectoryEntry().copy(sessionDirectoryEnabled = true),
            UUID.randomUUID().toString(), true, false, JSONObject())
        val legacy = record.encode().apply { remove("sessionDirectoryGrant") }.put("sessionDirectoryEnabled", true)
        assertFalse(PluginRecord.decode(legacy).entry.sessionDirectoryEnabled)
        for (malformed in listOf(true, JSONObject(), JSONObject.NULL)) {
            assertFalse(PluginRecord.decode(record.encode().put("sessionDirectoryGrant", malformed)).entry.sessionDirectoryEnabled)
        }
        for (key in listOf("directory", "name", "version", "local", "marketSource")) {
            val missingIdentity = record.encode()
            missingIdentity.getJSONObject("sessionDirectoryGrant").remove(key)
            assertFalse(key, PluginRecord.decode(missingIdentity).entry.sessionDirectoryEnabled)
        }
        val stringBoolean = record.encode().put("local", "false")
        stringBoolean.getJSONObject("sessionDirectoryGrant").put("local", "false")
        assertFalse(PluginRecord.decode(stringBoolean).entry.sessionDirectoryEnabled)
    }

    @Test
    fun sessionDirectoryConsentDoesNotCrossInstallationVersionOrSourceBoundaries() {
        val entry = sessionDirectoryEntry().copy(sessionDirectoryEnabled = true)
        val record = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject())
        for ((key, replacement) in listOf(
            "directory" to UUID.randomUUID().toString(), "name" to "another", "version" to "0.2.0",
            "marketSource" to "https://other.test/", "local" to true,
        )) {
            assertFalse(key, PluginRecord.decode(record.encode().put(key, replacement)).entry.sessionDirectoryEnabled)
        }
        val oldPackage = record.encode().put("version", "0.2.0")
        oldPackage.getJSONObject("sessionDirectoryGrant").put("version", "0.2.0")
        assertFalse(PluginRecord.decode(oldPackage).entry.sessionDirectoryEnabled)
        val replacement = PluginRecord(sessionDirectoryEntry(), UUID.randomUUID().toString(), true, false, record.settings)
        assertFalse(replacement.entry.sessionDirectoryEnabled)
        assertFalse(PluginRecord.decode(replacement.encode()).entry.sessionDirectoryEnabled)
        assertFalse(replacement.encode().has("sessionDirectoryGrant"))
        for (unavailable in listOf(
            record.copy(local = true), record.copy(marketSource = "https://other.test/"),
            record.copy(entry = entry.copy(version = "0.2.0")),
            record.copy(entry = entry.copy(installedFrom = null)),
        )) {
            assertFalse(unavailable.toString(), unavailable.encode().has("sessionDirectoryGrant"))
        }
    }

    @Test
    fun sessionDirectoryRequiresMatchingRunningAuthorizedSnapshots() {
        val entry = sessionDirectoryEntry().copy(sessionDirectoryEnabled = true)
        assertTrue(entry.matchesSessionDirectory(entry))
        for (changed in listOf(
            entry.copy(name = "another"), entry.copy(version = "0.2.0"),
            entry.copy(installedFrom = null), entry.copy(installedFrom = "https://other.test/"),
            entry.copy(generation = entry.generation + 1), entry.copy(generation = 0),
            entry.copy(enabled = false), entry.copy(error = "failed"), entry.copy(sessionDirectoryEnabled = false),
        )) {
            assertFalse(changed.toString(), entry.matchesSessionDirectory(changed))
            assertFalse(changed.toString(), changed.matchesSessionDirectory(entry))
        }
    }

    @Test
    fun sessionDirectoryRequiresExactlyOneValidSessionListToolOnBothSnapshots() {
        val entry = sessionDirectoryEntry().copy(sessionDirectoryEnabled = true)
        for (tools in listOf(
            emptyList(), entry.tools + entry.tools,
            entry.tools + JSONObject("""{"type":"function","function":{"name":"other","parameters":{}}}"""),
            listOf(JSONObject("""{"name":"session_list"}""")),
            listOf(JSONObject("""{"type":"other","function":{"name":"session_list","parameters":{}}}""")),
            listOf(JSONObject("""{"type":"function","function":{"name":"session_list"}}""")),
            listOf(JSONObject("""{"type":"function","function":{"name":"other","parameters":{}}}""")),
        )) {
            val changed = entry.copy(tools = tools)
            assertFalse(tools.toString(), "sessionDirectory" in changed.registeredSwitches())
            assertFalse(tools.toString(), changed.matchesSessionDirectory(entry))
            assertFalse(tools.toString(), entry.matchesSessionDirectory(changed))
        }
    }

    @Test
    fun staleOrInactiveSessionDirectoryDetailsDoNotGrantAccess() {
        val old = sessionDirectoryEntry()
        val entry = old.copy(generation = old.generation + 1)
        val record = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject())
        assertNull(record.withSurfaceEnabled(old, "sessionDirectory", true))
        assertNull(record.copy(active = false).withSurfaceEnabled(entry, "sessionDirectory", true))
        assertNull(record.copy(local = true).withSurfaceEnabled(entry, "sessionDirectory", true))
        assertNull(record.copy(marketSource = "https://other.test/").withSurfaceEnabled(entry, "sessionDirectory", true))
        for (changed in listOf(
            entry.copy(name = "other"), entry.copy(version = "0.2.0"), entry.copy(installedFrom = null),
        )) {
            assertNull(record.withSurfaceEnabled(changed, "sessionDirectory", true))
        }
        for (unavailable in listOf(
            entry.copy(enabled = false), entry.copy(generation = 0), entry.copy(error = "failed"),
            entry.copy(tools = emptyList()),
        )) {
            assertNull(record.copy(entry = unavailable).withSurfaceEnabled(unavailable, "sessionDirectory", true))
        }
        assertTrue(record.withSurfaceEnabled(entry, "sessionDirectory", true)!!.entry.sessionDirectoryEnabled)
    }

    @Test
    fun onlyThePinnedOfficialAliasOffersPluginCatalogAccessAndDefaultsOff() {
        val entry = pluginCatalogEntry()
        assertTrue(entry.supportsPluginCatalog)
        assertFalse(entry.pluginCatalogEnabled)
        assertFalse(entry.isSurfaceEnabled("pluginCatalog"))
        assertFalse(entry.matchesPluginCatalog(entry))
        assertEquals(listOf("panels", "pluginCatalog"), entry.registeredSwitches())
        for (other in listOf(
            entry.copy(name = "other"), entry.copy(version = "1.0.1"), entry.copy(version = "1.0.3"),
            entry.copy(version = "1.0.2+build"), entry.copy(installedFrom = null),
            entry.copy(installedFrom = "https://other.test/"),
        )) {
            assertFalse(other.supportsPluginCatalog)
            assertFalse("pluginCatalog" in other.registeredSwitches())
        }
    }

    @Test
    fun pluginCatalogConsentIsIndependentAndRevocationStopsOldSnapshots() {
        val entry = pluginCatalogEntry()
        val record = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject().put("private", "kept"))
        val granted = record.withSurfaceEnabled(entry, "pluginCatalog", true)!!
        assertTrue(granted.entry.pluginCatalogEnabled)
        assertTrue(granted.entry.isSurfaceEnabled("pluginCatalog"))
        assertTrue(granted.entry.matchesPluginCatalog(granted.entry))
        assertFalse(granted.entry.matchesPluginCatalog(entry))
        assertFalse(granted.entry.fileGuardEnabled || granted.entry.modelTextEnabled || granted.entry.sessionDirectoryEnabled)
        assertEquals(entry.disabledSurfaces, granted.entry.disabledSurfaces)
        assertEquals(record.settings.toString(), granted.settings.toString())
        val revoked = granted.withSurfaceEnabled(granted.entry, "pluginCatalog", false)!!
        assertFalse(revoked.entry.pluginCatalogEnabled)
        assertFalse(revoked.entry.matchesPluginCatalog(granted.entry))
        assertFalse(granted.entry.matchesPluginCatalog(revoked.entry))
        assertFalse(revoked.encode().has("pluginCatalogGrant"))
        assertFalse(PluginRecord.decode(revoked.encode()).entry.pluginCatalogEnabled)
    }

    @Test
    fun pluginCatalogConsentSurvivesRestartWithoutRestoringRunningRegistrations() {
        val entry = pluginCatalogEntry().copy(pluginCatalogEnabled = true)
        val record = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject())
        val restored = PluginRecord.decode(JSONObject(record.encode().toString())).entry
        assertTrue(restored.pluginCatalogEnabled)
        assertTrue(restored.supportsPluginCatalog)
        assertFalse(restored.enabled)
        assertEquals(0L, restored.generation)
        assertTrue(restored.commands.isEmpty())
        assertTrue(restored.registeredSwitches().isEmpty())
        assertFalse(restored.matchesPluginCatalog(entry))
        val restarted = restored.copy(enabled = true, generation = 8, native = entry.native, commands = entry.commands)
        assertTrue(restarted.matchesPluginCatalog(restarted))
        assertFalse(restarted.matchesPluginCatalog(entry))
        assertTrue(PluginRecord.decode(record.copy(entry = restored, active = false).encode()).entry.pluginCatalogEnabled)
    }

    @Test
    fun pluginCatalogGrantBindsInstallationIdentityAndRejectsLegacyOrMalformedConsent() {
        val record = PluginRecord(pluginCatalogEntry().copy(pluginCatalogEnabled = true),
            UUID.randomUUID().toString(), true, false, JSONObject())
        for ((key, replacement) in listOf(
            "directory" to UUID.randomUUID().toString(), "name" to "other", "version" to "1.0.1",
            "marketSource" to "https://other.test/", "local" to true,
        )) {
            assertFalse(key, PluginRecord.decode(record.encode().put(key, replacement)).entry.pluginCatalogEnabled)
            val missing = record.encode()
            missing.getJSONObject("pluginCatalogGrant").remove(key)
            assertFalse(key, PluginRecord.decode(missing).entry.pluginCatalogEnabled)
        }
        for (malformed in listOf(true, JSONObject(), JSONObject.NULL)) {
            assertFalse(PluginRecord.decode(record.encode().put("pluginCatalogGrant", malformed)).entry.pluginCatalogEnabled)
        }
        val legacy = record.encode().apply { remove("pluginCatalogGrant") }.put("pluginCatalogEnabled", true)
        assertFalse(PluginRecord.decode(legacy).entry.pluginCatalogEnabled)
        val changedVersion = record.encode().put("version", "1.0.1")
        changedVersion.getJSONObject("pluginCatalogGrant").put("version", "1.0.1")
        assertFalse(PluginRecord.decode(changedVersion).entry.pluginCatalogEnabled)
        val stringBoolean = record.encode().put("local", "false")
        stringBoolean.getJSONObject("pluginCatalogGrant").put("local", "false")
        assertFalse(PluginRecord.decode(stringBoolean).entry.pluginCatalogEnabled)
        for (replacement in listOf(
            record.copy(local = true), record.copy(marketSource = "https://other.test/"),
            record.copy(entry = record.entry.copy(installedFrom = null)),
            record.copy(entry = record.entry.copy(version = "1.0.1")),
            record.copy(entry = pluginCatalogEntry(), directory = UUID.randomUUID().toString()),
        )) assertFalse(replacement.encode().has("pluginCatalogGrant"))
    }

    @Test
    fun pluginCatalogRequiresMatchingRunningAuthorizedSnapshots() {
        val entry = pluginCatalogEntry().copy(pluginCatalogEnabled = true)
        for (changed in listOf(
            entry.copy(name = "other"), entry.copy(version = "1.0.1"), entry.copy(installedFrom = null),
            entry.copy(installedFrom = "https://other.test/"), entry.copy(generation = 8), entry.copy(generation = 0),
            entry.copy(enabled = false), entry.copy(error = "failed"), entry.copy(pluginCatalogEnabled = false),
        )) {
            assertFalse(changed.toString(), entry.matchesPluginCatalog(changed))
            assertFalse(changed.toString(), changed.matchesPluginCatalog(entry))
        }
        assertTrue(entry.copy(disabledSurfaces = setOf("panels")).matchesPluginCatalog(entry))
    }

    @Test
    fun pluginCatalogRequiresTheRegisteredAliasCommandAndReadyAliasesPanelOnBothSnapshots() {
        val entry = pluginCatalogEntry().copy(pluginCatalogEnabled = true)
        val invalid = listOf(
            entry.copy(commands = emptyList()), entry.copy(commands = entry.commands + entry.commands),
            entry.copy(commands = listOf(JSONObject().put("name", "other"))),
            entry.copy(native = JSONObject()),
            entry.copy(native = JSONObject("""{"state":"failed","contributes":{"panels":[{"id":"aliases","ready":true}]}}""")),
        ) + listOf(
            """{"id":"other","ready":true}""", """{"id":"aliases","ready":false}""",
            """{"id":"aliases","ready":true,"backends":["web"]}""",
            """{"id":"aliases","ready":true,"requires":["missing"]}""",
            """{"id":"aliases","ready":true},{"id":"aliases","ready":true}""",
        ).map { panel -> entry.copy(native = JSONObject("""{"contributes":{"panels":[$panel]}}""")) }
        for (changed in invalid) {
            assertFalse(changed.toString(), "pluginCatalog" in changed.registeredSwitches())
            assertFalse(changed.toString(), entry.matchesPluginCatalog(changed))
            assertFalse(changed.toString(), changed.matchesPluginCatalog(entry))
        }
    }

    @Test
    fun staleInactiveOrMismatchedPluginCatalogDetailsDoNotGrantAccess() {
        val entry = pluginCatalogEntry()
        val record = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject())
        for (expected in listOf(
            entry.copy(generation = 8), entry.copy(version = "1.0.1"), entry.copy(installedFrom = null),
            entry.copy(enabled = false), entry.copy(error = "failed"), entry.copy(commands = emptyList()),
            entry.copy(native = JSONObject()),
        )) assertNull(record.withSurfaceEnabled(expected, "pluginCatalog", true))
        for (unavailable in listOf(
            record.copy(active = false), record.copy(local = true), record.copy(marketSource = "https://other.test/"),
            record.copy(entry = entry.copy(enabled = false)), record.copy(entry = entry.copy(error = "failed")),
            record.copy(entry = entry.copy(generation = 0)), record.copy(entry = entry.copy(commands = emptyList())),
        )) assertNull(unavailable.withSurfaceEnabled(unavailable.entry, "pluginCatalog", true))
    }

    @Test
    fun waitingForConfigSurvivesRestoreWithoutPublishingActions() {
        val record = PluginRecord(PluginEntry("needs-input", "1.0.0", "Setup", needsConfig = true),
            UUID.randomUUID().toString(), false, true, JSONObject())
        val restored = PluginRecord.decode(JSONObject(record.encode().toString()))
        assertTrue(restored.entry.needsConfig)
        assertFalse(restored.active)
        assertFalse(restored.entry.hasRegistrations())
        assertFalse(PluginRecord.decode(record.encode().apply { remove("needsConfig") }).entry.needsConfig)
    }

    @Test
    fun onlyOfficialProjectArchiveCanRememberTheSelectedFolder() {
        val entry = PluginEntry("dsh-ddj-go", "0.2.4", "DDJ", installedFrom = "", projectPath = folder.root.absolutePath)
        val record = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject())
        assertTrue(entry.supportsProject)
        assertFalse(entry.supportsTranscriptPreview)
        assertEquals(folder.root.absolutePath, PluginRecord.decode(record.encode()).entry.projectPath)
        assertFalse(record.encode().has("transcriptPreviewGrant"))
        assertFalse(record.copy(local = true).encode().has("projectPath"))
        assertFalse(record.copy(marketSource = "https://example.test/").encode().has("projectPath"))
        assertFalse(entry.copy(installedFrom = null).supportsProject)
        assertFalse(entry.copy(installedFrom = "https://example.test/").supportsProject)
        assertFalse(entry.copy(version = "0.2.5").supportsProject)
        assertFalse(entry.copy(name = "other").supportsProject)
    }

    @Test
    fun onlyThePinnedOfficialTranscriptArchivesSupportPreviews() {
        for (entry in transcriptPreviewEntries()) {
            assertTrue(entry.supportsTranscriptPreview)
            assertTrue(entry.supportsProject)
            assertFalse(entry.supportsModelText)
            for (other in listOf(
                entry.copy(name = "other"), entry.copy(version = "0.1.1"),
                entry.copy(version = entry.version + "+build"), entry.copy(installedFrom = null),
                entry.copy(installedFrom = "https://other.test/"),
            )) {
                assertFalse(other.toString(), other.supportsTranscriptPreview)
                assertFalse(other.toString(), other.supportsProject)
            }
        }
        assertFalse(transcriptPreviewEntries()[0].copy(version = "0.1.11").supportsTranscriptPreview)
        assertFalse(transcriptPreviewEntries()[1].copy(version = "0.1.0").supportsTranscriptPreview)
    }

    @Test
    fun transcriptPreviewWorkspaceConsentPersistsOnlyWhenGrantedAndCanBeRevoked() {
        for (entry in transcriptPreviewEntries()) {
            val record = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject())
            assertNull(record.entry.projectPath)
            assertFalse(record.encode().has("projectPath"))
            assertFalse(record.encode().has("transcriptPreviewGrant"))
            val granted = record.copy(entry = entry.copy(projectPath = folder.root.absolutePath))
            val restored = PluginRecord.decode(JSONObject(granted.encode().toString()))
            assertEquals(folder.root.absolutePath, restored.entry.projectPath)
            assertEquals("", restored.entry.installedFrom)
            assertTrue(restored.entry.supportsTranscriptPreview)
            assertFalse(restored.entry.enabled)
            assertEquals(0L, restored.entry.generation)
            assertEquals(folder.root.absolutePath, PluginRecord.decode(restored.encode()).entry.projectPath)
            val revoked = granted.copy(entry = granted.entry.copy(projectPath = null))
            assertFalse(revoked.encode().has("projectPath"))
            assertFalse(revoked.encode().has("transcriptPreviewGrant"))
            assertNull(PluginRecord.decode(revoked.encode()).entry.projectPath)
        }
    }

    @Test
    fun transcriptPreviewRejectsLegacyBarePathsAndMalformedGrants() {
        for (entry in transcriptPreviewEntries()) {
            val record = PluginRecord(entry.copy(projectPath = folder.root.absolutePath),
                UUID.randomUUID().toString(), true, false, JSONObject())
            val legacy = record.encode().apply { remove("transcriptPreviewGrant") }
            assertNull(PluginRecord.decode(legacy).entry.projectPath)
            for (malformed in listOf(true, JSONObject(), JSONObject.NULL)) {
                assertNull(PluginRecord.decode(record.encode().put("transcriptPreviewGrant", malformed)).entry.projectPath)
            }
            for (key in listOf("directory", "name", "version", "local", "marketSource", "projectPath")) {
                val missingIdentity = record.encode()
                missingIdentity.getJSONObject("transcriptPreviewGrant").remove(key)
                assertNull(key, PluginRecord.decode(missingIdentity).entry.projectPath)
            }
            val relative = record.encode().put("projectPath", "transcripts")
            relative.getJSONObject("transcriptPreviewGrant").put("projectPath", "transcripts")
            assertNull(PluginRecord.decode(relative).entry.projectPath)
        }
    }

    @Test
    fun transcriptPreviewConsentIsBoundToEveryInstallationIdentityFieldAndPath() {
        for (entry in transcriptPreviewEntries()) {
            val record = PluginRecord(entry.copy(projectPath = folder.root.absolutePath),
                UUID.randomUUID().toString(), true, false, JSONObject())
            for ((key, replacement) in listOf(
                "directory" to UUID.randomUUID().toString(), "name" to "another", "version" to "0.2.0",
                "marketSource" to "https://other.test/", "local" to true,
                "projectPath" to File(folder.root, "another-workspace").absolutePath,
            )) {
                assertNull(key, PluginRecord.decode(record.encode().put(key, replacement)).entry.projectPath)
            }
            val changedToDdj = record.encode().put("name", "dsh-ddj-go").put("version", "0.2.4")
            assertNull(PluginRecord.decode(changedToDdj).entry.projectPath)
        }
    }

    @Test
    fun transcriptPreviewNeverSerializesWorkspaceAccessForLocalOrOtherSourcePackages() {
        for (entry in transcriptPreviewEntries()) {
            val record = PluginRecord(entry.copy(projectPath = folder.root.absolutePath),
                UUID.randomUUID().toString(), true, false, JSONObject())
            for (unavailable in listOf(
                record.copy(local = true), record.copy(marketSource = "https://other.test/"),
                record.copy(entry = record.entry.copy(installedFrom = null)),
                record.copy(entry = record.entry.copy(installedFrom = "https://other.test/")),
                record.copy(entry = record.entry.copy(version = "0.2.0")),
            )) {
                assertFalse(unavailable.toString(), unavailable.encode().has("projectPath"))
                assertFalse(unavailable.toString(), unavailable.encode().has("transcriptPreviewGrant"))
                assertNull(PluginRecord.decode(unavailable.encode()).entry.projectPath)
            }
        }
    }

    @Test
    fun transcriptPreviewConsentDoesNotSurviveReinstallationOrTransferBetweenPackages() {
        val entries = transcriptPreviewEntries()
        for (entry in entries) {
            val original = PluginRecord(entry.copy(projectPath = folder.root.absolutePath),
                UUID.randomUUID().toString(), true, false, JSONObject())
            val reinstalled = PluginRecord(entry, UUID.randomUUID().toString(), true, false, original.settings)
            assertNull(PluginRecord.decode(reinstalled.encode()).entry.projectPath)
            assertFalse(reinstalled.encode().has("transcriptPreviewGrant"))
            val copied = original.encode().put("directory", reinstalled.directory)
            assertNull(PluginRecord.decode(copied).entry.projectPath)
            val replacement = entries.first { it.name != entry.name }
            val transferred = original.encode().put("name", replacement.name).put("version", replacement.version)
            assertNull(PluginRecord.decode(transferred).entry.projectPath)
        }
    }

    @Test
    fun transcriptImportDefaultsOffAndRequiresPreviewAccessAndARunningRegisteredTool() {
        for (entry in transcriptImportEntries()) {
            assertFalse(entry.transcriptImportEnabled)
            assertFalse(entry.isSurfaceEnabled("transcriptImport"))
            assertFalse(entry.matchesTranscriptImport(entry))
            assertEquals(listOf("transcriptImport"), entry.registeredSwitches())
            for (unavailable in listOf(
                entry.copy(projectPath = null), entry.copy(projectPath = "relative"), entry.copy(enabled = false),
                entry.copy(error = "failed"), entry.copy(generation = 0), entry.copy(tools = emptyList()),
                entry.copy(tools = entry.tools + entry.tools), entry.copy(version = "0.2.0"),
                entry.copy(installedFrom = null), entry.copy(installedFrom = "https://other.test/"),
                entry.copy(tools = listOf(JSONObject("""{"type":"function","function":{"name":"transcript_import"}}"""))),
            )) {
                assertFalse(unavailable.toString(), "transcriptImport" in unavailable.registeredSwitches())
            }
        }
    }

    @Test
    fun transcriptImportDetailsCanGrantOnlyForTheSameActivePreviewInstallationAndWorkspace() {
        for (entry in transcriptImportEntries()) {
            val record = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject())
            assertTrue(record.encode().has("transcriptPreviewGrant"))
            assertTrue(record.withSurfaceEnabled(entry, "transcriptImport", true)!!.entry.transcriptImportEnabled)
            assertNull(record.copy(active = false).withSurfaceEnabled(entry, "transcriptImport", true))
            assertNull(record.copy(local = true).withSurfaceEnabled(entry, "transcriptImport", true))
            assertNull(record.copy(marketSource = "https://other.test/").withSurfaceEnabled(entry, "transcriptImport", true))
            for (stale in listOf(
                entry.copy(generation = entry.generation + 1), entry.copy(version = "0.2.0"),
                entry.copy(installedFrom = null), entry.copy(name = "another"),
                entry.copy(projectPath = File(folder.root, "other-workspace").absolutePath),
            )) {
                assertNull(record.withSurfaceEnabled(stale, "transcriptImport", true))
            }
            val noPreview = entry.copy(projectPath = null)
            assertNull(record.copy(entry = noPreview).withSurfaceEnabled(noPreview, "transcriptImport", true))
        }
    }

    @Test
    fun transcriptImportConsentPersistsBoundToTheExactPreviewGrantWithoutRestoringTools() {
        for (entry in transcriptImportEntries()) {
            val record = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject())
                .withSurfaceEnabled(entry, "transcriptImport", true)!!
            val encoded = record.encode()
            val preview = encoded.getJSONObject("transcriptPreviewGrant")
            val writeGrant = encoded.getJSONObject("transcriptImportGrant")
            for (key in listOf("directory", "name", "version", "local", "marketSource", "projectPath")) {
                assertEquals(key, preview.get(key), writeGrant.get(key))
            }
            val restored = PluginRecord.decode(JSONObject(encoded.toString()))
            assertTrue(restored.entry.transcriptImportEnabled)
            assertEquals(entry.projectPath, restored.entry.projectPath)
            assertFalse(restored.entry.enabled)
            assertEquals(0L, restored.entry.generation)
            assertTrue(restored.entry.tools.isEmpty())
            assertTrue(restored.entry.registeredSwitches().isEmpty())
            assertFalse(restored.entry.matchesTranscriptImport(record.entry))
            assertTrue(PluginRecord.decode(restored.encode()).entry.transcriptImportEnabled)
        }
    }

    @Test
    fun transcriptImportRejectsLegacyFlagsMalformedGrantsAndMissingPreviewIdentity() {
        for (entry in transcriptImportEntries()) {
            val record = PluginRecord(entry.copy(transcriptImportEnabled = true),
                UUID.randomUUID().toString(), true, false, JSONObject())
            val legacy = record.encode().apply { remove("transcriptImportGrant") }.put("transcriptImportEnabled", true)
            assertFalse(PluginRecord.decode(legacy).entry.transcriptImportEnabled)
            for (grantName in listOf("transcriptPreviewGrant", "transcriptImportGrant")) {
                for (malformed in listOf(true, JSONObject(), JSONObject.NULL)) {
                    val invalid = PluginRecord.decode(record.encode().put(grantName, malformed))
                    assertFalse(invalid.entry.transcriptImportEnabled)
                    assertFalse(invalid.encode().has("transcriptImportGrant"))
                }
                for (key in listOf("directory", "name", "version", "local", "marketSource", "projectPath")) {
                    val invalid = record.encode()
                    invalid.getJSONObject(grantName).remove(key)
                    assertFalse("$grantName:$key", PluginRecord.decode(invalid).entry.transcriptImportEnabled)
                }
            }
        }
    }

    @Test
    fun transcriptImportClearsWhenPreviewIsLostRevokedOrMovedAndDoesNotReturnWithPreview() {
        for (entry in transcriptImportEntries()) {
            val record = PluginRecord(entry.copy(transcriptImportEnabled = true),
                UUID.randomUUID().toString(), true, false, JSONObject())
            val missing = PluginRecord.decode(record.encode().apply { remove("transcriptPreviewGrant") })
            assertNull(missing.entry.projectPath)
            assertFalse(missing.entry.transcriptImportEnabled)
            assertFalse(missing.encode().has("transcriptImportGrant"))
            val previewAgain = missing.copy(entry = missing.entry.copy(projectPath = entry.projectPath))
            assertTrue(previewAgain.encode().has("transcriptPreviewGrant"))
            assertFalse(PluginRecord.decode(previewAgain.encode()).entry.transcriptImportEnabled)
            val revoked = PluginRecord.decode(record.copy(entry = record.entry.copy(projectPath = null)).encode())
            assertFalse(revoked.entry.transcriptImportEnabled)
            assertFalse(revoked.encode().has("transcriptImportGrant"))
            val nextPath = File(folder.root, "other-workspace").absolutePath
            val moved = record.encode().put("projectPath", nextPath)
            moved.getJSONObject("transcriptPreviewGrant").put("projectPath", nextPath)
            val restored = PluginRecord.decode(moved)
            assertEquals(nextPath, restored.entry.projectPath)
            assertFalse(restored.entry.transcriptImportEnabled)
            val backToOriginal = restored.copy(entry = restored.entry.copy(projectPath = entry.projectPath))
            assertFalse(PluginRecord.decode(backToOriginal.encode()).entry.transcriptImportEnabled)
        }
    }

    @Test
    fun transcriptImportConsentDoesNotCrossInstallationIdentityOrTransferBetweenPackages() {
        val entries = transcriptImportEntries()
        for (entry in entries) {
            val record = PluginRecord(entry.copy(transcriptImportEnabled = true),
                UUID.randomUUID().toString(), true, false, JSONObject())
            for ((key, replacement) in listOf(
                "directory" to UUID.randomUUID().toString(), "name" to "another", "version" to "0.2.0",
                "marketSource" to "https://other.test/", "local" to true,
            )) {
                val changedPreview = record.encode().put(key, replacement)
                changedPreview.getJSONObject("transcriptPreviewGrant").put(key, replacement)
                assertFalse(key, PluginRecord.decode(changedPreview).entry.transcriptImportEnabled)
            }
            val replacement = entries.first { it.name != entry.name }
            val changedPackage = record.encode().put("name", replacement.name).put("version", replacement.version)
            changedPackage.getJSONObject("transcriptPreviewGrant").put("name", replacement.name).put("version", replacement.version)
            val replaced = PluginRecord.decode(changedPackage)
            assertEquals(entry.projectPath, replaced.entry.projectPath)
            assertFalse(replaced.entry.transcriptImportEnabled)
            val reinstalled = PluginRecord(entry, UUID.randomUUID().toString(), true, false, record.settings)
            assertFalse(reinstalled.encode().has("transcriptImportGrant"))
            assertFalse(PluginRecord.decode(reinstalled.encode()).entry.transcriptImportEnabled)
        }
    }

    @Test
    fun transcriptImportChecksBothAuthorizedRuntimeSnapshotsAndTheirWorkspace() {
        for (entry in transcriptImportEntries()) {
            val granted = entry.copy(transcriptImportEnabled = true)
            assertTrue(granted.matchesTranscriptImport(granted))
            for (changed in listOf(
                granted.copy(transcriptImportEnabled = false), granted.copy(projectPath = null),
                granted.copy(projectPath = File(folder.root, "other-workspace").absolutePath),
                granted.copy(generation = granted.generation + 1), granted.copy(generation = 0),
                granted.copy(enabled = false), granted.copy(error = "failed"), granted.copy(version = "0.2.0"),
                granted.copy(name = "another"), granted.copy(installedFrom = null), granted.copy(tools = emptyList()),
            )) {
                assertFalse(changed.toString(), granted.matchesTranscriptImport(changed))
                assertFalse(changed.toString(), changed.matchesTranscriptImport(granted))
            }
        }
    }

    @Test
    fun transcriptImportRevocationKeepsPreviewAndNeverReenablesWritingAutomatically() {
        for (entry in transcriptImportEntries()) {
            val granted = PluginRecord(entry, UUID.randomUUID().toString(), true, false, JSONObject())
                .withSurfaceEnabled(entry, "transcriptImport", true)!!
            val revoked = granted.withSurfaceEnabled(granted.entry, "transcriptImport", false)!!
            assertEquals(entry.projectPath, revoked.entry.projectPath)
            assertTrue(revoked.encode().has("transcriptPreviewGrant"))
            assertFalse(revoked.encode().has("transcriptImportGrant"))
            assertFalse(revoked.entry.matchesTranscriptImport(granted.entry))
            assertFalse(granted.entry.matchesTranscriptImport(revoked.entry))
            assertFalse(PluginRecord.decode(revoked.encode()).entry.transcriptImportEnabled)
            assertTrue(revoked.withSurfaceEnabled(revoked.entry, "transcriptImport", true)!!.entry.transcriptImportEnabled)
        }
    }

    @Test
    fun projectProjectionRefreshesOnlyItsOwnWorkspaceAndRevokesPreviews() {
        val root = folder.newFolder("runtime", "host", "project")
        val assets = folder.newFolder("package", "assets")
        val project = PluginProjectBridge(root, assets)
        val first = folder.newFolder("a", "same")
        val second = folder.newFolder("b", "same")
        val relative = "结果文件/manuscript/draft.txt"
        val original = File(first, relative).apply { parentFile!!.mkdirs(); writeText("private") }
        val copy = File(root, "same/$relative")
        assertEquals("same", project.prepare(null, "same", "view", 0))
        assertTrue(pluginProjectTrees.all { File(root, "same/$it").isDirectory })
        assertFalse(copy.exists())
        project.prepare(first, "same", "view", 1)
        assertTrue(copy.readBytes().all { it == 0.toByte() })
        assertEquals(original.length(), copy.length())
        original.appendText("!")
        project.prepare(first, "same", "feed", 2)
        assertEquals(original.length() - 1, copy.length())
        project.prepare(first, "same", "view", 3)
        assertEquals(original.length(), copy.length())
        val preview = File(assets, "preview/image.png").apply { parentFile!!.mkdirs(); writeText("preview") }
        project.prepare(second, "same", "feed", 4)
        assertFalse(copy.exists())
        assertFalse(preview.exists())
        project.prepare(first, "same", "feed", 5)
        assertTrue(copy.exists())
        project.prepare(null, "same", "view", 6)
        assertFalse(copy.exists())
        assertEquals("private!", original.readText())
        assertEquals("project", project.prepare(null, "../escape", "view", 7))
    }

    @Test
    fun optionalWebServiceDoesNotDowngradeReadyNativePanelsOrMaskOtherIssues() {
        val entry = PluginEntry("ddj", "1", "Test", web = true, enabled = true,
            native = JSONObject("""{"contributes":{"panels":[{"id":"files","ready":true}]}}"""),
            issues = listOf("Unsupported injected services: webServer", "Web client contributions require the original web host"))
        assertTrue(entry.webOnlyIssues)
        assertFalse(entry.copy(native = JSONObject()).webOnlyIssues)
        assertFalse(entry.copy(issues = entry.issues + "Missing data").webOnlyIssues)
        assertFalse(entry.copy(web = false).webOnlyIssues)
        assertFalse(PluginJob("plugin", "saving", inlineSave = true).showTask)
        assertTrue(PluginJob("plugin", "saving", error = "failed", inlineSave = true).showTask)
    }

    @Test
    fun nestedSecretsSurvivePublicEditsButNeverReachPublicConfig() {
        val schema = JSONObject("""{"properties":{"profile":{"properties":{
            "name":{},"obsolete":{},"password":{"format":"password"},"token":{"writeOnly":true},"key":{"secret":true}
        }}}}""")
        val original = JSONObject("""{"profile":{"name":"old","obsolete":"remove","password":"a","token":"b","key":"c"}}""")
        val draft = JSONObject("""{"profile":{"name":"new","password":"","key":"d"}}""")
        val updated = pluginConfigWithSecrets(draft, original, schema)
        val profile = updated.getJSONObject("profile")
        assertEquals("a", profile.getString("password"))
        assertEquals("b", profile.getString("token"))
        assertEquals("d", profile.getString("key"))
        assertFalse(profile.has("obsolete"))
        val visible = publicPluginConfig(updated, schema).getJSONObject("profile")
        assertEquals(1, visible.length())
        assertEquals("new", visible.getString("name"))
        assertFalse(draft.getJSONObject("profile").has("token"))
    }

    @Test
    fun updateCopiesOnlyDataAndRemovingOldPackageDoesNotTouchNewPackage() {
        val old = folder.newFolder("old")
        val data = File(old, ".maple-data")
        val state = File(data, "storage/value.json")
        state.parentFile!!.mkdirs()
        state.writeText("🍁")
        File(old, "package.json").writeText("old package")
        val fresh = folder.newFolder("new")
        copyPluginData(data, File(fresh, ".maple-data"))
        deletePluginDirectory(old)
        assertFalse(old.exists())
        assertFalse(File(fresh, "package.json").exists())
        assertEquals("🍁", File(fresh, ".maple-data/storage/value.json").readText())
    }

    @Test
    fun contributionsRequireReadinessBackendAndNegotiatedFeatures() {
        val row = JSONObject("""{"state":"ok","contributes":{"panels":[
           {"id":"one","ready":true},{"id":"two","ready":false},{"id":"three","ready":true,"requires":["files"]},
           {"id":"four","ready":true,"backends":["external"]},{"id":"five","ready":true,"backends":["*"]}
        ]}}""")
        val entry = PluginEntry("test", "1.0.0", "Test", enabled = true, generation = 1, native = row)
        assertEquals(listOf("one", "five"), entry.contributions("panels").map { it.getString("id") })
        assertEquals(3, entry.copy(features = setOf("files")).contributions("panels").size)
        assertTrue(entry.copy(enabled = false).contributions("panels").isEmpty())
        assertTrue(entry.copy(error = "aborted").contributions("panels").isEmpty())
        assertFalse(entry.copy(native = JSONObject("""{"capabilities":["hooks"]}""")).hasRegistrations())
        assertTrue(entry.copy(native = JSONObject(), registeredHooks = setOf("session.opened")).hasRegistrations())
    }

    private fun modelTextEntry(): PluginEntry = PluginEntry(
        name = "dshgo-batch-requirements", version = "1.0.1", title = "Batch", enabled = true, generation = 7,
        installedFrom = "", native = JSONObject("""{"contributes":{"panels":[{"id":"batch","ready":true}]}}"""),
    )

    private fun draftRewriteEntry(): PluginEntry = PluginEntry(
        name = "dsh-prompt-rewriter", version = "1.14.0", title = "Rewrite", enabled = true, generation = 7,
        installedFrom = "", native = JSONObject("""{"contributes":{"composer.actions":[{"id":"rewrite-draft","ready":true}]}}"""),
    )

    private fun transcriptPreviewEntries(): List<PluginEntry> = listOf(
        PluginEntry("dsh-transcript-import", "0.1.0", "Transcript", installedFrom = ""),
        PluginEntry("dshgo-transcript-import", "0.1.11", "Transcript", installedFrom = ""),
    )

    private fun sessionDirectoryEntry(): PluginEntry = PluginEntry(
        name = "dshgo-session-admin", version = "0.2.1", title = "Sessions", enabled = true, generation = 7,
        installedFrom = "", tools = listOf(JSONObject("""{"type":"function","function":{"name":"session_list","parameters":{}}}""")),
    )

    private fun pluginCatalogEntry(): PluginEntry = PluginEntry(
        name = "dsh-go-plugin-alias", version = "1.0.2", title = "Aliases", enabled = true, generation = 7,
        installedFrom = "", commands = listOf(JSONObject().put("name", "alias")),
        native = JSONObject("""{"state":"ok","contributes":{"panels":[{"id":"aliases","ready":true}]}}"""),
    )

    private fun transcriptImportEntries(): List<PluginEntry> = transcriptPreviewEntries().map { entry ->
        entry.copy(enabled = true, generation = 7, projectPath = folder.root.absolutePath,
            tools = listOf(JSONObject("""{"type":"function","function":{"name":"transcript_import","parameters":{}}}""")))
    }
}
