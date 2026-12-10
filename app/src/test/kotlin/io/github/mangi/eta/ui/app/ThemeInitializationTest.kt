package io.github.mangi.eta.ui.app

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.data.theme.ThemeAdjustments
import io.github.mangi.eta.data.theme.ThemeManifest
import io.github.mangi.eta.data.theme.ThemePackageFormat
import io.github.mangi.eta.data.theme.ThemePart
import io.github.mangi.eta.data.theme.ThemeRuntime
import io.github.mangi.eta.data.theme.ThemeStore
import io.github.mangi.eta.data.theme.ThemeStoreService
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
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
class ThemeInitializationTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun cachedAccessDoesNotWaitForTheInitializationMonitor() {
        val field = ThemeStore::class.java.getDeclaredField("instance").apply { isAccessible = true }
        val original = field.get(null)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val owner = Executors.newSingleThreadExecutor()
        val reader = Executors.newSingleThreadExecutor()
        field.set(null, null)
        val holding = owner.submit {
            synchronized(ThemeStore) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
        }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertNull(reader.submit<ThemeStoreService?> { ThemeStore.cached() }.get(1, TimeUnit.SECONDS))

            val service = Proxy.newProxyInstance(
                ThemeStoreService::class.java.classLoader,
                arrayOf(ThemeStoreService::class.java),
            ) { _, method, _ -> error("Cache lookup called ${method.name}") } as ThemeStoreService
            field.set(null, service)
            assertSame(service, reader.submit<ThemeStoreService?> { ThemeStore.cached() }.get(1, TimeUnit.SECONDS))
        } finally {
            release.countDown()
            try {
                holding.get(5, TimeUnit.SECONDS)
            } finally {
                field.set(null, original)
                reader.shutdownNow()
                owner.shutdownNow()
            }
        }
    }

    @Test
    fun resourcePreparationKeepsContentAndRetainsThePreviousThemeUntilReady() {
        val first = runtime("first")
        val second = runtime("second")
        val fixture = Fixture(first)
        try {
            fixture.mount()
            fixture.pumpUntil { fixture.page?.runtime == first }
            val page = checkNotNull(fixture.page)
            page.editor.edit {
                replace(0, length, "edited draft")
                selection = TextRange(2, 5)
            }
            page.scroll.requestScrollToItem(9, 7)
            fixture.pump()
            val original = checkNotNull(fixture.page)

            val start = fixture.runtimes.size
            fixture.runtime = second
            fixture.pumpUntil { fixture.page?.runtime == second }
            val changed = fixture.runtimes.drop(start)
            assertEquals(first, changed.first())
            assertTrue(changed.all { it == first || it == second })
            assertPageState(original, checkNotNull(fixture.page))

            fixture.runtime = null
            fixture.pump()
            assertNull(fixture.page?.runtime)
            assertPageState(original, checkNotNull(fixture.page))

            fixture.runtime = second
            fixture.pump()
            assertEquals(second, fixture.page?.runtime)
            assertPageState(original, checkNotNull(fixture.page))
        } finally {
            fixture.close()
        }
    }

    private fun runtime(id: String): ThemeRuntime = ThemeRuntime(
        manifest = ThemeManifest(id = id, format = ThemePackageFormat.SUKISU, name = id),
        directory = temporaryFolder.newFolder(id),
        parts = setOf(ThemePart.COLORS),
        adjustments = ThemeAdjustments(),
    )

    private fun assertPageState(original: PageObservation, current: PageObservation) {
        assertSame(original.token, current.token)
        assertSame(original.editor, current.editor)
        assertSame(original.scroll, current.scroll)
        assertEquals("edited draft", current.editor.text.toString())
        assertEquals(TextRange(2, 5), current.editor.selection)
        assertEquals(9, current.scroll.firstVisibleItemIndex)
        assertEquals(7, current.scroll.firstVisibleItemScrollOffset)
    }

    private data class PageObservation(
        val runtime: ThemeRuntime?,
        val token: Any,
        val editor: TextFieldState,
        val scroll: LazyListState,
    )

    private class Fixture(initialRuntime: ThemeRuntime) {
        private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        private val activity = controller.get()
        private val frames = BroadcastFrameClock()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frames)
        private val recomposer = Recomposer(scope.coroutineContext)
        var runtime by mutableStateOf<ThemeRuntime?>(initialRuntime)
        var page: PageObservation? = null
        val runtimes = mutableListOf<ThemeRuntime?>()

        fun mount() {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            activity.setContentView(ComposeView(activity).apply {
                setParentCompositionContext(recomposer)
                setContent {
                    val prepared = rememberPreparedThemeResources(runtime)
                    val token = remember { Any() }
                    val editor = remember { TextFieldState("initial draft") }
                    val scroll = rememberLazyListState()
                    SideEffect {
                        page = PageObservation(prepared?.runtime, token, editor, scroll)
                        runtimes += prepared?.runtime
                    }
                    Column(Modifier.fillMaxSize()) {
                        BasicTextField(state = editor, modifier = Modifier.fillMaxWidth().height(48.dp))
                        LazyColumn(state = scroll, modifier = Modifier.weight(1f)) {
                            items(128) { Spacer(Modifier.fillMaxWidth().height(40.dp)) }
                        }
                    }
                }
            })
        }

        fun pumpUntil(ready: () -> Boolean) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            do {
                pump()
                if (ready()) return
                Thread.yield()
            } while (System.nanoTime() < deadline)
            assertTrue("Theme preparation did not complete", ready())
        }

        fun pump() {
            repeat(5) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idle()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                frames.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                val root = activity.window.decorView
                root.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY),
                )
                root.layout(0, 0, 1080, 2400)
                shadowOf(Looper.getMainLooper()).idle()
            }
        }

        fun close() {
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
