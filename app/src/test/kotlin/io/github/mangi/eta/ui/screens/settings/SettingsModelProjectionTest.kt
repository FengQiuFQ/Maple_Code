package io.github.mangi.eta.ui.screens.settings

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.ComposeView
import io.github.mangi.eta.data.model.CustomProviderSetting
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.ui.model.AgentModelPickerProjector
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class SettingsModelProjectionTest {
    @Test
    fun imageInclusionIsPartOfBothCatalogAndProjectionCacheKeys() {
        val image = Model("image", "gpt-image-test", "Image", outputModalities = listOf(Model.IMAGE_MODALITY))
        val providers = listOf(provider("first").let { it.copy(models = it.models + image) })
        val cache = SettingsModelProjectionCache()
        val main = cache.prepare(providers, "first", "image", includeImageModels = true)

        assertEquals("image", main.picker.selectedModel?.id)
        assertEquals(listOf("first-model", "image"), main.picker.providerGroups.single().models.map { it.id })
        assertSame(main, cache.cached(providers, "first", "image", includeImageModels = true))
        assertNull(cache.cached(providers, "first", "image"))

        val auxiliary = cache.prepare(providers, "first", "image")
        assertNull(auxiliary.picker.selectedModel)
        assertEquals(listOf("first-model"), auxiliary.picker.providerGroups.single().models.map { it.id })
        assertSame(auxiliary, cache.cached(providers, "first", "image"))
        assertNull(cache.cached(providers, "first", "image", includeImageModels = true))

        val restoredMain = cache.prepare(providers, "first", "image", includeImageModels = true)
        assertEquals(main, restoredMain)
    }

    @Test
    fun changingImageInclusionRebuildsTheSameCompositionWithoutReplacingSelection() {
        val image = Model("image", "gpt-image-test", "Image", outputModalities = listOf(Model.IMAGE_MODALITY))
        val providers = listOf(provider("image-provider").copy(models = listOf(image)))
        val fixture = Fixture(providers, "image-provider", "image")
        try {
            fixture.awaitProjection { it.picker.isLoaded }
            assertTrue(fixture.projection?.picker?.providerGroups.isNullOrEmpty())

            fixture.includeImageModels = true
            fixture.awaitProjection { it.picker.isLoaded && it.picker.selectedModel?.id == "image" }
            assertEquals("image", fixture.modelId)
            assertEquals(listOf("image"), fixture.projection?.picker?.providerGroups?.single()?.models?.map { it.id })

            fixture.includeImageModels = false
            fixture.awaitProjection { it.picker.isLoaded && it.picker.providerGroups.isEmpty() }
            assertEquals("image", fixture.modelId)
            assertNull(fixture.projection?.picker?.selectedModel)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun backgroundPreparationPreservesTheExistingPickerAndReusesItsCatalog() {
        val providers = listOf(provider("first"), provider("second"))
        val cache = SettingsModelProjectionCache()
        val first = cache.prepare(providers, "first", "first-model", visibleProviderId = null)
        val second = cache.prepare(providers, "second", "second-model", visibleProviderId = null)

        assertEquals(
            AgentModelPickerProjector.project(providers, "second", "second-model", visibleProviderId = null),
            second.picker.copy(isLoaded = false),
        )
        assertSame(first.picker.providerGroups, second.picker.providerGroups)
        assertSame(second, cache.cached(providers, "second", "second-model", visibleProviderId = null))
        assertNull(cache.cached(providers, "second", "second-model"))
        assertNull(cache.cached(providers.toList(), "second", "second-model", visibleProviderId = null))
    }

    @Test
    fun changedProviderDataDoesNotReuseAnOldModelNameOrDirectory() {
        val initial = listOf(provider("first"))
        val cache = SettingsModelProjectionCache()
        cache.prepare(initial, "first", "first-model")
        val updated = initial.map { it.copy(models = it.models.map { model -> model.copy(displayName = "Updated") }) }

        assertNull(cache.cached(updated, "first", "first-model"))
        assertEquals("Updated", cache.prepare(updated, "first", "first-model").picker.selectedModel?.displayName)
    }

    @Test
    fun secondaryModelKeepsItsOwnCapabilitiesAndInvalidSelectionsKeepTheirFallback() {
        val primaryCapabilities = ModelReasoningCapabilities(supportedEfforts = listOf(ReasoningEffort.LOW))
        val customCapabilities = ModelReasoningCapabilities(supportedEfforts = listOf(ReasoningEffort.HIGH))
        val provider = provider("first").let {
            it.copy(models = listOf(
                it.models.single().copy(reasoningOverride = true, reasoningCapabilitiesOverride = primaryCapabilities),
                Model("custom", "custom", "Custom", reasoningOverride = true, reasoningCapabilitiesOverride = customCapabilities),
            ))
        }
        val providers = listOf(provider)
        val cache = SettingsModelProjectionCache()

        val custom = cache.prepare(providers, "first", "first-model", customModelId = "custom")
        assertEquals("custom", custom.customModel?.model?.id)
        assertEquals(customCapabilities, custom.capabilities)
        assertEquals(primaryCapabilities, custom.pickerCapabilities)

        val fallback = cache.prepare(providers, "first", "first-model", customModelId = "missing")
        assertNull(fallback.customModel)
        assertEquals(primaryCapabilities, fallback.capabilities)
        assertNotNull(fallback.picker.selectedModel)

        val missing = cache.prepare(providers, "first", "missing", customModelId = "missing")
        assertNull(missing.capabilities)
        assertNull(missing.customModel)
    }

    @Test
    fun selectingAnotherModelClearsThePreviousCapabilitiesInTheSameComposition() {
        val high = capabilities(ReasoningEffort.HIGH)
        val low = capabilities(ReasoningEffort.LOW)
        val blockedModels = BlockingModels(listOf(model("second-model", low)))
        val fixture = Fixture(
            providers = listOf(provider("first").copy(models = listOf(model("first-model", high)))),
            providerId = "first",
            modelId = "first-model",
        )
        try {
            fixture.awaitProjection { it.capabilities == high }
            blockedModels.pause()
            fixture.providers = listOf(provider("second").copy(models = blockedModels))
            fixture.providerId = "second"
            fixture.modelId = "second-model"
            fixture.pump()
            assertTrue("The new directory must be preparing in the background", blockedModels.awaitEntered())

            val firstSelection = fixture.observations.first { it.modelId == "second-model" }
            assertFalse(firstSelection.projection.picker.isLoaded)
            assertNull(firstSelection.projection.capabilities)
            assertNull(firstSelection.projection.pickerCapabilities)
            assertNull(fixture.projection?.capabilities)

            blockedModels.release()
            fixture.awaitProjection { it.picker.isLoaded && it.capabilities == low }
            assertEquals("second-model", fixture.projection?.picker?.selectedModel?.id)
            assertEquals(low, fixture.projection?.pickerCapabilities)
        } finally {
            blockedModels.release()
            fixture.close()
        }
    }

    @Test
    fun changingOnlyTheCustomModelInvalidatesCapabilitiesBeforeBackgroundPreparation() {
        val high = capabilities(ReasoningEffort.HIGH)
        val low = capabilities(ReasoningEffort.LOW)
        val blockedModels = BlockingModels(listOf(model("first-model", high), model("custom", low)))
        val providers = listOf(provider("first").copy(models = blockedModels))
        val fixture = Fixture(providers, "first", "first-model", "first-model")
        try {
            fixture.awaitProjection { it.capabilities == high }
            blockedModels.pause()
            fixture.customModelId = "custom"
            fixture.pump()
            assertTrue("The custom model must be preparing in the background", blockedModels.awaitEntered())

            assertSame(providers, fixture.providers)
            val firstSelection = fixture.observations.first { it.customModelId == "custom" }
            assertFalse(firstSelection.projection.picker.isLoaded)
            assertNull(firstSelection.projection.capabilities)
            assertNull(firstSelection.projection.customModel)
            assertNull(fixture.projection?.capabilities)

            blockedModels.release()
            fixture.awaitProjection { it.picker.isLoaded && it.customModel?.model?.id == "custom" }
            assertEquals(low, fixture.projection?.capabilities)
            assertEquals(high, fixture.projection?.pickerCapabilities)
        } finally {
            blockedModels.release()
            fixture.close()
        }
    }

    private fun capabilities(effort: ReasoningEffort) =
        ModelReasoningCapabilities(supportedEfforts = listOf(effort))

    private fun model(id: String, capabilities: ModelReasoningCapabilities) = Model(
        id, id, id,
        reasoningOverride = true,
        reasoningCapabilitiesOverride = capabilities,
    )

    private fun provider(id: String) = CustomProviderSetting(
        id = id,
        name = id,
        baseUrl = "https://example.com/$id",
        apiKey = "test-key",
        models = listOf(Model("$id-model", "$id-model", "$id Model")),
    )

    private class BlockingModels(private val models: List<Model>) : AbstractList<Model>() {
        private val paused = AtomicBoolean(false)
        private val entered = CountDownLatch(1)
        private val released = CountDownLatch(1)
        override val size: Int get() = models.size

        override fun get(index: Int): Model {
            check(Looper.myLooper() != Looper.getMainLooper()) { "Model directory traversed on main thread" }
            if (paused.get()) {
                entered.countDown()
                check(released.await(10, TimeUnit.SECONDS)) { "Model preparation was not released" }
            }
            return models[index]
        }

        fun pause() { paused.set(true) }
        fun awaitEntered(): Boolean = entered.await(5, TimeUnit.SECONDS)
        fun release() { released.countDown() }
    }

    private data class Observation(
        val modelId: String?,
        val customModelId: String?,
        val projection: SettingsModelProjection,
    )

    private class Fixture(
        providers: List<ProviderSetting>,
        providerId: String?,
        modelId: String?,
        customModelId: String? = null,
    ) {
        private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        private val activity = controller.get()
        private val frames = BroadcastFrameClock()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frames)
        private val recomposer = Recomposer(scope.coroutineContext)
        private val view = ComposeView(activity)
        var providers by mutableStateOf(providers, referentialEqualityPolicy())
        var providerId by mutableStateOf(providerId)
        var modelId by mutableStateOf(modelId)
        var customModelId by mutableStateOf(customModelId)
        var includeImageModels by mutableStateOf(false)
        var projection: SettingsModelProjection? = null
            private set
        val observations = mutableListOf<Observation>()

        init {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            view.setParentCompositionContext(recomposer)
            view.setContent {
                val selectedModelId = this.modelId
                val selectedCustomModelId = this.customModelId
                val prepared = rememberSettingsModelProjection(
                    this.providers, this.providerId, selectedModelId, selectedCustomModelId,
                    includeImageModels = this.includeImageModels,
                ).value
                SideEffect {
                    projection = prepared
                    observations += Observation(selectedModelId, selectedCustomModelId, prepared)
                }
            }
            activity.setContentView(view)
        }

        fun awaitProjection(predicate: (SettingsModelProjection) -> Boolean) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (projection?.let(predicate) != true && System.nanoTime() < deadline) {
                pump()
                Thread.yield()
            }
            assertTrue("Expected model projection", projection?.let(predicate) == true)
        }

        fun pump() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idle()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                frames.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                activity.window.decorView.apply {
                    measure(
                        View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY),
                    )
                    layout(0, 0, 1080, 2400)
                }
                shadowOf(Looper.getMainLooper()).idle()
            }
        }

        fun close() {
            view.disposeComposition()
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
