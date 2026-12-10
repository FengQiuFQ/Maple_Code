package io.github.mangi.eta.ui.screens.lore

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.lore.ContextExtensionsData
import io.github.mangi.eta.data.lore.ContextExtensionsRepository
import io.github.mangi.eta.data.lore.LoreBook
import io.github.mangi.eta.data.lore.LoreEntry
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertFalse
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
class LoreBookSearchAsyncTest {
    @Test
    fun loadingComponentPublishesVisibleTextAlongsideItsAnimatedIndicator() {
        val fixture = Fixture(emptyList(), loadingOnly = true)
        try {
            fixture.awaitVisible(fixture.loadingLabel)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun changedSearchImmediatelyRemovesOldActionsBeforeItsEffectCanResume() {
        val entries = BlockableEntries(List(12) {
            LoreEntry(id = "$it", name = when (it) { 0 -> "Alpha entry"; 1 -> "Beta entry"; else -> "Other $it" })
        })
        val fixture = Fixture(entries)
        try {
            fixture.scrollToSearch()
            fixture.setQuery("Alpha")
            fixture.awaitOnly("Alpha entry", "Beta entry")
            entries.blockNextRead.set(true)
            fixture.pauseEffects()
            fixture.setQuery("Other")
            fixture.pump()
            assertFalse("The old result must stop accepting clicks in this composition", fixture.isActionable("Alpha entry"))
            // New Lazy rows also animate through the effect dispatcher. Let UI effects run,
            // while the actual directory read stays blocked on its Default worker.
            fixture.resumeEffects()
            fixture.pump()
            assertTrue("Search must be waiting on the background worker", entries.entered.await(5, TimeUnit.SECONDS))
            fixture.awaitVisible(fixture.loadingLabel)
            assertTrue("Only the list should wait", fixture.isActionable(fixture.createLabel))
            assertFalse("Pending search is not an empty result", fixture.noMatchLabel in fixture.texts())
            fixture.setQuery("Beta")
            fixture.pump()
            assertFalse(fixture.isActionable("Alpha entry"))
            fixture.awaitOnly("Beta entry", "Alpha entry")
            entries.release.countDown()
            assertTrue("Late search worker must complete", entries.finished.await(5, TimeUnit.SECONDS))
            fixture.pump()
            assertTrue("Latest result must survive the late completion", fixture.isActionable("Beta entry"))
            assertFalse("Cancelled search must not publish", fixture.texts().any { it.startsWith("Other ") })
        } finally {
            entries.release.countDown()
            fixture.close()
        }
    }

    private class BlockableEntries(private val entries: List<LoreEntry>) : AbstractList<LoreEntry>() {
        val blockNextRead = AtomicBoolean(false)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        override val size get() = entries.size
        override fun get(index: Int): LoreEntry {
            if (Looper.myLooper() != Looper.getMainLooper() && blockNextRead.compareAndSet(true, false)) {
                entered.countDown()
                check(release.await(10, TimeUnit.SECONDS)) { "Background search was not released" }
            }
            if (index == lastIndex && entered.count == 0L && release.count == 0L &&
                Looper.myLooper() != Looper.getMainLooper()) {
                finished.countDown()
            }
            return entries[index]
        }
    }

    @Test
    fun blankAndFilteredQueriesNeverCompareTheEntryDirectoryOnMain() {
        val source = object : AbstractList<LoreEntry>() {
            override val size = 12
            override fun get(index: Int) = LoreEntry(id = "$index", name = "Entry $index")
            override fun equals(other: Any?): Boolean {
                check(Looper.myLooper() != Looper.getMainLooper()) { "Entry directory compared on main" }
                return super.equals(other)
            }
            override fun hashCode() = System.identityHashCode(this)
        }
        val fixture = Fixture(source)
        try {
            fixture.scrollToSearch()
            fixture.setQuery(" ")
            fixture.pump()
            assertTrue("Blank search must retain the original rows immediately", fixture.isActionable("Entry 0"))
            fixture.setQuery("Entry 1")
            fixture.awaitOnly("Entry 1", "Entry 0")
            fixture.setQuery("")
            fixture.pump()
            assertTrue(fixture.isActionable("Entry 0"))
        } finally {
            fixture.close()
        }
    }

    private class PausableEffects : CoroutineDispatcher() {
        private val pending = ArrayDeque<Runnable>()
        var paused = false
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            synchronized(pending) { pending.addLast(block) }
        }
        fun runPending() {
            while (!paused) {
                val block = synchronized(pending) { pending.removeFirstOrNull() } ?: return
                block.run()
            }
        }
    }

    private class Fixture(entries: List<LoreEntry>, loadingOnly: Boolean = false) {
        @Suppress("UNCHECKED_CAST")
        private val state = ContextExtensionsRepository::class.java.getDeclaredField("mutableState").apply {
            isAccessible = true
        }.get(null) as MutableStateFlow<ContextExtensionsData>
        private val previous = state.value
        private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        private val activity = controller.get()
        private val frames = BroadcastFrameClock()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frames)
        private val effects = PausableEffects()
        private val recomposer = Recomposer(scope.coroutineContext + effects)
        private val view = ComposeView(activity)
        val createLabel = activity.getString(R.string.maple_lore_entry_create)
        val loadingLabel = activity.getString(R.string.maple_state_loading)
        val noMatchLabel = activity.getString(R.string.maple_lore_search_no_match)

        init {
            AppStrings.init(activity)
            state.value = ContextExtensionsData(books = listOf(LoreBook(id = "book", name = "Worldbook", entries = entries)))
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            view.setParentCompositionContext(recomposer)
            view.setContent {
                MiuixTheme {
                    if (loadingOnly) MapleLoadingState(text = loadingLabel)
                    else LoreBookDetailScreen("book", onBack = {}, onEditEntry = {})
                }
            }
            activity.setContentView(view)
        }

        fun pauseEffects() { effects.paused = true }
        fun resumeEffects() { effects.paused = false }

        fun scrollToSearch() {
            pump()
            val scroll = nodes().firstNotNullOf { it.config.getOrNull(SemanticsActions.ScrollToIndex)?.action }
            assertTrue(scroll(3)) // Book heading/card, entry heading, then search.
            pump()
        }

        fun setQuery(query: String) {
            val search = nodes().single { it.config.contains(SemanticsActions.SetText) }
            assertTrue(search.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(query)))
        }

