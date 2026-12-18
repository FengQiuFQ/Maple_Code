package io.github.mangi.eta.agent.accessibility

import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import io.github.mangi.eta.agent.device.ScrollDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 36])
class AccessibilityScrollCompatibilityTest {
    @Test
    fun legacyAndDirectionalScrollActionsRemainUsable() {
        val node = AccessibilityNodeInfo.obtain()
        node.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        // Legacy actions alone have no axis; the existing contract needs vertical evidence.
        assertNull(AccessibilityScrollHeuristics.chooseScrollMethod(node, ScrollDirection.DOWN))
        node.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP)
        assertEquals(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
            AccessibilityScrollHeuristics.chooseScrollMethod(node, ScrollDirection.DOWN)?.actionId)
        node.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN)
        assertEquals(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id,
            AccessibilityScrollHeuristics.chooseScrollMethod(node, ScrollDirection.DOWN)?.actionId)
    }

    @Test
    @Config(sdk = [36])
    fun newerAndroidKeepsScrollInDirectionSupport() {
        val node = AccessibilityNodeInfo.obtain()
        node.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_IN_DIRECTION)
        val method = AccessibilityScrollHeuristics.chooseScrollMethod(node, ScrollDirection.DOWN)!!
        assertEquals(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_IN_DIRECTION.id, method.actionId)
        assertEquals(View.FOCUS_DOWN, method.args!!.getInt(AccessibilityNodeInfo.ACTION_ARGUMENT_DIRECTION_INT))
    }
}
