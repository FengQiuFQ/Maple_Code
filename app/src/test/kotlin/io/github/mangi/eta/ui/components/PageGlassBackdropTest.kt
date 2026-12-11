package io.github.mangi.eta.ui.components

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.util.concurrent.TimeUnit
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
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class PageGlassBackdropTest {
    @Test
    fun unopenedGlassAllocatesNothingThenReusesItsFirstSourceUntilPageDisposal() {
        var captureRequired by mutableStateOf(false)
        var visible by mutableStateOf(true)
        var color by mutableStateOf(Color.White)
        var observed: PageGlassBackdrop? = null
        val fixture = Fixture()
        try {
            fixture.mount {
                if (visible) {
                    val capture = rememberPageGlassBackdrop(captureRequired, color)
                    SideEffect { observed = capture }
                }
                Box(Modifier.fillMaxSize())
            }
            fixture.pump()
            assertTrue(isRuntimeShaderSupported())
            assertEquals("An unopened page has no backdrop layer", 0, fixture.createdLayers)
            assertNull(observed!!.source)
            assertFalse(observed!!.captureActive)

            captureRequired = true
            fixture.pump()
            assertEquals(1, fixture.createdLayers)
            val firstSource = observed!!.source
            assertNotNull(firstSource)
            assertTrue(observed!!.captureActive)

            captureRequired = false
            fixture.pump()
            assertFalse(observed!!.captureActive)
            assertSame(firstSource, observed!!.source)
            assertEquals(1, fixture.createdLayers)

            captureRequired = true
            color = Color.Black
            fixture.pump()
            assertSame(firstSource, observed!!.source)
            assertEquals("A theme update and second scroll reuse the layer", 1, fixture.createdLayers)

            visible = false
            fixture.pump()
            assertEquals("Page disposal releases its retained layer", 1, fixture.releasedLayers)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun anOverlayCanRequestTheFirstCaptureWithoutScrollingThePage() {
        var observed: PageGlassBackdrop? = null
        val fixture = Fixture()
        try {
            fixture.mount {
                val capture = rememberPageGlassBackdrop(false, Color.White)
                SideEffect { observed = capture }
                Box(Modifier.fillMaxSize())
            }
            fixture.pump()
            val overlay = requireNotNull(observed!!.overlay)
            assertEquals(0, fixture.createdLayers)

            sample(overlay)
            fixture.pump()
            assertSame(overlay, observed!!.overlay)
            assertTrue(observed!!.captureActive)
            assertNotNull(observed!!.source)
            assertEquals(1, fixture.createdLayers)

            ShadowLooper.idleMainLooper(350, TimeUnit.MILLISECONDS)
            fixture.pump()
            assertFalse(observed!!.captureActive)
            assertEquals(1, fixture.createdLayers)
        } finally {
            fixture.close()
        }
    }

    private fun sample(backdrop: Backdrop) {
        val density = Density(1f)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(android.graphics.Canvas()), Size(8f, 8f)) {
            with(backdrop) { drawBackdrop(density, null) }
        }
    }

    private class Fixture {
        private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        private val activity = controller.get()
        private val frameClock = BroadcastFrameClock()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        private val recomposer = Recomposer(scope.coroutineContext)
        var createdLayers = 0
            private set
        var releasedLayers = 0
            private set

        fun mount(content: @Composable () -> Unit) {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            activity.setContentView(ComposeView(activity).apply {
                setParentCompositionContext(recomposer)
                setContent {
                    val realContext = LocalGraphicsContext.current
                    val counted = remember(realContext) {
                        object : GraphicsContext by realContext {
                            override fun createGraphicsLayer(): GraphicsLayer {
                                createdLayers++
                                return realContext.createGraphicsLayer()
                            }

                            override fun releaseGraphicsLayer(layer: GraphicsLayer) {
                                releasedLayers++
                                realContext.releaseGraphicsLayer(layer)
                            }
                        }
                    }
                    CompositionLocalProvider(LocalGraphicsContext provides counted, content = content)
                }
            })
        }

        fun pump() {
            repeat(5) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idle()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                frameClock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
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
