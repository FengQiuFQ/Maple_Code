package io.github.mangi.eta.ui.screens.providers

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.model.CustomProviderSetting
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.provider.CommunityCatalog
import io.github.mangi.eta.data.provider.CommunityCatalogModel
import io.github.mangi.eta.data.provider.CommunityCatalogProvider
import io.github.mangi.eta.data.provider.CommunityCatalogSource
import io.github.mangi.eta.data.repository.catalog.RemoteModelCatalog
import io.github.mangi.eta.ui.state.CommunityCatalogStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class ProviderModelsAsyncTest {
    @Test
    fun fixturePublishesBackgroundProduceStateResult() {
        val f = Fixture(emptyList(), probeOnly = true)
        try {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (f.probeValue != 1 && System.nanoTime() < deadline) {
                f.pump()
                Thread.yield()
            }
            assertTrue("Background state must publish through the fixture: ${f.diagnostics()}", f.probeValue == 1)
        } finally {
            f.close()
        }
    }

    @Test
    fun pageStaysResponsiveAndReplacedDirectoryDiscardsItsLateResult() {
        val slow = BlockingModels(Model(id = "slow", modelId = "slow", displayName = "Slow model"))
        val f = Fixture(slow)
        try {
            f.pump()
            assertTrue("Preparation must start in the background", slow.entered.await(5, TimeUnit.SECONDS))
            f.models = listOf(Model(id = "fast", modelId = "fast", displayName = "Fast model"))
            f.awaitText("Fast model")
            assertFalse(f.texts().contains("Slow model"))
            slow.release.countDown()
            f.pump()
            assertTrue(f.texts().contains("Fast model"))
            assertFalse(f.texts().contains("Slow model"))
        } finally {
            slow.release.countDown()
            f.close()
        }
    }

    @Test
    fun replacedDirectoryImmediatelyRemovesPreviouslyActionableModels() {
        val replacement = BlockingModels(Model(id = "new", modelId = "new", displayName = "New model"))
        val f = Fixture(listOf(Model(id = "old", modelId = "old", displayName = "Old model")))
        try {
            f.awaitText("Old model")
            assertTrue(f.isModelActionable("Old model"))
            f.models = replacement
            f.pump()
            assertTrue("Replacement must prepare in the background", replacement.entered.await(5, TimeUnit.SECONDS))
            assertFalse("Old models must stop accepting edits before the replacement is ready", f.isModelActionable("Old model"))
            replacement.release.countDown()
            f.awaitText("New model")
            assertTrue(f.isModelActionable("New model"))
            assertFalse(f.texts().contains("Old model"))
        } finally {
            replacement.release.countDown()
            f.close()
        }
    }

    @Test
    fun rapidSearchChangesInvalidateRowsBeforeEffectsResume() {
        val f = Fixture(listOf(
            Model(id = "alpha", modelId = "alpha", displayName = "Alpha model"),
            Model(id = "beta", modelId = "beta", displayName = "Beta model"),
        ))
        try {
            f.awaitText("Alpha model")
            f.awaitText("Beta model")
            f.pauseEffects()
            f.setQuery("Alpha")
            f.pump()
            assertFalse("Rows from the previous query must be invalidated synchronously", f.isModelActionable("Alpha model"))
            assertFalse(f.isModelActionable("Beta model"))
            f.setQuery("Beta")
            f.pump()
            assertFalse(f.isModelActionable("Alpha model"))
            assertFalse(f.isModelActionable("Beta model"))
            f.resumeEffects()
            f.awaitText("Beta model")
            assertTrue(f.isModelActionable("Beta model"))
            assertFalse("A queued, cancelled query must not publish its result", f.texts().contains("Alpha model"))
        } finally {
            f.close()
        }
    }

    @Test
    fun remoteImportQueryChangeDisablesOldRowsAndSelectAllUntilPrepared() {
        val f = Fixture(listOf(
            Model(id = "alpha", modelId = "alpha", displayName = "Alpha model"),
            Model(id = "beta", modelId = "beta", displayName = "Beta model"),
        ), screen = Screen.REMOTE_IMPORT)
        try {
            f.awaitText("Alpha model")
            f.awaitText("Beta model")
            f.pauseEffects()
            f.setQuery("Beta")
            f.pump()
            assertFalse(f.isModelActionable("Alpha model"))
            assertFalse(f.isModelActionable("Beta model"))
            assertFalse("Select all must not select the previous query", f.isModelActionable("Select all"))
            f.resumeEffects()
            f.awaitText("Beta model")
            assertFalse(f.texts().contains("Alpha model"))
            f.clickText("Select all")
            f.pump()
            assertEquals(setOf("beta"), f.selectedModelIds)
        } finally {
            f.close()
        }
    }

    @Test
    fun catalogProviderWhitespaceQueryInvalidatesIdenticalResultsBeforeProducerRuns() =
        assertCatalogWhitespaceQueryInvalidatesResults(Screen.COMMUNITY_PROVIDERS, "Alpha provider", "Beta provider")

    @Test
    fun catalogModelWhitespaceQueryInvalidatesIdenticalResultsBeforeProducerRuns() =
        assertCatalogWhitespaceQueryInvalidatesResults(Screen.COMMUNITY_MODELS, "Alpha model", "Beta model")

    private fun assertCatalogWhitespaceQueryInvalidatesResults(screen: Screen, first: String, second: String) {
        val f = Fixture(emptyList(), screen = screen)
        try {
            f.awaitText(first)
            f.awaitText(second)
            for (query in listOf(" ", "")) {
                f.pauseEffects()
                f.setQuery(query)
                f.pump()
                assertFalse("Even identical results belong to the old query", f.isModelActionable(first))
                assertFalse(f.isModelActionable(second))
                f.resumeEffects()
                f.awaitText(first)
                f.awaitText(second)
            }
        } finally {
            f.close()
        }
    }

    private enum class Screen { MODEL_LIST, REMOTE_IMPORT, COMMUNITY_PROVIDERS, COMMUNITY_MODELS }

    private class BlockingModels(private val model: Model) : AbstractList<Model>() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        override val size: Int get() = 1

        override fun get(index: Int): Model {
            check(Looper.myLooper() != Looper.getMainLooper()) { "Directory traversed on main thread" }
            entered.countDown()
            check(release.await(10, TimeUnit.SECONDS)) { "Directory preparation was not released" }
            return model
        }
    }

    private class PausableEffects : CoroutineDispatcher() {
        private val pending = ArrayDeque<Pair<CoroutineContext, Runnable>>()
        private var paused = false

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            synchronized(pending) { pending.addLast(context to block) }
        }

        fun pause() { synchronized(pending) { paused = true } }

        fun resume() { synchronized(pending) { paused = false } }

        fun runPending() {
            check(Looper.myLooper() == Looper.getMainLooper())
            while (true) {
                val task = synchronized(pending) {
                    if (paused) null else pending.removeFirstOrNull()
                } ?: return
                task.second.run()
            }
        }

        val queuedCount: Int get() = synchronized(pending) { pending.size }
    }

    private class Fixture(
        initialModels: List<Model>,
        probeOnly: Boolean = false,
        screen: Screen = Screen.MODEL_LIST,
    ) {
        private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        private val activity = controller.get()
        private val frames = BroadcastFrameClock()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frames)
        private val effects = PausableEffects()
        private val recomposer = Recomposer(scope.coroutineContext + effects)
        private val view = ComposeView(activity)
        private val listState = LazyListState()
        private var rootCompositions = 0
        var models by mutableStateOf(initialModels, referentialEqualityPolicy())
        var probeValue = 0
            private set
        var selectedModelIds by mutableStateOf(emptySet<String>())
            private set

        init {
            AppStrings.init(activity)
            SettingsDataStore.init(activity)
            val connection = CustomProviderSetting(id = "fixture", name = "Fixture", baseUrl = "https://example.invalid")
            val remoteImport = RemoteModelImport(RemoteModelCatalog(initialModels, connection, null), initialModels)
            val catalogStore = CommunityCatalogStore(activity, scope)
            if (screen == Screen.COMMUNITY_PROVIDERS || screen == Screen.COMMUNITY_MODELS) {
                val catalogModels = listOf("Alpha", "Beta").map { name ->
                    CommunityCatalogModel(name.lowercase(), "$name model", 128000, listOf("text"), null, false, null, null)
                }
                val catalog = CommunityCatalog(
                    providers = listOf("Alpha", "Beta").map { name ->
                        CommunityCatalogProvider(name.lowercase(), "$name provider", "https://example.invalid", catalogModels)
                    },
                    source = CommunityCatalogSource.ONLINE,
                    fetchedAt = System.currentTimeMillis(),
                )
                @Suppress("UNCHECKED_CAST")
                val state = CommunityCatalogStore::class.java.getDeclaredField("catalog\$delegate").apply {
                    isAccessible = true
                }.get(catalogStore) as MutableState<CommunityCatalog?>
                state.value = catalog
            }
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            view.setParentCompositionContext(recomposer)
            view.setContent {
                SideEffect { rootCompositions++ }
                if (probeOnly) {
                    val prepared = produceState(0) {
                        value = withContext(Dispatchers.Default) { 1 }
                    }.value
                    SideEffect { probeValue = prepared }
                } else MiuixTheme {
                    when (screen) {
                        Screen.MODEL_LIST -> ProviderModelsTab(
                            provider = connection.copy(models = models),
                            scope = scope,
                            contentSidePadding = 0.dp,
                            listState = listState,
                        )
                        Screen.REMOTE_IMPORT -> RemoteModelImportContent(
                            pending = remoteImport,
                            selected = selectedModelIds,
                            onSelectionChange = { selectedModelIds = it },
                            confirmText = "Import",
                            onConfirm = {},
                        )
                        Screen.COMMUNITY_PROVIDERS -> CommunityCatalogScreen(catalogStore, {}, {})
                        Screen.COMMUNITY_MODELS -> CommunityCatalogProviderScreen("alpha", catalogStore, {}, {})
                    }
                }
            }
            activity.setContentView(view)
        }

        fun awaitText(text: String) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (text !in texts() && System.nanoTime() < deadline) {
                pump()
                Thread.yield()
            }
            assertTrue("Expected directory result: $text; ${diagnostics()}", text in texts())
        }

        fun diagnostics(): String =
            "texts=${texts()}, rootCompositions=$rootCompositions, effects=${effects.queuedCount}, probe=$probeValue, " +
                "recomposer=${recomposer.currentState.value}, pending=${recomposer.hasPendingWork}, " +
                "view=${view.width}x${view.height}, density=${activity.resources.displayMetrics.density}, " +
                "viewport=${listState.layoutInfo.viewportSize}, totalItems=${listState.layoutInfo.totalItemsCount}, " +
                "visible=${listState.layoutInfo.visibleItemsInfo.map { it.key to it.size }}"

        fun pauseEffects() = effects.pause()

        fun resumeEffects() = effects.resume()

        fun setQuery(query: String) {
            val search = nodes().single { it.config.contains(SemanticsActions.SetText) }
            assertTrue(search.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(query)))
        }

        fun isModelActionable(text: String): Boolean {
            fun containsText(node: SemanticsNode): Boolean =
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } ||
                    node.children.any(::containsText)
            return nodes().any {
                it.config.contains(SemanticsActions.OnClick) &&
                    !it.config.contains(SemanticsProperties.Disabled) && containsText(it)
            }
        }

        fun clickText(text: String) {
            fun containsText(node: SemanticsNode): Boolean =
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } ||
                    node.children.any(::containsText)
            val node = nodes().first {
                it.config.contains(SemanticsActions.OnClick) &&
                    !it.config.contains(SemanticsProperties.Disabled) && containsText(it)
            }
            assertTrue(node.config[SemanticsActions.OnClick].action!!.invoke())
        }

        fun pump() {
            repeat(4) {
                effects.runPending()
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idle()
                effects.runPending()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                frames.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                activity.window.decorView.apply {
                    measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY))
                    layout(0, 0, 1080, 2400)
                }
                checkNotNull(findRoot(activity.window.decorView)).measureAndLayoutForTest()
                shadowOf(Looper.getMainLooper()).idle()
            }
        }

        fun texts(): List<String> = nodes().flatMap {
            it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text }
        }

        private fun findRoot(view: View): ViewRootForTest? {
            if (view is ViewRootForTest) return view
            if (view is ViewGroup) for (index in 0 until view.childCount) {
                findRoot(view.getChildAt(index))?.let { return it }
            }
            return null
        }

        private fun nodes(): List<SemanticsNode> {
            val nodes = mutableListOf<SemanticsNode>()
            fun visit(view: View) {
                if (view is AbstractComposeView) {
                    val child = view.getChildAt(0)
                    if (child != null) {
                        val owner = child.javaClass.getMethod("getSemanticsOwner").invoke(child)
                        val root = owner.javaClass.getMethod("getUnmergedRootSemanticsNode").invoke(owner) as SemanticsNode
                        fun collect(node: SemanticsNode) {
                            nodes += node
                            node.children.forEach(::collect)
                        }
                        collect(root)
                    }
                }
                if (view is ViewGroup) for (i in 0 until view.childCount) visit(view.getChildAt(i))
            }
            visit(activity.window.decorView)
            return nodes
        }

        fun close() {
            effects.resume()
            view.disposeComposition()
            recomposer.cancel()
            scope.cancel()
            effects.runPending()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
