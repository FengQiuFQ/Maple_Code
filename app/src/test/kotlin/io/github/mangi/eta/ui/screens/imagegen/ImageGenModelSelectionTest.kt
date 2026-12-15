package io.github.mangi.eta.ui.screens.imagegen

import io.github.mangi.eta.data.account.MapleAccountGroup
import io.github.mangi.eta.data.account.MapleFailureKind
import io.github.mangi.eta.data.account.MapleInferencePurpose
import io.github.mangi.eta.data.account.MapleInferenceVerification
import io.github.mangi.eta.data.account.MapleModelConnection
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleSessionIdentity
import io.github.mangi.eta.data.model.ImageGenAspectRatio
import io.github.mangi.eta.data.model.ImageGenBackend
import io.github.mangi.eta.data.model.ImageGenCredentials
import io.github.mangi.eta.data.model.ImageGenSettings
import io.github.mangi.eta.data.model.Model
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageGenModelSelectionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val identity = MapleSessionIdentity(8, 1)
    private val groups = listOf(MapleAccountGroup("chat", "", 1.0), MapleAccountGroup("images", "", 1.0))

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun catalogConnectionDoesNotChangeForModelOrImageOptions() {
        val settings = ImageGenSettings(backend = ImageGenBackend.OPENAI_COMPATIBLE)
        val credentials = ImageGenCredentials(openAiApiKey = "fixture-key")
        val first = ImageGenCatalogConnection.of(settings, credentials)
        val changed = settings.copy(
            enabled = true,
            defaultAspectRatio = ImageGenAspectRatio.RATIO_16_9,
            openAi = settings.openAi.copy(model = "other-image-model", quality = "high"),
        )

        assertEquals(first, ImageGenCatalogConnection.of(changed, credentials))
        assertNotEquals(first, ImageGenCatalogConnection.of(settings, credentials.copy(openAiApiKey = "new-key")))
        assertNotEquals(first, ImageGenCatalogConnection.of(settings.copy(openAi = settings.openAi.copy(baseUrl = "https://fixture.invalid/v1")), credentials))
        assertFalse(first.toString().contains("fixture-key"))
    }

    @Test
    fun preparingThePageDoesNotRequestEveryGroupOrChangeTheChatSelection() = runBlocking {
        val reads = AtomicInteger()
        val store = ImageGenMapleStore(scope, readModels = { reads.incrementAndGet(); MapleResult.Success(listOf(model("image"))) }, onConnected = {})

        store.prepare(identity, groups, null, null)

        assertEquals(0, reads.get())
        assertNull(store.group)
        assertFalse(store.canConnect)
        store.selectGroup("images")
        await { store.loaded }
        assertEquals(1, reads.get())
        assertEquals("images", store.group)
        assertTrue(store.canConnect)
    }

    @Test
    fun savedImageGroupAndModelAreRestoredWithoutGuessingAGroupName() = runBlocking {
        val store = ImageGenMapleStore(scope, readModels = { MapleResult.Success(listOf(model("one"), model("two"))) }, onConnected = {})

        store.prepare(identity, groups, "images", "two")
        await { store.loaded }

        assertEquals("images", store.group)
        assertEquals("two", store.modelId)
        assertTrue(store.canConnect)
    }

    @Test
    fun changingGroupDiscardsALateCatalogEvenIfTheReaderIgnoresCancellation() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val store = ImageGenMapleStore(scope, readModels = { group ->
            if (group == "chat") withContext(NonCancellable) {
                started.complete(Unit)
                release.await()
            }
            MapleResult.Success(listOf(model(group)))
        }, onConnected = {})
        store.prepare(identity, groups, null, null)
        store.selectGroup("chat")
        withTimeout(5_000) { started.await() }
        store.selectGroup("images")
        await { store.loaded }
        release.complete(Unit)
        delay(30)

        assertEquals("images", store.group)
        assertEquals(listOf("images"), store.models.map { it.modelId })
    }

    @Test
    fun changingAccountDiscardsTheOldGroupsModelAndPendingRead() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val store = ImageGenMapleStore(scope, readModels = {
            withContext(NonCancellable) { started.complete(Unit); release.await() }
            MapleResult.Success(listOf(model("old-account")))
        }, onConnected = {})
        store.prepare(identity, groups, null, null)
        store.selectGroup("images")
        withTimeout(5_000) { started.await() }

        store.prepare(MapleSessionIdentity(9, 2), groups.take(1), null, null)
        release.complete(Unit)
        delay(30)

        assertNull(store.group)
        assertTrue(store.models.isEmpty())
        assertFalse(store.loading)
        assertFalse(store.canConnect)
    }

    @Test
    fun metadataRefreshKeepsTheCurrentImageSelectionAndDoesNotReload() = runBlocking {
        val reads = AtomicInteger()
        val store = ImageGenMapleStore(scope, readModels = { reads.incrementAndGet(); MapleResult.Success(listOf(model("one"))) }, onConnected = {})
        store.prepare(identity, groups, "images", "one")
        await { store.loaded }

        store.prepare(identity, groups.map { it.copy(label = "New name") }, "images", "one")

        assertEquals(1, reads.get())
        assertEquals("images", store.group)
        assertEquals("New name", store.groups.last().displayName)
        assertEquals("one", store.modelId)
    }

    @Test
    fun emptyAndFailedImageCatalogsDoNotEnableConnect() = runBlocking {
        val store = ImageGenMapleStore(scope, readModels = { group ->
            if (group == "chat") MapleResult.Success(emptyList()) else MapleResult.Failure(MapleFailureKind.Network, "network detail")
        }, onConnected = {})
        store.prepare(identity, groups, null, null)
        store.selectGroup("chat")
        await { store.loaded }
        assertFalse(store.canConnect)

        store.selectGroup("images")
        await { !store.loading }
        assertEquals("network detail", store.error)
        assertFalse(store.canConnect)
    }

    @Test
    fun proofCancellationDoesNotReportAConnectionAndActualReceiptCompletesOnce() = runBlocking {
        var verification: MapleInferenceVerification? = MapleInferenceVerification(listOf("password"), purpose = MapleInferencePurpose.IMAGE)
        val completions = AtomicInteger()
        val store = ImageGenMapleStore(
            scope,
            readModels = { MapleResult.Success(listOf(model("one"))) },
            connect = { _, _ -> MapleResult.Failure(MapleFailureKind.Rejected, "verification") },
            currentVerification = { verification },
            cancelVerification = { verification = null },
            onConnected = { completions.incrementAndGet() },
        )
        store.prepare(identity, groups, "images", "one")
        await { store.canConnect }
        store.connectSelected()
        await { store.awaitingVerification }
        assertNull(store.error)
        verification = null
        store.verificationChanged(null)
        assertEquals(0, completions.get())
        assertFalse(store.awaitingVerification)

        verification = MapleInferenceVerification(listOf("password"), purpose = MapleInferencePurpose.IMAGE)
        await { !store.connecting }
        store.connectSelected()
        await { store.awaitingVerification }
        val receipt = MapleModelConnection("image", "images", "fixture", "****", 1, 12)
        store.acceptConnection(receipt)
        store.acceptConnection(receipt)
        assertEquals(1, completions.get())
        assertFalse(store.awaitingVerification)
    }

    @Test
    fun selectingAnotherImageTargetCancelsOnlyThePendingImageVerification() = runBlocking {
        var verification = MapleInferenceVerification(listOf("password"), purpose = MapleInferencePurpose.IMAGE)
        val cancels = AtomicInteger()
        val store = ImageGenMapleStore(
            scope,
            readModels = { MapleResult.Success(listOf(model("one"), model("two"))) },
            connect = { _, _ -> MapleResult.Failure(MapleFailureKind.Rejected, "verification") },
            currentVerification = { verification },
            cancelVerification = { cancels.incrementAndGet() },
            onConnected = {},
        )
        store.prepare(identity, groups, "images", "one")
        await { store.canConnect }
        store.connectSelected()
        await { store.awaitingVerification && !store.connecting }
        verification = verification.copy(purpose = MapleInferencePurpose.CHAT)
        store.selectModel("two")

        assertEquals(0, cancels.get())
        assertFalse(store.awaitingVerification)
        assertEquals("two", store.modelId)
    }

    @Test
    fun leavingDuringDirectConnectionCancelsTheAccountActionOnceAndIgnoresTheLateReceipt() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()
        val cancels = AtomicInteger()
        val completions = AtomicInteger()
        val store = ImageGenMapleStore(
            scope,
            readModels = { MapleResult.Success(listOf(model("one"))) },
            connect = { _, _ ->
                withContext(NonCancellable) {
                    started.complete(Unit)
                    release.await()
                    finished.complete(Unit)
                    MapleResult.Success(MapleModelConnection("image", "images", "fixture", "****", 1, 12))
                }
            },
            currentVerification = { null },
            cancelVerification = { cancels.incrementAndGet() },
            onConnected = { completions.incrementAndGet() },
        )
        store.prepare(identity, groups, "images", "one")
        await { store.canConnect }
        store.connectSelected()
        withTimeout(5_000) { started.await() }

        store.cancel()
        store.cancel()
        release.complete(Unit)
        withTimeout(5_000) { finished.await() }
        delay(30)

        assertEquals(1, cancels.get())
        assertEquals(0, completions.get())
        assertFalse(store.connecting)
        assertFalse(store.awaitingVerification)
    }

    @Test
    fun leavingAnImageConnectionDoesNotCancelAnUnrelatedChatVerification() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val cancels = AtomicInteger()
        val store = ImageGenMapleStore(
            scope,
            readModels = { MapleResult.Success(listOf(model("one"))) },
            connect = { _, _ ->
                started.complete(Unit)
                release.await()
                MapleResult.Failure(MapleFailureKind.Rejected, "cancelled")
            },
            currentVerification = { MapleInferenceVerification(listOf("password"), purpose = MapleInferencePurpose.CHAT) },
            cancelVerification = { cancels.incrementAndGet() },
            onConnected = { error("Cancelled image action must not complete") },
        )
        store.prepare(identity, groups, "images", "one")
        await { store.canConnect }
        store.connectSelected()
        withTimeout(5_000) { started.await() }

        store.cancel()
        release.complete(Unit)

        assertEquals(0, cancels.get())
        assertFalse(store.connecting)
    }

    private fun model(id: String): Model = Model(id, id, id)

    private suspend fun await(condition: () -> Boolean) = withTimeout(5_000) { while (!condition()) delay(5) }
}
