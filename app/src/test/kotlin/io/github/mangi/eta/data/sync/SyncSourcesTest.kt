package io.github.mangi.eta.data.sync

import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.provider.BuiltinProviders
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SyncSourcesTest {
    @Test
    fun includedEmptyKeysClearPrimaryAndBackups() = runBlocking {
        val incoming = Store(provider(apiKey = ""))
        val local = Store(provider(apiKey = "old-primary"), listOf("old-backup"))

        ProviderSyncSource({ true }, local).apply(ID, payload(incoming, includeKeys = true))

        assertEquals("", local.providers.getValue(ID).apiKey)
        assertEquals(emptyList<String>(), local.keys[ID])
        assertEquals(1, local.keyWrites)
    }

    @Test
    fun includedKeysReplacePrimaryAndBackups() = runBlocking {
        val incoming = Store(provider(apiKey = "new-primary"), listOf("new-backup"))
        val local = Store(provider(apiKey = "old-primary"), listOf("old-backup"))

        ProviderSyncSource({ true }, local).apply(ID, payload(incoming, includeKeys = true))

        assertEquals("new-primary", local.providers.getValue(ID).apiKey)
        assertEquals(listOf("new-backup"), local.keys[ID])
    }

    @Test
    fun excludedKeysPreserveLocalKeysWhileApplyingSettings() = runBlocking {
        val incoming = Store(provider(apiKey = "remote-secret", name = "updated"), listOf("remote-backup"))
        val local = Store(provider(apiKey = "local-primary"), listOf("local-backup"))
        val encoded = payload(incoming, includeKeys = false)
        assertFalse(encoded.contains("remote-secret"))
        assertFalse(encoded.contains("remote-backup"))

        ProviderSyncSource({ false }, local).apply(ID, encoded)

        assertEquals("updated", local.providers.getValue(ID).name)
        assertEquals("local-primary", local.providers.getValue(ID).apiKey)
        assertEquals(listOf("local-backup"), local.keys[ID])
        assertEquals(0, local.keyWrites)
    }

    @Test
    fun legacyPayloadWithKeysStillAppliesThem() = runBlocking {
        val incoming = Store(provider(apiKey = "legacy-primary"), listOf("legacy-backup"))
        val local = Store(provider(apiKey = "local-primary"), listOf("local-backup"))

        ProviderSyncSource({ true }, local).apply(ID, legacy(payload(incoming, includeKeys = true)))

        assertEquals("legacy-primary", local.providers.getValue(ID).apiKey)
        assertEquals(listOf("legacy-backup"), local.keys[ID])
    }

    @Test
    fun legacyPayloadWithoutKeysPreservesLocalKeys() = runBlocking {
        val incoming = Store(provider(apiKey = ""))
        val local = Store(provider(apiKey = "local-primary"), listOf("local-backup"))

        ProviderSyncSource({ false }, local).apply(ID, legacy(payload(incoming, includeKeys = false)))

        assertEquals("local-primary", local.providers.getValue(ID).apiKey)
        assertEquals(listOf("local-backup"), local.keys[ID])
        assertEquals(0, local.keyWrites)
    }

    @Test
    fun legacyPrimaryKeyWithoutBackupsClearsOldBackups() = runBlocking {
        val incoming = Store(provider(apiKey = "legacy-primary"))
        val local = Store(provider(apiKey = "local-primary"), listOf("local-backup"))

        ProviderSyncSource({ true }, local).apply(ID, legacy(payload(incoming, includeKeys = true)))

        assertEquals(emptyList<String>(), local.keys[ID])
        assertEquals(1, local.keyWrites)
    }

    @Test
    fun oauthProviderDoesNotExportKeysEvenWhenKeySyncIsEnabled() = runBlocking {
        val incoming = Store(provider(apiKey = "private", authMode = ProviderAuthModes.OPENAI_CHATGPT), listOf("backup"))
        val local = Store(provider(apiKey = "local"), listOf("local-backup"))
        val encoded = payload(incoming, includeKeys = true)
        assertFalse(encoded.contains("private"))
        assertFalse(encoded.contains("\"backup\""))

        ProviderSyncSource({ true }, local).apply(ID, encoded)

        assertEquals("local", local.providers.getValue(ID).apiKey)
        assertEquals(0, local.keyWrites)
    }

    @Test
    fun mismatchedProviderIdIsRejectedBeforeWriting() = runBlocking {
        val incoming = Store(provider())
        val local = Store(provider(apiKey = "local"))
        try {
            ProviderSyncSource({ true }, local).apply("another-id", payload(incoming, includeKeys = true))
            fail("expected mismatched provider id")
        } catch (_: IllegalArgumentException) {
        }

        assertEquals(0, local.providerWrites)
        assertEquals(0, local.keyWrites)
        assertEquals("local", local.providers.getValue(ID).apiKey)
    }

    @Test
    fun mapleProviderIsExcludedFromSnapshotsAndRemoteMutations() = runBlocking {
        val maple = provider(id = BuiltinProviders.MAPLE_AI_ID, apiKey = "account-key")
        val local = Store(maple)
        val source = ProviderSyncSource({ true }, local)

        assertTrue(source.snapshot().isEmpty())
        source.apply(maple.id, "invalid payload should be ignored")
        source.delete(maple.id)

        assertEquals(maple, local.providers[maple.id])
        assertEquals(0, local.providerWrites)
        assertEquals(0, local.deletes)
    }

    @Test
    fun deletingMemoryLeavesNoLiveRecordInTheNextSnapshot() = runBlocking {
        var content = "existing memory"
        val source = MemorySyncSource({ content }, { content = it })

        source.delete("global")

        assertEquals("", content)
        assertTrue(source.snapshot().isEmpty())
        assertTrue(source.snapshot().isEmpty())
    }

    @Test
    fun memoryRestoresContentAndEmptyContentReturnsToMissingRecord() = runBlocking {
        var content = ""
        val source = MemorySyncSource({ content }, { content = it })
        assertTrue(source.snapshot().isEmpty())

        source.apply("global", "restored memory")
        assertEquals(mapOf("global" to "restored memory"), source.snapshot())

        source.apply("global", "")
        assertTrue(source.snapshot().isEmpty())
    }

    @Test
    fun otherMemoryIdsDoNotModifyGlobalMemory() = runBlocking {
        var content = "global memory"
        val source = MemorySyncSource({ content }, { content = it })

        source.apply("other", "replacement")
        source.delete("other")

        assertEquals(mapOf("global" to "global memory"), source.snapshot())
    }

    private suspend fun payload(store: Store, includeKeys: Boolean): String =
        ProviderSyncSource({ includeKeys }, store).snapshot().getValue(ID)

    private fun legacy(payload: String): String =
        JsonObject(Json.parseToJsonElement(payload).jsonObject - "keysIncluded").toString()

    private fun provider(
        id: String = ID,
        apiKey: String = "",
        name: String = "service",
        authMode: String = ProviderAuthModes.API_KEY,
    ) = OpenAiCompatibleProviderSetting(
        id = id,
        name = name,
        baseUrl = "https://fixture.invalid/v1",
        apiKey = apiKey,
        authMode = authMode,
        createdAt = 1,
    )

    private class Store(provider: ProviderSetting, backupKeys: List<String> = emptyList()) : ProviderSyncStore {
        val providers = mutableMapOf(provider.id to provider)
        val keys = mutableMapOf(provider.id to backupKeys)
        var providerWrites = 0
        var keyWrites = 0
        var deletes = 0

        override suspend fun allProviders(): List<ProviderSetting> = providers.values.toList()
        override suspend fun providerById(id: String): ProviderSetting? = providers[id]
        override suspend fun saveProvider(provider: ProviderSetting, isNew: Boolean) {
            providerWrites++
            providers[provider.id] = provider
        }
        override suspend fun deleteProvider(id: String) {
            deletes++
            providers.remove(id)
            keys.remove(id)
        }
        override fun backupKeys(id: String): List<String> = keys[id].orEmpty()
        override suspend fun replaceBackupKeys(id: String, keys: List<String>) {
            keyWrites++
            this.keys[id] = keys
        }
    }

    private companion object {
        const val ID = "provider-1"
    }
}