        fun awaitOnly(expected: String, absent: String) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            do {
                pump()
                if (isActionable(expected) && absent !in texts()) return
                Thread.yield()
            } while (System.nanoTime() < deadline)
            assertTrue("Expected current search row $expected; ${diagnostics()}", isActionable(expected))
            assertFalse("Previous search must be removed", absent in texts())
        }

        fun awaitVisible(text: String) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            do {
                pump()
                if (isVisible(text)) return
                Thread.yield()
            } while (System.nanoTime() < deadline)
            assertTrue("Pending search should visibly show $text; ${diagnostics()}", isVisible(text))
        }

        private fun isVisible(text: String): Boolean = nodes().any { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } &&
                node.boundsInRoot.let { it.width > 0f && it.height > 0f &&
                    it.right > 0f && it.bottom > 0f && it.left < view.width && it.top < view.height }
        }

        private fun diagnostics(): String =
            "view=${view.width}x${view.height}, density=${activity.resources.displayMetrics.density}, " +
                "effectsPaused=${effects.paused}, recomposer=${recomposer.currentState.value}, " +
                "lazy=${lazyListState()?.let { state ->
                    val info = state.layoutInfo
                    "total=${info.totalItemsCount}, viewport=${info.viewportSize}, first=${state.firstVisibleItemIndex}, " +
                        "visible=${info.visibleItemsInfo.map { "${it.key}@${it.offset}+${it.size}" }}"
                }}, " +
                "textBounds=${nodes().mapNotNull { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.takeIf { it.isNotEmpty() }
                        ?.let { text -> text.map { it.text } to node.boundsInRoot }
                }}"

        private fun lazyListState(): LazyListState? {
            val action = nodes().firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.ScrollToIndex)?.action }
                ?: return null
            fun find(value: Any?, depth: Int): LazyListState? {
                if (value is LazyListState) return value
                if (value == null || depth == 0) return null
                return value.javaClass.declaredFields.asSequence()
                    .filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) &&
                        it.type.name.startsWith("androidx.compose.foundation.lazy") }
                    .firstNotNullOfOrNull { field ->
                        runCatching { field.isAccessible = true; find(field.get(value), depth - 1) }.getOrNull()
                    }
            }
            return find(action, 5)
        }

        fun isActionable(text: String): Boolean {
            fun containsText(node: SemanticsNode): Boolean =
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } ||
                    node.children.any(::containsText)
            return nodes().any {
                it.config.contains(SemanticsActions.OnClick) &&
                    !it.config.contains(SemanticsProperties.Disabled) && containsText(it)
            }
        }

        fun texts() = nodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } }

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

        private fun findRoot(view: View): ViewRootForTest? {
            if (view is ViewRootForTest) return view
            if (view is ViewGroup) for (index in 0 until view.childCount) {
                findRoot(view.getChildAt(index))?.let { return it }
            }
            return null
        }

        private fun nodes(): List<SemanticsNode> {
            val result = mutableListOf<SemanticsNode>()
            fun visit(view: View) {
                if (view is AbstractComposeView) view.getChildAt(0)?.let { child ->
                    val owner = child.javaClass.getMethod("getSemanticsOwner").invoke(child)
                    val root = owner.javaClass.getMethod("getUnmergedRootSemanticsNode").invoke(owner) as SemanticsNode
                    fun collect(node: SemanticsNode) {
                        result += node
                        node.children.forEach(::collect)
                    }
                    collect(root)
                }
                if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
            }
            visit(activity.window.decorView)
            return result
        }

        fun close() {
            resumeEffects()
            view.disposeComposition()
            recomposer.cancel()
            scope.cancel()
            effects.runPending()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            state.value = previous
        }
    }
}
