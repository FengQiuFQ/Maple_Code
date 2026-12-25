package io.github.mangi.eta.ui.components

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.ui.model.AgentModelOptionUi
import io.github.mangi.eta.ui.model.AgentModelPickerUiState
import io.github.mangi.eta.ui.model.AgentModelProviderGroupUi
import io.github.mangi.eta.ui.model.AgentModelSetupTarget
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotSame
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
class ModelPickerSheetStateTest {
    @Test
    fun reopeningTheSameSheetUsesTheCompletedListWithoutLoadingOrRescanning() {
        val models = (0 until 80).map { option("reopened", it) }
        val counted = BlockingModels(models).apply { release.countDown() }
        val fixture = Fixture(picker(listOf(group("reopened", counted)), models[40]))
        try {
            fixture.await { fixture.sheet.projection != null }
            val completed = requireNotNull(fixture.sheet.projection)
            val reads = counted.reads.get()
            fixture.showSheet.value = false
            fixture.pump(4)
            fixture.visibleProjections.clear()
            fixture.showSheet.value = true
            fixture.pump(4)

            val reopened = requireNotNull(fixture.sheet.projection)
            assertNotSame(completed.request, reopened.request)
            assertTrue(fixture.visibleProjections.isNotEmpty())
            assertSame(completed.entries, requireNotNull(fixture.visibleProjections.first()).entries)
            assertSame(completed.entries, reopened.entries)
            assertEquals(completed.selectedIndex, reopened.selectedIndex)
            assertEquals(reads, counted.reads.get())
        } finally {
            counted.release.countDown()
            fixture.close()
        }
    }

    @Test
    fun slowDirectoryDoesNotBlockTheSheetAndPositionsSelectionBeforeFirstLayout() {
        val models = (0 until 240).map { option("ready", it) }
        val blocked = BlockingModels(models)
        val source = picker(listOf(group("ready", blocked)), models[180])
        val fixture = Fixture(source)
        try {
            fixture.await { blocked.entered.count == 0L }
            assertNull(fixture.sheet.projection)
            fixture.marker.intValue = 42
            fixture.pump(4)
            assertEquals(42, fixture.displayedMarker)

            blocked.release.countDown()
            fixture.await { fixture.sheet.projection != null }
            fixture.pump(4)
            val projection = requireNotNull(fixture.sheet.projection)
            assertEquals(181, projection.selectedIndex)
            assertEquals(projection.entries.size, fixture.sheet.listState.layoutInfo.totalItemsCount)
            assertEquals(179, fixture.sheet.listState.firstVisibleItemIndex)
            assertSame(models[180], (projection.entries[181] as ModelSheetEntry.Option).model)

            val reads = blocked.reads.get()
            fixture.picker.value = source.copy(isChanging = true)
            fixture.pump(4)
            assertSame(projection, fixture.sheet.projection)
            assertEquals(reads, blocked.reads.get())
        } finally {
            blocked.release.countDown()
            fixture.close()
        }
    }

    @Test
    fun lateResultsFromAnOldDirectoryCannotReplaceTheCurrentDirectory() {
        val oldModels = BlockingModels((0 until 40).map { option("old", it) })
        val fixture = Fixture(picker(listOf(group("old", oldModels))))
        try {
            fixture.await { oldModels.entered.count == 0L }
            val current = option("current", 7)
            fixture.picker.value = picker(listOf(group("current", listOf(current))), current)
            fixture.selectedModelId.value = current.id
            fixture.await {
                fixture.sheet.projection?.entries?.filterIsInstance<ModelSheetEntry.Option>()?.singleOrNull()?.model === current
            }
            val currentProjection = fixture.sheet.projection
            oldModels.release.countDown()
            fixture.await { oldModels.reads.get() == 40 }
            fixture.pump(4)
            assertSame(currentProjection, fixture.sheet.projection)
            assertEquals(listOf("header:current", "model:current:${current.id}"),
                requireNotNull(currentProjection).entries.map { it.key })
        } finally {
            oldModels.release.countDown()
            fixture.close()
        }
    }

