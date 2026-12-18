package io.github.mangi.eta.agent.virtualdisplay

import android.app.Application
import android.graphics.SurfaceTexture
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 34, 36], application = Application::class)
class VirtualDisplayPlatformTest {
    @Test
    fun trustedDisplayPreservesItsCanvasAndIsRemovedOnRelease() {
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(DisplayManager::class.java)
        val texture = SurfaceTexture(0)
        val surface = Surface(texture)
        try {
            val virtual = requireNotNull(VirtualDisplayPlatform.create(context, surface, 480, 800, 240))
            val id = virtual.display.displayId
            try {
                val display = virtual.display
                assertEquals(CanvasRoutingPolicy.VIRTUAL_DISPLAY_NAME, display.name)
                assertTrue(CanvasRoutingPolicy.hasRequiredDisplayFlags(display.flags, Build.VERSION.SDK_INT))
                val size = Point().also { @Suppress("DEPRECATION") display.getRealSize(it) }
                assertEquals(480, size.x)
                assertEquals(800, size.y)
                assertNotNull(manager.getDisplay(id))
            } finally {
                virtual.release()
            }
            assertFalse(manager.getDisplays().any { it.displayId == id })
        } finally {
            surface.release()
            texture.release()
        }
    }

    @Test
    fun systemHookUpgradePreservesSurfaceAndGeometryWithoutCallingNewerHiddenMethods() {
        val texture = SurfaceTexture(0)
        val surface = Surface(texture)
        try {
            val builderType = Class.forName("android.hardware.display.VirtualDisplayConfig\$Builder")
            val integer = Int::class.javaPrimitiveType!!
            val builder = builderType.getConstructor(String::class.java, integer, integer, integer)
                .newInstance(CanvasRoutingPolicy.VIRTUAL_DISPLAY_NAME, 720, 1280, 320)
            builderType.getMethod("setSurface", Surface::class.java).invoke(builder, surface)
            builderType.getMethod("setFlags", integer).invoke(builder, CanvasRoutingPolicy.FLAG_PUBLIC)
            val config = builderType.getMethod("build").invoke(builder)

            val upgraded = VirtualDisplayPlatform.upgradeConfiguration(config)

            fun read(name: String): Any? = upgraded.javaClass.getMethod(name).invoke(upgraded)
            assertEquals(CanvasRoutingPolicy.VIRTUAL_DISPLAY_NAME, VirtualDisplayPlatform.configurationName(upgraded))
            assertEquals(720, read("getWidth"))
            assertEquals(1280, read("getHeight"))
            assertEquals(320, read("getDensityDpi"))
            assertSame(surface, read("getSurface"))
            val flags = read("getFlags") as Int
            assertTrue(flags and CanvasRoutingPolicy.FLAG_TRUSTED != 0)
            assertTrue(flags and CanvasRoutingPolicy.FLAG_ALWAYS_UNLOCKED != 0)
            assertTrue(flags and CanvasRoutingPolicy.FLAG_TOUCH_FEEDBACK_DISABLED != 0)
            if (Build.VERSION.SDK_INT >= 34) {
                assertTrue(flags and CanvasRoutingPolicy.FLAG_OWN_FOCUS != 0)
                assertTrue(flags and CanvasRoutingPolicy.FLAG_STEAL_TOP_FOCUS_DISABLED != 0)
            } else {
                assertEquals(0, flags and (CanvasRoutingPolicy.FLAG_OWN_FOCUS or CanvasRoutingPolicy.FLAG_STEAL_TOP_FOCUS_DISABLED))
            }
        } finally {
            surface.release()
            texture.release()
        }
    }
}
