package io.github.mangi.eta.ui.components

import android.app.Application
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class GlassBackdropDelegationTest {
    @Test
    fun attachingARecordedSourceInvalidatesTheStationaryFallbackDraw() {
        val source = RecordingBackdrop()
        val backdrop = DemandSceneBackdrop(source, Color.White)
        val observer = SnapshotStateObserver { it() }
        var invalidations = 0
        observer.start()
        try {
            observer.observeReads(Any(), { invalidations++ }) { sample(backdrop) }
            assertEquals(0, source.calls)

            backdrop.setDelegateAttached(true)
            Snapshot.sendApplyNotifications()
            assertTrue("Source attachment must invalidate a stationary fallback", invalidations > 0)

            sample(backdrop)
            assertEquals(1, source.calls)
        } finally {
            observer.stop()
            backdrop.dispose()
        }
    }

    @Test
    fun firstLazySourceInvalidatesFallbackAndSuppliesItsBoundsToTheEffect() {
        val backdrop = DemandSceneBackdrop(null, Color.White)
        val observer = SnapshotStateObserver { it() }
        val source = RecordingBackdrop()
        var invalidations = 0
        observer.start()
        try {
            observer.observeReads(Any(), { invalidations++ }) { sample(backdrop) }

            backdrop.setDelegate(source, attached = true)
            Snapshot.sendApplyNotifications()
            assertTrue("First lazy source must invalidate the recorded fallback", invalidations > 0)
            assertSame(source.backdropCoordinates, backdrop.backdropCoordinates)
            assertEquals(source.offsetResidualX, backdrop.offsetResidualX, 0f)
            assertEquals(source.offsetResidualY, backdrop.offsetResidualY, 0f)

            sample(backdrop)
            assertEquals(1, source.calls)
        } finally {
            observer.stop()
            backdrop.dispose()
        }
    }

    @Test
    fun demandProxyForwardsDensityCoordinatesTransformAndDownscaleUnchanged() {
        val source = RecordingBackdrop()
        val backdrop = DemandSceneBackdrop(source)
        val density = Density(2.5f)
        val coordinates = newCoordinates()
        val transform: GraphicsLayerScope.() -> Unit = { alpha = 0.5f }
        try {
            backdrop.setDelegateAttached(true)
            sample(backdrop, density, coordinates, transform, 4f)

            assertSame(density, source.density)
            assertSame(coordinates, source.coordinates)
            assertSame(transform, source.transform)
            assertEquals(4f, source.downscale, 0f)
        } finally {
            backdrop.dispose()
        }
    }

    @Test
    fun rigidMotionSuppressesPositionInvalidationAndStillDrawsEveryRequestedFrame() {
        val source = RecordingBackdrop()
        val backdrop = RigidMotionBackdrop(source)
        GlassRigidMotion.begin()
        try {
            assertFalse(backdrop.isCoordinatesDependent)
            repeat(3) { sample(backdrop) }
            assertEquals(3, source.calls)
            assertSame(source.backdropCoordinates, backdrop.backdropCoordinates)
        } finally {
            GlassRigidMotion.end()
        }
        assertTrue(backdrop.isCoordinatesDependent)
    }

    @Test
    fun rootSceneKeepsTrackingCoordinatesWhileThePageIsInMotion() {
        val source = RecordingBackdrop()
        val backdrop = DemandSceneBackdrop(source, movesWithConsumers = false)
        GlassRigidMotion.begin()
        try {
            assertTrue(backdrop.isCoordinatesDependent)
        } finally {
            GlassRigidMotion.end()
            backdrop.dispose()
        }
    }

    @Test
    fun overlappingPageMotionsOnlyInvalidateTheSettledDrawAfterBothFinish() {
        val backdrop = RigidMotionBackdrop(RecordingBackdrop())
        val observer = SnapshotStateObserver { it() }
        var invalidations = 0
        GlassRigidMotion.begin()
        GlassRigidMotion.begin()
        Snapshot.notifyObjectsInitialized()
        Snapshot.sendApplyNotifications()
        observer.start()
        try {
            observer.observeReads(Any(), { invalidations++ }) { sample(backdrop) }

            GlassRigidMotion.end()
            Snapshot.sendApplyNotifications()
            assertEquals(0, invalidations)
            assertFalse(backdrop.isCoordinatesDependent)

            GlassRigidMotion.end()
            Snapshot.sendApplyNotifications()
            assertEquals(1, invalidations)
            assertTrue(backdrop.isCoordinatesDependent)
        } finally {
            observer.stop()
            while (GlassRigidMotion.isActive) GlassRigidMotion.end()
        }
    }

    private fun sample(
        backdrop: top.yukonga.miuix.kmp.blur.Backdrop,
        density: Density = Density(1f),
        coordinates: LayoutCoordinates? = null,
        transform: (GraphicsLayerScope.() -> Unit)? = null,
        downscale: Float = 1f,
    ) {
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(android.graphics.Canvas()), Size(8f, 8f)) {
            with(backdrop) { drawBackdrop(density, coordinates, transform, downscale) }
        }
    }

    private class RecordingBackdrop : top.yukonga.miuix.kmp.blur.Backdrop {
        override val isCoordinatesDependent = true
        override val offsetResidualX = 0.25f
        override val offsetResidualY = 0.5f
        override val backdropCoordinates = newCoordinates()
        var calls = 0
        var density: Density? = null
        var coordinates: LayoutCoordinates? = null
        var transform: (GraphicsLayerScope.() -> Unit)? = null
        var downscale = 0f

        override fun DrawScope.drawBackdrop(
            density: Density,
            coordinates: LayoutCoordinates?,
            layerBlock: (GraphicsLayerScope.() -> Unit)?,
            downscaleFactor: Float,
        ) {
            calls++
            this@RecordingBackdrop.density = density
            this@RecordingBackdrop.coordinates = coordinates
            transform = layerBlock
            downscale = downscaleFactor
        }
    }

    private companion object {
        fun newCoordinates(): LayoutCoordinates = Proxy.newProxyInstance(
            LayoutCoordinates::class.java.classLoader,
            arrayOf(LayoutCoordinates::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "equals" -> proxy === args?.firstOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "TestLayoutCoordinates"
                else -> error("Unexpected coordinate operation: ${method.name}")
            }
        } as LayoutCoordinates
    }
}
