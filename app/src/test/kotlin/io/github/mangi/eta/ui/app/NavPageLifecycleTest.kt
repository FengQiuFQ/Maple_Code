package io.github.mangi.eta.ui.app

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.mangi.eta.ui.components.rememberPageRenderSnapshot
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper
import top.yukonga.miuix.kmp.nav.core.LocalNavTransitionScope
import top.yukonga.miuix.kmp.nav.runtime.NavChange
import top.yukonga.miuix.kmp.nav.transition.NavGesture
import top.yukonga.miuix.kmp.nav.transition.NavRole
import top.yukonga.miuix.kmp.nav.transition.NavTransitionScope

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class NavPageLifecycleTest {
    @Test
    fun incomingPageLoadsDataDuringTransitionButResumesOnlyAfterSettling() {
        val f = Fixture(moving = true, role = NavRole.Incoming, resumed = false)
        try {
            f.pump()
            val owner = f.pageOwner
            val pageState = f.pageState
            assertEquals(Lifecycle.State.STARTED, owner.lifecycle.currentState)
            assertEquals(1, f.source.subscriptionCount.value)
            assertEquals(0, f.resumedStarts)

            f.source.value = 7
            f.direct.intValue = 7
            f.resumeParent() // Navigation promotes its incoming entry at the animation midpoint.
            f.pump()
            assertEquals(7, f.rendered)
            assertEquals(0, f.snapshotRendered)
            assertEquals(Lifecycle.State.STARTED, owner.lifecycle.currentState)
            assertEquals(0, f.resumedStarts)

            f.transition.role = NavRole.Top
            f.transition.isRunning = false
            f.pump()
            assertEquals(Lifecycle.State.RESUMED, owner.lifecycle.currentState)
            assertEquals(1, f.resumedStarts)
            assertEquals(7, f.snapshotRendered)
            assertSame(owner, f.pageOwner)
            assertSame(pageState, f.pageState)
        } finally {
            f.close()
        }
    }

    @Test
    fun coveredPageStopsSubscriptionsAndCatchesUpWithoutRecreatingItsState() {
        val f = Fixture()
        try {
            f.pump()
            val owner = f.pageOwner
            val pageState = f.pageState
            assertEquals(1, f.source.subscriptionCount.value)

            f.transition.isRunning = true
            f.transition.role = NavRole.Covered
            f.pump()
            assertEquals(Lifecycle.State.STARTED, owner.lifecycle.currentState)
            assertEquals(1, f.source.subscriptionCount.value)

            f.transition.isRunning = false
            f.pump()
            assertEquals(Lifecycle.State.CREATED, owner.lifecycle.currentState)
            assertEquals(0, f.source.subscriptionCount.value)
            val reads = f.directReads
            f.source.value = 9
            f.direct.intValue = 9
            f.pump()
            assertEquals(0, f.rendered)
            assertEquals(reads, f.directReads)

            f.transition.isRunning = true
            f.transition.role = NavRole.Top
            f.pump()
            assertEquals(9, f.rendered)
            assertEquals(0, f.snapshotRendered)
            f.transition.isRunning = false
            f.pump()
            assertEquals(9, f.snapshotRendered)
            assertSame(owner, f.pageOwner)
            assertSame(pageState, f.pageState)
        } finally {
            f.close()
        }
    }

    @Test
    fun parentStopAndDestroyStillBoundTheSettledPageLifecycle() {
        val f = Fixture()
        try {
            f.pump()
            val owner = f.pageOwner
            assertEquals(Lifecycle.State.RESUMED, owner.lifecycle.currentState)
            f.stopParent()
            f.pump()
            assertEquals(Lifecycle.State.CREATED, owner.lifecycle.currentState)
            assertEquals(0, f.source.subscriptionCount.value)
            f.resumeParent()
            f.pump()
            assertEquals(Lifecycle.State.RESUMED, owner.lifecycle.currentState)
            assertSame(owner, f.pageOwner)
            f.destroyParent()
            f.pump()
            assertEquals(Lifecycle.State.DESTROYED, owner.lifecycle.currentState)
            assertEquals(0, f.source.subscriptionCount.value)
        } finally {
            f.close()
        }
    }

    private class Transition(moving: Boolean, initialRole: NavRole) : NavTransitionScope {
        override var isRunning by mutableStateOf(moving)
        override var role by mutableStateOf(initialRole)
        override val relativeDepth: Float get() = when (role) {
            NavRole.Top -> 0f
            NavRole.Covered -> 1f
            else -> -0.25f
        }
        override val change = NavChange.None
        override val gesture: NavGesture? = null
        override val layoutSize = IntSize(300, 600)
        override val layoutDirection = LayoutDirection.Ltr
        override val density = Density(1f)
    }

    private class Fixture(
        moving: Boolean = false,
        role: NavRole = NavRole.Top,
        resumed: Boolean = true,
    ) : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        private val activity = controller.get()
        private val frames = BroadcastFrameClock()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frames)
        private val recomposer = Recomposer(scope.coroutineContext)
        val transition = Transition(moving, role)
        val source = MutableStateFlow(0)
        val direct = mutableIntStateOf(0)
        lateinit var pageOwner: LifecycleOwner
        lateinit var pageState: Any
        var directReads = 0
        var rendered = -1
        var snapshotRendered = -1
        var resumedStarts = 0

        init {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            if (resumed) resumeParent()
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            activity.setContentView(ComposeView(activity).apply {
                setParentCompositionContext(recomposer)
                setContent {
                    CompositionLocalProvider(
                        LocalLifecycleOwner provides this@Fixture,
                        LocalNavTransitionScope provides transition,
                    ) {
                        NavPageLifecycle {
                            val owner = LocalLifecycleOwner.current
                            // Read during composition, as page UI does. Reading a delegated value only
                            // inside SideEffect would not subscribe this composition to flow updates.
                            val value = source.collectAsStateWithLifecycle().value
                            val snapshot = rememberPageRenderSnapshot { directReads++; direct.intValue }
                            val retained = remember { Any() }
                            LaunchedEffect(owner) {
                                owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                                    resumedStarts++
                                    awaitCancellation()
                                }
                            }
                            SideEffect {
                                pageOwner = owner
                                pageState = retained
                                rendered = value
                                snapshotRendered = snapshot
                            }
                        }
                    }
                }
            })
        }

        fun resumeParent() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun stopParent() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }

        fun destroyParent() { registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY) }

        fun pump() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idle()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                frames.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                activity.window.decorView.apply {
                    measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
                    layout(0, 0, 300, 600)
                }
                shadowOf(Looper.getMainLooper()).idle()
            }
        }

        fun close() {
            recomposer.cancel()
            scope.cancel()
            if (registry.currentState != Lifecycle.State.DESTROYED) destroyParent()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