    @Test
    fun searchAndProviderFiltersReturnToTheTopAndKeepOriginalOrder() {
        val first = (0 until 100).map { option("first", it) }
        val second = (0 until 60).map { option("second", it) }
        val fixture = Fixture(picker(listOf(group("first", first), group("second", second)), first[80]))
        try {
            fixture.await { fixture.sheet.projection != null }
            fixture.pump(4)
            assertEquals(79, fixture.sheet.listState.firstVisibleItemIndex)

            fixture.query.value = "second"
            fixture.await { fixture.sheet.projection?.request?.query == "second" }
            fixture.pump(4)
            assertEquals(0, fixture.sheet.listState.firstVisibleItemIndex)
            assertEquals(second, requireNotNull(fixture.sheet.projection).entries
                .filterIsInstance<ModelSheetEntry.Option>().map { it.model })

            fixture.sheet.listState.requestScrollToItem(20)
            fixture.pump(4)
            fixture.providerFilter.value = "second"
            fixture.await { fixture.sheet.projection?.request?.providerFilter == "second" }
            fixture.pump(4)
            assertEquals(0, fixture.sheet.listState.firstVisibleItemIndex)
            assertTrue(requireNotNull(fixture.sheet.projection).entries.all { it is ModelSheetEntry.Option })

            fixture.query.value = "no matching model"
            fixture.await { fixture.sheet.projection?.request?.query == "no matching model" }
            assertTrue(requireNotNull(fixture.sheet.projection).entries.isEmpty())

            fixture.query.value = ""
            fixture.providerFilter.value = null
            fixture.await {
                fixture.sheet.projection?.request?.let { it.query.isEmpty() && it.providerFilter == null } == true
            }
            fixture.pump(4)
            assertEquals(0, fixture.sheet.listState.firstVisibleItemIndex)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun followAndMissingKeyRowsKeepTheirPriorityAndDisappearWhenSearching() {
        val ready = option("ready", 1)
        val missing = option("missing", 2)
        val follow = ModelPickerFollowOption("Follow default", "Default model", ready.modelId, ready.providerSourceType)
        val source = picker(listOf(group("ready", listOf(ready))), missing).copy(
            selectedKeyMissing = AgentModelSetupTarget("missing", "Missing key", missing.displayName),
        )
        val fixture = Fixture(source, follow)
        try {
            fixture.await { fixture.sheet.projection != null }
            val projection = requireNotNull(fixture.sheet.projection)
            assertEquals(listOf("follow_primary", "key_missing:missing:${missing.id}", "header:ready", "model:ready:${ready.id}"),
                projection.entries.map { it.key })
            assertEquals(1, projection.selectedIndex)

            fixture.selectedModelId.value = null
            fixture.await {
                fixture.sheet.projection?.request?.let { it.selectedModelId == null } == true
            }
            assertEquals(0, requireNotNull(fixture.sheet.projection).selectedIndex)

            fixture.query.value = "ready"
            fixture.await { fixture.sheet.projection?.request?.query == "ready" }
            assertEquals(listOf("header:ready", "model:ready:${ready.id}"),
                requireNotNull(fixture.sheet.projection).entries.map { it.key })
        } finally {
            fixture.close()
        }
    }

    @Test
    fun secondaryPickerOpensOnItsOwnProviderAndPreviewsWithoutReplacingPrimary() {
        val main = option("main", 1)
        val child = option("child", 2)
        val primary = group("main", listOf(main))
        val secondary = group("child", listOf(child))
        val state = picker(listOf(primary), main).copy(availableProviderGroups = listOf(primary, secondary))
        assertSame(secondary, state.providerTab(null, child.id))
        assertSame(primary, state.providerTab("main", child.id))
        assertSame(primary, state.providerTab(null, null))
        assertSame(primary, state.providerTab(null, "removed"))
        assertSame(main, state.selectedModel)
    }

    @Test
    fun previewFallsBackToSelectedProviderThenClosesWhenOnlyOneRemains() {
        val selected = option("selected", 1)
        val first = group("first", listOf(option("first", 1)))
        val current = group("selected", listOf(selected))
        val preview = group("preview", listOf(option("preview", 1)))
        val source = picker(listOf(current), selected).copy(availableProviderGroups = listOf(first, current, preview))
        assertSame(current, source.providerTab(null))
        assertSame(preview, source.providerTab("preview"))
        assertSame(selected, source.selectedModel)

        val removed = source.copy(availableProviderGroups = listOf(first, current))
        assertSame(current, removed.providerTab("preview"))
        assertNull(removed.copy(availableProviderGroups = listOf(current)).providerTab("preview"))
        assertSame(first, source.copy(availableProviderGroups = listOf(first, preview)).providerTab(null))
    }

    @Test
    fun providerTabsListOneProviderWithoutHeadersAndKeepTheMissingKeyRow() {
        val maple = option("maple", 1)
        val other = option("other", 1)
        val missing = option("missing", 1)
        val source = picker(listOf(group("maple", listOf(maple)), group("other", listOf(other))), missing).copy(
            selectedKeyMissing = AgentModelSetupTarget("missing", "Missing key", missing.displayName),
        )
        fun sheet(selected: String, filter: String, showKeyMissing: Boolean) = projectModelSheet(
            ModelSheetRequest(source, selected, "", filter, null, showKeyMissing, providerTabs = true),
        )

        assertEquals(
            listOf("key_missing:missing:${missing.id}", "model:maple:${maple.id}"),
            sheet(missing.id, "maple", showKeyMissing = true).entries.map { it.key },
        )
        assertEquals(listOf("model:other:${other.id}"), sheet(missing.id, "other", showKeyMissing = false).entries.map { it.key })
        assertEquals(0, sheet(other.id, "other", showKeyMissing = false).selectedIndex)
    }

    private class BlockingModels(private val models: List<AgentModelOptionUi>) : AbstractList<AgentModelOptionUi>() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        private val firstRead = AtomicBoolean(true)
        override val size: Int get() = models.size

        override fun get(index: Int): AgentModelOptionUi {
            check(Looper.myLooper() != Looper.getMainLooper()) { "Model directory was scanned on the UI thread" }
            reads.incrementAndGet()
            if (firstRead.getAndSet(false)) {
                entered.countDown()
                check(release.await(10, TimeUnit.SECONDS)) { "Projection was not released" }
            }
            return models[index]
        }
    }

    private class Fixture(initial: AgentModelPickerUiState, follow: ModelPickerFollowOption? = null) {
        private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        private val activity = controller.get()
        private val frames = BroadcastFrameClock()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frames)
        private val recomposer = Recomposer(scope.coroutineContext)
        val picker = mutableStateOf(initial, referentialEqualityPolicy())
        val selectedModelId = mutableStateOf(initial.selectedModel?.id)
        val query = mutableStateOf("")
        val providerFilter = mutableStateOf<String?>(null)
        val marker = mutableIntStateOf(0)
        val showSheet = mutableStateOf(true)
        var displayedMarker = 0
        val visibleProjections = mutableListOf<ModelSheetProjection?>()
        lateinit var sheet: ModelSheetState

        init {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            activity.setContentView(ComposeView(activity).apply {
                setParentCompositionContext(recomposer)
                setContent {
                    displayedMarker = marker.intValue
                    if (showSheet.value) {
                        val current = rememberModelSheetState(
                            picker.value, selectedModelId.value, query.value, providerFilter.value,
                            follow, showKeyMissing = true,
                        )
                        sheet = current
                        SideEffect { visibleProjections += current.projection }
                        val projection = current.projection
                        LazyColumn(state = current.listState) {
                            if (projection == null) {
                                item(key = "loading") { Spacer(Modifier.height(48.dp)) }
                            } else {
                                items(projection.entries, key = ModelSheetEntry::key) { Spacer(Modifier.height(48.dp)) }
                            }
                        }
                    }
                }
            })
        }

        fun await(condition: () -> Boolean) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            do {
                pump(2)
                if (condition()) return
                Thread.sleep(1)
            } while (System.nanoTime() < deadline)
            assertTrue("The model sheet did not finish its current projection", condition())
        }

