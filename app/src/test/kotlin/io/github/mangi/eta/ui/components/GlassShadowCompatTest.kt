package io.github.mangi.eta.ui.components

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.draw.DropShadowScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.InspectableValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.ui.components.chat.ChatGlassWallpaper
import io.github.mangi.eta.ui.components.chat.ChatWallpaperLayer
import io.github.mangi.eta.ui.screenshots.SoftwareRuntimeShaderSupportShadow
import io.github.mangi.eta.ui.theme.LocalThemePageWallpaper
import io.github.mangi.eta.ui.theme.ThemePageWallpaper
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper
import top.yukonga.miuix.kmp.glass.glassPanel
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33, 36])
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GlassShadowCompatTest {
    @Test
    fun shadowUsesMiuixSourceDensityAndClampsOnlyItsOwnAlpha() {
        val shape = GlassShape(22.dp)
        val shadow = GlassShadows.Regular.copy(offsetX = -6f, offsetY = 9f)
        var opacity = 0.4f
        val modifier = Modifier.mapleGlassDropShadow(shape, shadow) { opacity }
        val inspector = modifier.foldIn<InspectableValue?>(null) { _, element -> element as InspectableValue }!!
        assertEquals("dropShadow", inspector.nameFallback)
        val properties = inspector.inspectableElements.associate { it.name to it.value }
        assertSame(shape, properties["shape"])
        @Suppress("UNCHECKED_CAST")
        val block = properties.getValue("block") as DropShadowScope.() -> Unit
        for (density in listOf(1f, 3f, 3.5f)) {
            val scope = ShadowScope(density)
            block(scope)
            val scale = density / GlassDefaults.SourceDensity
            assertEquals(64f * scale, scope.radius, 0.0001f)
            assertEquals(Offset(-6f * scale, 9f * scale), scope.offset)
            assertEquals(shadow.color, scope.color)
            assertEquals(0.4f, scope.alpha, 0f)
            assertEquals(0f, scope.spread, 0f)
            assertNull(scope.brush)
        }
        val scope = ShadowScope(3f)
        for ((value, expected) in listOf(-1f to 0f, 0f to 0f, 1f to 1f, 2f to 1f)) {
            opacity = value
            block(scope)
            assertEquals(expected, scope.alpha, 0f)
        }
        val tiny = Modifier.mapleGlassDropShadow(shape, shadow.copy(radius = 0f))
        val tinyInspector = tiny.foldIn<InspectableValue?>(null) { _, element -> element as InspectableValue }!!
        @Suppress("UNCHECKED_CAST")
        val tinyBlock = tinyInspector.inspectableElements.single { it.name == "block" }.value as DropShadowScope.() -> Unit
        tinyBlock(scope)
        assertEquals(1f, scope.radius, 0f)
        val original = Modifier.size(44.dp)
        assertSame(original, original.mapleGlassDropShadow(shape, shadow = null))
    }

    @Test
    @Config(shadows = [SoftwareRuntimeShaderSupportShadow::class])
    fun floatingControlsKeepTheirBoundsClicksAndTransparentSurroundingsInBothThemes() {
        // This verifies the actual draw-based path, not a RuntimeShader/GPU driver.
        for (dark in listOf(false, true)) {
            val bounds = mutableMapOf<String, Rect>()
            val clicks = mutableListOf<String>()
            Fixture().use { fixture ->
                fixture.mount {
                    MiuixTheme(colors = if (dark) darkColorScheme() else lightColorScheme()) {
                        Column(Modifier.fillMaxSize().padding(48.dp), verticalArrangement = Arrangement.spacedBy(64.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                                for ((label, diameter) in listOf("history" to 44.dp, "more" to 44.dp, "bottom" to 40.dp)) {
                                    FloatingGlassIconButton(
                                        onClick = { clicks += label },
                                        backdrop = null,
                                        size = diameter,
                                        modifier = Modifier
                                            .onGloballyPositioned { bounds[label] = it.boundsInRoot() }
                                            .semantics { contentDescription = label },
                                    ) {}
                                }
                            }
                            val inputShape = remember { GlassShape(24.dp) }
                            Box(
                                Modifier.size(240.dp, 64.dp)
                                    .onGloballyPositioned { bounds["input"] = it.boundsInRoot() }
                                    .mapleGlassDropShadow(inputShape)
                                    .glassPanel(
                                        backdrop = null,
                                        shape = inputShape,
                                        shadow = null,
                                        fallback = Modifier.background(MiuixTheme.colorScheme.surfaceContainer, inputShape),
                                    ),
                            )
                            Box(
                                Modifier.size(44.dp)
                                    .onGloballyPositioned { bounds["zero"] = it.boundsInRoot() }
                                    .mapleGlassDropShadow(GlassShape(22.dp), alpha = { 0f })
                                    .background(Color.Red, GlassShape(22.dp)),
                            )
                        }
                    }
                }
                fixture.pump()
                for ((label, diameter) in listOf("history" to 44f, "more" to 44f, "bottom" to 40f)) {
                    assertEquals(diameter, bounds.getValue(label).width, 0.01f)
                    assertEquals(diameter, bounds.getValue(label).height, 0.01f)
                    val node = fixture.nodes().single {
                        label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() &&
                            it.config.contains(SemanticsActions.OnClick)
                    }
                    assertEquals(true, node.config[SemanticsActions.OnClick].action?.invoke())
                }
                assertEquals(listOf("history", "more", "bottom"), clicks)
                assertEquals(240f, bounds.getValue("input").width, 0.01f)
                assertEquals(64f, bounds.getValue("input").height, 0.01f)
                fixture.capture().let { bitmap ->
                    try {
                        for ((label, rect) in bounds) {
                            // These points are in the old rectangular shadow layer, outside the body.
                            val corners = listOf(
                                Offset(rect.left - 8f, rect.top - 8f),
                                Offset(rect.right + 8f, rect.top - 8f),
                                Offset(rect.left - 8f, rect.bottom + 8f),
                                Offset(rect.right + 8f, rect.bottom + 8f),
                                Offset(rect.left + 1f, rect.top + 1f),
                            )
                            for (point in corners) {
                                val alpha = android.graphics.Color.alpha(bitmap.getPixel(point.x.roundToInt(), point.y.roundToInt()))
                                assertTrue("$label has an opaque rectangle in dark=$dark: alpha=$alpha", alpha <= 20)
                            }
                            val center = rect.center
                            assertTrue(android.graphics.Color.alpha(bitmap.getPixel(center.x.roundToInt(), center.y.roundToInt())) > 0)
                        }
                        val zero = bounds.getValue("zero").center
                        assertEquals(android.graphics.Color.RED, bitmap.getPixel(zero.x.roundToInt(), zero.y.roundToInt()))
                        assertEquals(0, android.graphics.Color.alpha(bitmap.getPixel(1, 1)))
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        }
    }

    @Test
    fun absentAndVideoWallpapersDoNotAllocateAStillImageLayer() {
        var wallpaper by mutableStateOf<ThemePageWallpaper?>(null)
        var observed: ChatWallpaperLayer? = null
        Fixture().use { fixture ->
            fixture.mount {
                CompositionLocalProvider(LocalThemePageWallpaper provides wallpaper) {
                    val cache = ChatGlassWallpaper()
                    SideEffect { observed = cache }
                }
            }
            fixture.pump()
            assertNull(observed)
            assertTrue(fixture.createdLayers.isEmpty())
            wallpaper = ThemePageWallpaper(0f).apply { liveVideo = true }
            fixture.pump()
            assertNull(observed)
            assertTrue(fixture.createdLayers.isEmpty())
        }
    }

    @Test
    @Config(shadows = [ResetGraphicsResourcesOnResumeShadow::class])
    fun wallpaperLayerFollowsMiuixResourceGenerationAndReleasesOldLayers() {
        val wallpaper = ThemePageWallpaper(0f)
        var observed: ChatWallpaperLayer? = null
        var visible by mutableStateOf(true)
        Fixture().use { fixture ->
            fixture.mount {
                CompositionLocalProvider(LocalThemePageWallpaper provides wallpaper) {
                    val cache = if (visible) ChatGlassWallpaper() else null
                    SideEffect { observed = cache }
                }
            }
            fixture.pump()
            val initial = requireNotNull(observed)
            val initialAllocations = fixture.createdLayers.size
            fixture.pump()
            assertSame(initial, observed)
            assertEquals(initialAllocations, fixture.createdLayers.size)
            assertTrue(fixture.createdLayers.any { it === initial.layer })
            fixture.pauseAndResume()
            fixture.pump()
            assertNotSame(initial, observed)
            assertTrue(fixture.createdLayers.size > initialAllocations)
            assertTrue(fixture.releasedLayers.any { it === initial.layer })
            visible = false
            fixture.pump()
            assertNull(observed)
            assertEquals(fixture.createdLayers.size, fixture.releasedLayers.size)
            for (created in fixture.createdLayers) {
                assertEquals(
                    fixture.createdLayers.count { it === created },
                    fixture.releasedLayers.count { it === created },
                )
            }
        }
    }

    private class ShadowScope(override val density: Float) : DropShadowScope {
        override val fontScale = 1f
        override var radius = 0f
        override var spread = 0f
        override var color = Color.Black
        override var brush: Brush? = null
        override var alpha = 1f
        override var blendMode = BlendMode.SrcOver
        override var offset = Offset.Zero
    }

    private class Fixture : AutoCloseable {
        private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        private val activity = controller.get()
        private val frameClock = BroadcastFrameClock()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        private val recomposer = Recomposer(scope.coroutineContext)
        private lateinit var view: ComposeView
        val createdLayers = mutableListOf<GraphicsLayer>()
        val releasedLayers = mutableListOf<GraphicsLayer>()

        fun mount(content: @Composable () -> Unit) {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            view = ComposeView(activity).apply {
                setParentCompositionContext(recomposer)
                setContent {
                    val realContext = LocalGraphicsContext.current
                    val counted = remember(realContext) {
                        object : GraphicsContext by realContext {
                            override fun createGraphicsLayer() = realContext.createGraphicsLayer().also { createdLayers += it }
                            override fun releaseGraphicsLayer(layer: GraphicsLayer) {
                                releasedLayers += layer
                                realContext.releaseGraphicsLayer(layer)
                            }
                        }
                    }
                    CompositionLocalProvider(LocalDensity provides Density(1f), LocalGraphicsContext provides counted, content = content)
                }
            }
            activity.setContentView(view)
        }

        fun pump() {
            repeat(5) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idle()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                frameClock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                val root = activity.window.decorView
                root.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, 480, 640)
                shadowOf(Looper.getMainLooper()).idle()
            }
        }

        fun capture(): Bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
            view.draw(android.graphics.Canvas(it))
        }

        fun pauseAndResume() { controller.pause().resume() }

        fun nodes(): List<SemanticsNode> = buildList {
            fun visit(view: View) {
                if (view is AbstractComposeView && view.childCount > 0) {
                    val owner = view.getChildAt(0).javaClass.getMethod("getSemanticsOwner").invoke(view.getChildAt(0))
                    fun collect(node: SemanticsNode) { add(node); node.children.forEach(::collect) }
                    collect(owner.javaClass.getMethod("getRootSemanticsNode").invoke(owner) as SemanticsNode)
                } else if (view is ViewGroup) {
                    repeat(view.childCount) { visit(view.getChildAt(it)) }
                }
            }
            visit(view)
        }

        override fun close() {
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}

/** Enables the existing upstream reset branch without assigning a vendor to the reported device. */
@Implements(className = "top.yukonga.miuix.kmp.material.internal.GraphicsResourceLifecycle_androidKt", isInAndroidSdk = false)
class ResetGraphicsResourcesOnResumeShadow {
    companion object {
        @JvmStatic
        @Implementation
        fun getGraphicsResourcesResetOnResume(): Boolean = true
    }
}
