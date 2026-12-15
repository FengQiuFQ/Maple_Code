package io.github.mangi.eta.data.sync

import android.content.Context
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.db.ConversationEntity
import io.github.mangi.eta.data.db.ConversationMessageEntity
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.model.SpeechSettings
import io.github.mangi.eta.data.model.DoubaoSpeechConfig
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.theme.ThemeAdjustments
import io.github.mangi.eta.data.theme.ThemeManifest
import io.github.mangi.eta.data.theme.ThemePackageFormat
import io.github.mangi.eta.data.theme.ThemePart
import io.github.mangi.eta.data.theme.ThemeRuntime
import io.github.mangi.eta.ui.state.AgentConversationStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConversationSyncSourceTest {
    private lateinit var context: Context
    private lateinit var database: EtaDatabase
    private val access = object : ConversationSyncAccess {
        override suspend fun flushConversations() = Unit
        override suspend fun applyConversations(changed: Set<String>, write: suspend () -> Unit) = write()
    }
    private fun source() = ConversationSyncSource(database, access)
    private val meta = ConversationEntity("c", "title", true, createdAt = 100, updatedAt = 200, isPinned = true)

    @Before fun setUp() {
        context = RuntimeEnvironment.getApplication()
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
        database = EtaDatabase.get(context)
    }

    @After fun close() = EtaDatabase.closeForTests()

    @Test fun textSurvivesPagingAndRebuildsContextWithoutAttachmentsOrLocalPaths() = runBlocking {
        val dao = database.conversationDao()
        val longText = "长文本".repeat(10_000)
        val request = "# Files mentioned by the user:\n\n## private.txt: /local/private.txt\n\n## My request:\nquestion"
        val images = "[\"local-picture\"]"
        dao.insertConversations(listOf(meta.copy(roleplayJson = "local-avatar", historyJson = "local-history")))
        dao.insertMessages(listOf(ConversationMessageEntity("m0", "c", 0, "user", request, images)) +
            (1..128).map { ConversationMessageEntity("m$it", "c", it, "assistant", "answer $it data:image/png;base64,Zm9v") } +
            ConversationMessageEntity("m129", "c", 129, "assistant", longText))
        val payload = source().index().read("c")!!
        listOf("local-picture", "local-avatar", "private.txt", "local-history", "Zm9v", "@eta:chunks").forEach {
            assertFalse(it in payload)
        }
        dao.deleteConversation("c")
        val target = source()
        assertNull(target.index().read("c"))
        val record = SyncRecord("conversation", "c", 200, payload = payload)
        target.adopt(record) { record }
        target.commit()
        assertEquals(payload, source().index().read("c"))
        val snapshot = AgentConversationStore.loadAsync(context)
        assertEquals(setOf("c"), snapshot.pinnedIds)
        val restored = snapshot.conversationsById.getValue("c")
        assertEquals(130, restored.history.size)
        assertEquals("question", restored.history.first().content)
        assertEquals(longText, restored.journal.last().content)
        assertEquals(130, dao.messageCount("c"))
    }

    @Test fun remoteEditPreservesLocalMediaAndRejectsCrossConversationMessageIds() = runBlocking {
        val dao = database.conversationDao()
        dao.insertConversations(listOf(meta, meta.copy(id = "other")))
        dao.insertMessages(listOf(ConversationMessageEntity("u", "c", 0, "user", "question", "[\"photo\"]"),
            ConversationMessageEntity("a", "c", 1, "assistant", "old"),
            ConversationMessageEntity("foreign", "other", 0, "user", "untouched")))
        val source = source()
        val record = SyncRecord("conversation", "c", 300, payload = source.index().read("c")!!.replace("old", "new"))
        source.adopt(record) { record }
        source.commit()
        val rows = dao.messagesPage("c", 10, 0)
        assertEquals("[\"photo\"]", rows.first().imagesJson)
        assertEquals("new", rows.last().content)
        val invalid = record.copy(payload = source.index().read("c")!!.replace("\"id\":\"a\"", "\"id\":\"foreign\""))
        source.adopt(invalid) { invalid }
        assertTrue(runCatching { source.commit() }.exceptionOrNull() is IllegalArgumentException)
        assertEquals("untouched", dao.messagesPage("other", 1, 0).single().content)
    }

    @Test fun aConcurrentLocalEditRollsBackTheEntireBatch() = runBlocking {
        val dao = database.conversationDao()
        dao.insertConversations(listOf(meta, meta.copy(id = "other")))
        val source = source()
        val index = source.index()
        for (id in index.ids) {
            val record = SyncRecord("conversation", id, 300, payload = index.read(id)!!.replace("\"title\":\"title\"", "\"title\":\"cloud\""))
            source.adopt(record) { record }
        }
        dao.updateConversationTitle(index.ids.last(), "local", 400)
        assertTrue(runCatching { source.commit() }.exceptionOrNull() is IllegalStateException)
        assertEquals("local", dao.conversation(index.ids.last())!!.title)
        assertEquals("title", dao.conversation(index.ids.first())!!.title)
    }

    @Test fun updatingAnExistingProviderRestoresItsModelsAndSelectedModel() = runBlocking {
        SettingsDataStore.init(context)
        ProviderRepository.init(context)
        val provider = OpenAiCompatibleProviderSetting(id = "sync-test", name = "Example", isEnabled = true,
            baseUrl = "https://example.test", apiKey = "local-only", createdAt = 1,
            models = listOf(Model("model-one", "one", "First")))
        ProviderRepository.addProvider(provider)
        val source = ProviderSyncSource { false }
        val payload = source.snapshot().getValue(provider.id).replace("model-one", "model-two")
        assertFalse("local-only" in payload)
        source.apply(provider.id, payload)
        assertEquals("model-two", ProviderRepository.providerById(provider.id)!!.models.single().id)
        assertEquals("local-only", ProviderRepository.providerById(provider.id)!!.apiKey)
        assertEquals("model-two", SettingsDataStore.settings().selectedModelId)
    }

    @Test fun settingsRestorePreferencesWithoutMovingLocalConfigurationOrThemeMedia() = runBlocking {
        Prefs.initLocal(context)
        SettingsDataStore.init(context)
        Prefs.setGlobalSystemPrompt("test prompt")
        SettingsDataStore.setSpeechSettings(SpeechSettings(autoSpeak = true,
            doubaoAsr = DoubaoSpeechConfig(baseUrl = "https://local.example.test", appId = "private-id")))
        val settings = SettingsSyncSource(context)
        val snapshot = settings.snapshot()
        assertFalse(snapshot.values.any { "local.example.test" in it || "private-id" in it })
        Prefs.setGlobalSystemPrompt("local")
        SettingsDataStore.setSpeechSettings(SpeechSettings(doubaoAsr = DoubaoSpeechConfig(appId = "receiver")))
        settings.apply("chat", snapshot.getValue("chat"))
        settings.apply("speech", snapshot.getValue("speech"))
        assertEquals("test prompt", Prefs.globalSystemPrompt())
        assertTrue(SettingsDataStore.speechSettings().autoSpeak)
        assertEquals("receiver", SettingsDataStore.speechSettings().doubaoAsr.appId)
        val local = ThemeManifest(id = "theme", name = "local", format = ThemePackageFormat.FINASU, preview = "private.png")
        val active = ThemeRuntime(local, context.filesDir, setOf(ThemePart.WALLPAPER), ThemeAdjustments(blurDp = 17f))
        assertNull(SyncedTheme.from(active))
        val store = active.copy(manifest = local.copy(sourceId = "finasu", storeKey = "key", storeEntryId = "entry"))
        val encoded = syncWireJson.encodeToString(SyncedTheme.from(store))
        assertTrue("entry" in encoded && "private.png" !in encoded && context.filesDir.path !in encoded)
    }

    @Test fun themeReferencesFromOlderClientsCanOmitTheFixedId() {
        val theme = SyncedTheme("finasu", "old-key", parts = setOf(ThemePart.WALLPAPER), adjustments = ThemeAdjustments())
        val encoded = syncWireJson.encodeToJsonElement(SyncedTheme.serializer(), theme).jsonObject
        val legacy = JsonObject(encoded - "entryId")

        assertEquals(theme, syncWireJson.decodeFromJsonElement(SyncedTheme.serializer(), legacy))
    }
}