        fun pump(count: Int) {
            repeat(count) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idle()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                frames.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                activity.window.decorView.apply {
                    measure(
                        View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY),
                    )
                    layout(0, 0, 320, 640)
                }
                checkNotNull(findRoot(activity.window.decorView)).measureAndLayoutForTest()
                shadowOf(Looper.getMainLooper()).idle()
            }
        }

        private fun findRoot(view: View): ViewRootForTest? {
            if (view is ViewRootForTest) return view
            if (view is ViewGroup) for (index in 0 until view.childCount) {
                findRoot(view.getChildAt(index))?.let { return it }
            }
            return null
        }

        fun close() {
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun modelIdIsHiddenOnlyWhenItRepeatsTheDisplayName() {
        assertTrue(isSameModelName("deepseek-v4", "DeepSeek V4"))
        assertTrue(isSameModelName("claude-opus-5-5", "Claude Opus 5.5"))
        assertTrue(isSameModelName("gpt-6.3-astra", "GPT-6.3 Astra"))
        assertTrue(!isSameModelName("openai/gpt-4o", "GPT-4o"))
        assertTrue(!isSameModelName("gpt-4o", "我的助手"))
    }

    @Test
    fun customProviderMarkUsesTheFirstCharacterOfItsName() {
        assertEquals("M", providerInitial("  my relay"))
        assertEquals("枫", providerInitial("枫叶中转"))
        assertEquals("\uD83D\uDE80", providerInitial("\uD83D\uDE80 rocket"))
        assertEquals("?", providerInitial("   "))
    }

    private fun option(providerId: String, index: Int) = AgentModelOptionUi(
        id = "$providerId-$index", providerId = providerId, providerName = providerId,
        providerSourceType = "custom", modelId = "$providerId-model-$index",
        displayName = "$providerId model $index", contextWindow = 128_000,
    )

    private fun group(id: String, models: List<AgentModelOptionUi>) = AgentModelProviderGroupUi(id, id, "custom", models)

    private fun picker(groups: List<AgentModelProviderGroupUi>, selected: AgentModelOptionUi? = null) =
        AgentModelPickerUiState(providerGroups = groups, selectedModel = selected, isLoaded = true)
}
