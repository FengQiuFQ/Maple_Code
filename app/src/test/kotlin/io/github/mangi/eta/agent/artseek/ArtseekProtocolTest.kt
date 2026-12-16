package io.github.mangi.eta.agent.artseek

import io.github.mangi.eta.agent.approval.ApprovalCategory
import io.github.mangi.eta.agent.approval.ApprovalClassifier
import io.github.mangi.eta.agent.approval.PhoneActionKind
import io.github.mangi.eta.agent.model.catalog.AgentToolCatalog
import io.github.mangi.eta.agent.tool.AgentToolCapabilities
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ArtseekProtocolTest {
    @Test
    fun requestPreservesNativeQueriesAndDoesNotPlaceTargetDataInShellArguments() {
        val args = JSONObject("""{"action":"query","package_name":"dev.mapleai.code","params":{"root":{"kind":"scan","type":"*Model"},"steps":[{"op":"select","shape":{"title":"title"}}],"collection":true}}""")
        val original = args.toString()
        val request = ArtseekProtocol.request(args)
        assertEquals("query", request.getString("op"))
        assertEquals("dev.mapleai.code", request.getString("pkg"))
        assertFalse(request.getBoolean("freeze"))
        assertFalse(request.getBoolean("madvise"))
        assertEquals(args.getJSONObject("params").toString(), request.getJSONObject("params").toString())
        assertEquals(original, args.toString())
    }

    @Test
    fun targetValidationAndResourceBoundsApplyToNativeRequests() {
        assertThrows(IllegalArgumentException::class.java) { ArtseekProtocol.request(JSONObject().put("action", "tree")) }
        assertThrows(IllegalArgumentException::class.java) { ArtseekProtocol.request(JSONObject().put("action", "shell")) }
        assertThrows(IllegalArgumentException::class.java) { ArtseekProtocol.request(JSONObject().put("action", "tree").put("package_name", "pkg;id")) }
        val request = ArtseekProtocol.request(JSONObject().put("action", "tree").put("pid", 123).put("timeout_ms", 999_999)
            .put("params", JSONObject().put("maxDepth", 999)))
        assertEquals(25_000, request.getInt("timeoutMs"))
        assertEquals(32, request.getJSONObject("params").getInt("maxDepth"))
        assertEquals("ping", ArtseekProtocol.request(JSONObject().put("action", "ping")).getString("op"))
    }

    @Test
    fun nativeViewsKeepBoundsAndAddressesWithoutInventingAccessibilityIds() {
        val data = JSONObject().put("roots", JSONArray().put(JSONObject().put("tree", JSONObject()
            .put("addr", "0x100").put("className", "View").put("screenBounds", JSONObject().put("left", 10))
            .put("children", JSONArray().put(JSONObject().put("addr", "0x200").put("text", "Submit"))))))
        val compact = ArtseekProtocol.compactTree(data, 1)
        assertTrue(compact.getBoolean("truncated"))
        assertEquals(1, compact.getJSONArray("native_views").length())
        assertEquals("0x100", compact.getJSONArray("native_views").getJSONObject(0).getString("addr"))
        assertFalse(compact.getBoolean("accessibility_node_ids"))
        assertEquals("screen", compact.getString("coordinate_space"))
        assertEquals(2, ArtseekProtocol.compactTree(data, 5).getJSONArray("native_views").length())
    }

    @Test
    fun runtimeInspectionRespectsRootAndTheExistingPhoneMasterSwitch() {
        for (root in listOf(false, true)) for (phone in listOf(false, true)) for (enabled in listOf(false, true)) {
            val tools = AgentToolCatalog.build(terminalTools = false, browserTools = false,
                capabilities = AgentToolCapabilities(rootAvailable = root, phoneControlEnabled = phone, runtimeInspectionEnabled = enabled))
            val names = (0 until tools.length()).map { tools.getJSONObject(it).getJSONObject("function").getString("name") }
            assertEquals(root && phone && enabled, ArtseekProtocol.TOOL in names)
        }
        val classified = ApprovalClassifier.classify(ArtseekProtocol.TOOL, JSONObject())
        assertEquals(ApprovalCategory.PHONE, classified?.category)
        assertEquals(PhoneActionKind.OBSERVE, classified?.phoneKind)
    }
}
