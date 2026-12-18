package io.github.mangi.eta.hook.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.InvocationTargetException

class LegacyVirtualDisplayFocusTest {
    @Test
    fun agentWindowKeepsItsFocusWithoutPublishingAnIntermediateAgentTopFocus() {
        val main = FakeDisplay(0)
        val agent = FakeDisplay(7)
        val root = FakeRoot(listOf(main, agent))
        val traversal = requireNotNull(LegacyVirtualDisplayFocus.prepare(root, setOf(7)))

        assertTrue(traversal.update(2, true))

        assertEquals(0, root.mTopFocusedDisplayId)
        assertEquals(listOf(0), root.mWmService.mInputManager.published)
        assertEquals(listOf(0), root.mWmService.mPolicy.published)
        assertEquals(listOf(0), root.mWmService.mAccessibilityController.published)
        assertNotNull(main.mCurrentFocus)
        assertNotNull(agent.mCurrentFocus)
        assertEquals(listOf(Triple(2, true, -1)), main.calls)
        assertEquals(listOf(Triple(2, true, -1)), agent.calls)
        assertSame(main.mCurrentFocus?.mActivityRecord, root.mTopFocusedAppByProcess[42])
        assertFalse(traversal.update(2, true))
        assertEquals(listOf(0), root.mWmService.mInputManager.published)
    }

    @Test
    fun anotherUserDisplayRetainsItsNativePriorityAheadOfTheAgentDisplay() {
        val root = FakeRoot(listOf(FakeDisplay(0), FakeDisplay(3), FakeDisplay(7)))

        requireNotNull(LegacyVirtualDisplayFocus.prepare(root, setOf(7))).update(0, false)

        assertEquals(3, root.mTopFocusedDisplayId)
        assertEquals(listOf(3), root.mWmService.mInputManager.published)
    }

    @Test
    fun failedFocusPublicationInvalidatesTheCacheSoTheSameSelectionCanBePublishedAgain() {
        for (failingRoute in 0..2) {
            val root = FakeRoot(listOf(FakeDisplay(0), FakeDisplay(7)))
            val routes = listOf(root.mWmService.mInputManager, root.mWmService.mPolicy,
                root.mWmService.mAccessibilityController)
            routes[failingRoute].failNext = true
            val traversal = requireNotNull(LegacyVirtualDisplayFocus.prepare(root, setOf(7)))

            val failure = runCatching { traversal.update(0, false) }.exceptionOrNull()

            assertTrue(failure is InvocationTargetException)
            assertTrue(failure?.cause is IllegalStateException)
            assertEquals(-1, root.mTopFocusedDisplayId)
            traversal.update(0, false)
            assertEquals(0, root.mTopFocusedDisplayId)
            routes.forEachIndexed { index, route ->
                assertEquals(List(if (index <= failingRoute) 2 else 1) { 0 }, route.published)
            }
        }
    }

    @Test
    fun returningToThePreviousDisplayAfterPartialPublicationStillUpdatesEveryRoute() {
        val secondary = FakeDisplay(3)
        val root = FakeRoot(listOf(FakeDisplay(0), secondary, FakeDisplay(7))).apply {
            mTopFocusedDisplayId = 0
            mWmService.mPolicy.failNext = true
        }
        val traversal = requireNotNull(LegacyVirtualDisplayFocus.prepare(root, setOf(7)))

        assertTrue(runCatching { traversal.update(0, false) }.isFailure)
        assertEquals(-1, root.mTopFocusedDisplayId)
        secondary.hasWindow = false
        traversal.update(0, false)

        assertEquals(0, root.mTopFocusedDisplayId)
        assertEquals(listOf(3, 0), root.mWmService.mInputManager.published)
        assertEquals(listOf(3, 0), root.mWmService.mPolicy.published)
        assertEquals(listOf(0), root.mWmService.mAccessibilityController.published)
    }

    @Test
    fun unrelatedRunsAndUnknownRomLayoutsLeaveNativeTraversalUntouched() {
        val root = FakeRoot(listOf(FakeDisplay(0)))
        assertNull(LegacyVirtualDisplayFocus.prepare(root, emptySet()))
        assertNull(LegacyVirtualDisplayFocus.prepare(root, setOf(7)))
        assertNull(LegacyVirtualDisplayFocus.prepare(Any(), setOf(7)))
        assertEquals(-1, root.mTopFocusedDisplayId)
        assertTrue(root.mWmService.mInputManager.published.isEmpty())
    }

    class FakeRoot(val mChildren: List<FakeDisplay>) {
        var mTopFocusedDisplayId = -1
        val mTopFocusedAppByProcess = mutableMapOf<Int, Any?>()
        val mWmService = FakeWindowManager()
    }

    class FakeDisplay(private val id: Int) {
        var hasWindow = true
        var mCurrentFocus: FakeWindow? = null
        val mFocusedApp: Any? = null
        private val window = FakeWindow()
        val calls = mutableListOf<Triple<Int, Boolean, Int>>()
        fun getDisplayId(): Int = id
        fun updateFocusedWindowLocked(mode: Int, updateInputWindows: Boolean, top: Int): Boolean {
            calls += Triple(mode, updateInputWindows, top)
            val previous = mCurrentFocus
            mCurrentFocus = if (hasWindow && top < 0) window else null
            return previous !== mCurrentFocus
        }
    }

    class FakeWindow {
        val mSession = FakeSession()
        val mActivityRecord = Any()
    }

    class FakeSession { val mPid = 42 }

    class FakeWindowManager {
        val mInputManager = FakeFocusRoute()
        val mPolicy = FakeFocusRoute()
        val mAccessibilityController = FakeFocusRoute()
    }

    class FakeFocusRoute {
        val published = mutableListOf<Int>()
        var failNext = false
        fun setFocusedDisplay(id: Int) { publish(id) }
        fun setTopFocusedDisplay(id: Int) { publish(id) }
        private fun publish(id: Int) {
            published += id
            if (failNext) {
                failNext = false
                error("fixture focus publication failed")
            }
        }
    }
}
