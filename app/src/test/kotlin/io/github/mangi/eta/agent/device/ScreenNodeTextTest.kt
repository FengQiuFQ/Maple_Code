package io.github.mangi.eta.agent.device

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import io.github.mangi.eta.agent.accessibility.AccessibilityNodeTreeCollector
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.accessibility.NodeTraversalState
import io.github.mangi.eta.agent.model.AgentScreenObservationContract.TextWindow
import io.github.mangi.eta.core.AgentLogger
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 36])
class ScreenNodeTextTest {
    private val logger = object : AgentLogger {
        override fun debug(message: () -> String) = Unit
        override fun info(message: String) = Unit
        override fun warn(message: String) = Unit
        override fun error(message: String, throwable: Throwable?) = Unit
    }

    @Test fun accessibilityKeepsLongLabelsAndVerifiesIdentityPastTheOldCutoff() {
        val label = "正文".repeat(200) + "🍁结束"
        val info = AccessibilityNodeInfo().apply {
            isVisibleToUser = true
            setBoundsInScreen(Rect(0, 0, 100, 100))
            text = label
            contentDescription = label + "说明"
        }
        val nodes = mutableListOf<AgentAccessibilityService.IndexedNode>()
        AccessibilityNodeTreeCollector.collectNodes(info, nodes, 1, 0, NodeTraversalState(8), {})
        val node = nodes.single()
        assertEquals(label, node.toUiNode().text)
        assertEquals(label + "说明", node.toUiNode().desc)
        assertTrue(node.identityMatches(info))
        info.text = label + "已变更"
        assertFalse(node.identityMatches(info))
    }

    @Test fun rootMatchesFullTextAndDescriptionBeforeSlicingWithoutPublishingAnIndex() {
        val text = "前".repeat(120) + "🍁尾部"
        val desc = "说明".repeat(120) + "结束"
        RootShellDeviceController(logger).use { controller ->
            val nodes = controller.parseUiNodes(
                """<hierarchy><node text="$text" content-desc="$desc" bounds="[0,0][100,100]"/></hierarchy>""", 1,
            )
            fun match(needle: String, mode: String, includeDesc: Boolean = true, offset: Int = 0) =
                controller.matchedNode(nodes, needle, includeDesc, mode, TextWindow(4, offset))
            assertNull(match("前".repeat(120), "exact"))
            assertNull(match("结束", "contains", includeDesc = false))
            assertEquals("前前前前", match("尾部", "contains")!!.getString("text"))
            assertEquals("🍁尾部", match(text, "exact", offset = 120)!!.getString("text"))
            assertEquals("🍁尾部", match("前".repeat(120) + "🍁", "prefix", offset = 120)!!.getString("text"))
            val tail = match("结束$", "regex", offset = 240)!!
            assertEquals("结束", tail.getString("desc"))
            assertEquals(242, tail.getInt("desc_length"))
            assertFalse(tail.getBoolean("desc_truncated"))
            assertFalse(tail.getBoolean("actionable"))
            assertFalse(tail.has("index"))
        }
    }

    @Test fun redactionPrecedesMatchingAndEveryPageIncludingACodeSpanningTheOldCutoff() {
        val prefix = "a".repeat(117)
        RootShellDeviceController(logger).use { controller ->
            val nodes = controller.parseUiNodes(
                """<hierarchy><node text="${prefix}123456 验证码" bounds="[0,0][100,100]"/>
                    <node text="hidden" password="true" focused="true" bounds="[0,0][100,100]"/></hierarchy>""", 2,
            )
            assertEquals(prefix + "•••••• 验证码", nodes.first().text)
            assertEquals("", nodes.last().text)
            assertNull(controller.matchedNode(nodes, "123456", true, "contains", TextWindow()))
            val page = controller.matchedNode(nodes, "验证码", true, "contains", TextWindow(3, 120))!!
            assertEquals("•••", page.getString("text"))
            assertEquals(123, page.getInt("next_offset"))
        }
    }

    @Test fun longPagesReassembleBothFieldsExactlyAndStopAfterTheLastPage() {
        val text = "a🍁中".repeat(6_000)
        val desc = "长说明".repeat(8_000)
        val result = StringBuilder()
        val descriptions = StringBuilder()
        var offset = 0
        do {
            val page = JSONObject().putNodeText(text, desc, TextWindow(127, offset))
            result.append(page.getString("text"))
            descriptions.append(page.getString("desc"))
            val next = page.optInt("next_offset", -1)
            assertTrue(next == -1 || next > offset)
            offset = next
        } while (offset != -1)
        assertEquals(text, result.toString())
        assertEquals(desc, descriptions.toString())
        val past = JSONObject().putNodeText(text, desc, TextWindow(127, Int.MAX_VALUE))
        assertEquals("", past.getString("text"))
        assertFalse(past.has("next_offset"))
    }
}
