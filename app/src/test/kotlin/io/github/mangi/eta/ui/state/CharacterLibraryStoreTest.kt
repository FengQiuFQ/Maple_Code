package io.github.mangi.eta.ui.state

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import io.github.mangi.eta.agent.roleplay.CharacterBookDraft
import io.github.mangi.eta.agent.roleplay.CharacterBookEntryDraft
import io.github.mangi.eta.agent.roleplay.CharacterCard
import io.github.mangi.eta.agent.roleplay.CharacterCardCodec
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.repository.CharacterRepository
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class CharacterLibraryStoreTest {
    @Test
    fun saveQueuedDuringAnUnlockedReadRunsExactlyOnceWithTheLastInput() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
        CharacterRepository.initialize(context)
        val existing = withContext(Dispatchers.IO) {
            CharacterRepository.create(CharacterCardCodec.create("Background read"))
        }
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val intercept = AtomicBoolean(true)
        val readingContext = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context {
                if (intercept.compareAndSet(true, false)) {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                }
                return context
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = CharacterLibraryStore(readingContext, scope)
        try {
            store.loadDetail(existing.id)
            assertTrue(withContext(Dispatchers.IO) { entered.await(5, TimeUnit.SECONDS) })
            store.prepareEditor(null)
            store.awaitWorldbook()
            store.updateName("Queued save")
            store.updateWorldbook { it.copy(name = "Last input") }
            val saved = CompletableDeferred<String>()
            var callbacks = 0
            store.saveEditor {
                callbacks++
                saved.complete(it)
            }
            assertTrue("Queued save must lock further edits", store.busy)
            assertTrue("Save must wait for the existing read", !saved.isCompleted)
            store.loadDetail(existing.id)
            release.countDown()
            val id = withTimeout(10_000) { saved.await() }
            withTimeout(5_000) {
                while (store.selected?.id != existing.id || store.isLoadingDetail) delay(1)
            }
            val profiles = withContext(Dispatchers.IO) { CharacterRepository.list() }
            assertEquals(1, callbacks)
            assertEquals(2, profiles.size)
            val result = profiles.single { it.id == id }.card
            assertEquals("Queued save", result.name)
            assertEquals("Last input", result.worldbookDraft().name)
        } finally {
            release.countDown()
            scope.cancel()
            EtaDatabase.closeForTests()
        }
    }

    @Test
    fun completedOldSaveLeavesTheNewEditorDraftAndNavigationUntouched() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val intercept = AtomicBoolean(true)
        val savingContext = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context {
                if (intercept.compareAndSet(true, false)) {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                }
                return context
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = CharacterLibraryStore(savingContext, scope)
        try {
            store.prepareEditor(null)
            store.awaitWorldbook()
            store.updateName("Old saved card")
            store.updateDraft { it.withEdits(description = "Old description") }
            store.updateWorldbook { it.copy(name = "Old worldbook") }
            var callbacks = 0
            store.saveEditor { callbacks++ }
            assertTrue(withContext(Dispatchers.IO) { entered.await(5, TimeUnit.SECONDS) })
            store.discardEditor()
            store.prepareEditor(null)
            val newDraft = store.draft
            store.awaitWorldbook()
            release.countDown()
            withTimeout(10_000) { while (store.busy) delay(1) }
            assertSame(newDraft, store.draft)
            assertEquals("", store.draftName)
            assertEquals("", store.draft?.description)
            assertEquals("", store.editorWorldbook?.name)
            assertEquals("Old completion must not navigate", 0, callbacks)
            store.updateName("New input")
            assertEquals("New input", store.draftName)
            val saved = withContext(Dispatchers.IO) { CharacterRepository.list() }.single()
            assertEquals("Old saved card", saved.card.name)
            assertEquals("Old worldbook", saved.card.worldbookDraft().name)
        } finally {
            release.countDown()
            scope.cancel()
            EtaDatabase.closeForTests()
        }
    }

    @Test
    fun blockedWorldbookReadLeavesEditorResponsiveAndCannotReplaceTheNextCard() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = CharacterLibraryStore(RuntimeEnvironment.getApplication(), scope)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val caller = Thread.currentThread()
        try {
            store.prepareEditor(null)
            store.awaitWorldbook()
            val fields = mapOf<String, JsonElement>(
                "name" to JsonPrimitive("Old book"), "entries" to JsonArray(emptyList()),
            )
            val slowBook = JsonObject(object : Map<String, JsonElement> by fields {
                override fun get(key: String): JsonElement? {
                    if (key == "entries") {
                        assertNotEquals("Parsing must leave the caller thread", caller, Thread.currentThread())
                        entered.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                    }
                    return fields[key]
                }
            })
            store.updateDraft {
                CharacterCard(JsonObject(mapOf("data" to JsonObject(mapOf(
                    "name" to JsonPrimitive("Old card"), "character_book" to slowBook,
                )))))
            }
            assertTrue(withContext(Dispatchers.IO) { entered.await(5, TimeUnit.SECONDS) })
            val previousLoad = CharacterLibraryStore::class.java.getDeclaredField("worldbookLoad").apply {
                isAccessible = true
            }.get(store) as Job
            // The old reader is still blocked while another editor and its input are usable.
            store.prepareEditor(null)
            store.updateName("Latest input")
            assertEquals("Latest input", store.draftName)
            release.countDown()
            withTimeout(5_000) { previousLoad.join() }
            assertEquals("", store.awaitWorldbook().name)
            assertEquals("Latest input", store.draftName)
        } finally {
            release.countDown()
            scope.cancel()
        }
    }

    @Test
    fun saveIncludesLastWorldbookInputOrdinaryEditsAndUnknownFields() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val store = CharacterLibraryStore(context, scope)
        try {
            store.prepareEditor(null)
            store.awaitWorldbook()
            val card = CharacterCardCodec.create("Original").withWorldbook(CharacterBookDraft(
                entries = listOf(CharacterBookEntryDraft(content = "Original content")),
                raw = JsonObject(mapOf("custom_book_field" to JsonPrimitive("preserved"))),
            ))
            store.updateDraft { card }
            store.awaitWorldbook()
            store.updateName("Saved name")
            store.updateWorldbook { it.copy(name = "Edited book") }
            store.updateWorldbook { it.copy(entries = listOf(it.entries.single().copy(content = "Intermediate"))) }
            store.updateWorldbook { it.copy(entries = listOf(it.entries.single().copy(content = "Last keystroke"))) }
            store.updateDraft { it.withEdits(description = "Latest description") }
            assertEquals("Last keystroke", store.editorWorldbook?.entries?.single()?.content)
            val saved = CompletableDeferred<String>()
            store.saveEditor { saved.complete(it) }
            val id = withTimeout(10_000) { saved.await() }
            val result = withContext(Dispatchers.IO) { checkNotNull(CharacterRepository.get(id)).card }
            assertEquals("Saved name", result.name)
            assertEquals("Latest description", result.description)
            assertEquals("Edited book", result.worldbookDraft().name)
            assertEquals("Last keystroke", result.worldbookDraft().entries.single().content)
            assertEquals(JsonPrimitive("preserved"), result.characterBook?.get("custom_book_field"))
        } finally {
            scope.cancel()
            EtaDatabase.closeForTests()
        }
    }

    private suspend fun CharacterLibraryStore.awaitWorldbook(): CharacterBookDraft = withTimeout(5_000) {
        while (isLoadingWorldbook || editorWorldbook == null) delay(1)
        checkNotNull(editorWorldbook)
    }
}
