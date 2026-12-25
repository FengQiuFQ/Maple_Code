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

    @Test
    fun `requests expose only fixed read-only observations and self-check`() {
        val tree = ArtseekProtocol.treeRequest("com.example.visible")
        assertEquals("tree", tree.getString("op"))
        assertEquals("com.example.visible", tree.getString("pkg"))
        assertEquals(ArtseekProtocol.VIEW_TIMEOUT_MS, tree.getLong("timeoutMs"))
        assertTrue(tree.getJSONObject("params").getBoolean("onlyFocused"))
        assertEquals(12, tree.getJSONObject("params").getInt("maxDepth"))
        assertFalse(tree.getBoolean("freeze"))
        assertFalse(tree.getBoolean("madvise"))
        assertFalse(tree.has("pid"))
        assertFalse(tree.getJSONObject("params").has("rootAddr"))
        assertEquals("ping", ArtseekProtocol.pingRequest().getString("op"))
        val check = ArtseekProtocol.selfCheckRequest(321)
        assertEquals("selfcheck", check.getString("op"))
        assertEquals(321, check.getInt("pid"))
        assertFalse(check.has("pkg"))
        assertThrows(IllegalArgumentException::class.java) { ArtseekProtocol.selfCheckRequest(0) }
    }

    @Test
    fun `tree target accepts an observed package rather than a pid process suffix or shell input`() {
        for (invalid in listOf("", "com.example.app:worker", "com.example.app;id", "123", "com.example.app\nother")) {
            assertThrows(IllegalArgumentException::class.java) { ArtseekProtocol.treeRequest(invalid) }
        }
    }

    @Test
    fun `native references and text belong only to compact inspection not the observation supplement`() {
        val native = node().put("addr", "PRIVATE_ADDRESS").put("a11yViewId", "PRIVATE_ID")
            .put("text", "PRIVATE_PASSWORD").put("desc", "PRIVATE_DESCRIPTION")
            .put("tag", "PRIVATE_TAG").put("unknown", "PRIVATE_OBJECT")
            .put("screenBounds", JSONObject().put("left", -20).put("top", -10).put("right", 140).put("bottom", 300))
            .put("transform", JSONObject().put("scaleX", 1.5).put("translationX", 20))
            .put("transformSource", "native")
        val compact = ArtseekProtocol.compactTree(data(native), 10).getJSONArray("native_views").getJSONObject(0)
        for (key in listOf("className", "addr", "a11yViewId", "text", "desc", "visibleBounds", "screenBounds", "transform", "transformSource")) {
            assertEquals(key, native.get(key).toString(), compact.get(key).toString())
        }
        val result = ArtseekProtocol.visibleTree(data(native), 100, 200, 10)
        val view = result.getJSONArray("native_views").getJSONObject(0)
        assertEquals("android.widget.EditText", view.getString("class_name"))
        assertTrue(view.getBoolean("clickable"))
        assertFalse(result.toString().contains("PRIVATE_"))
        assertFalse(view.has("transform"))
        assertFalse(view.has("transformSource"))
        assertFalse(result.getBoolean("accessibility_node_ids"))
        assertEquals("screen", result.getString("coordinate_space"))
        assertFalse(view.has("index"))
    }

    @Test
    fun `only focused visible viewport nodes with usable bounds enter the observation supplement`() {
        val hidden = node().put("effectiveVisible", false)
            .put("children", JSONArray().put(node()))
        val root = node().put("children", JSONArray()
            .put(hidden).put(node().put("visibility", "INVISIBLE"))
            .put(node().put("inViewport", false))
            .put(node().put("visibleBounds", JSONObject().put("left", 150).put("top", 0).put("right", 180).put("bottom", 20))))
        val observed = ArtseekProtocol.visibleTree(data(root), 100, 200, 10)
        assertEquals(1, observed.getJSONArray("native_views").length())
        assertEquals(5, ArtseekProtocol.compactTree(data(root), 10).getJSONArray("native_views").length())
        val unfocused = data(node()).getJSONArray("roots").getJSONObject(0).put("hasWindowFocus", false)
        assertEquals(0, ArtseekProtocol.visibleTree(JSONObject().put("roots", JSONArray().put(unfocused)), 100, 200, 10)
            .getJSONArray("native_views").length())
    }

    @Test
    fun `only the observation supplement clips screen bounds and omits malformed bounds`() {
        val clipped = node().put("visibleBounds", JSONObject().put("left", -20).put("top", -10).put("right", 140).put("bottom", 300))
        val bounds = ArtseekProtocol.visibleTree(data(clipped), 100, 200, 10).getJSONArray("native_views")
            .getJSONObject(0).getJSONObject("bounds")
        assertEquals(0.0, bounds.getDouble("left"), 0.0)
        assertEquals(0.0, bounds.getDouble("top"), 0.0)
        assertEquals(100.0, bounds.getDouble("right"), 0.0)
        assertEquals(200.0, bounds.getDouble("bottom"), 0.0)
        val malformed = node().put("visibleBounds", JSONObject().put("left", 0).put("top", 0).put("bottom", 30))
        assertEquals(0, ArtseekProtocol.visibleTree(data(malformed), 100, 200, 10).getJSONArray("native_views").length())
        for (native in listOf(clipped, malformed)) {
            val compact = ArtseekProtocol.compactTree(data(native), 10).getJSONArray("native_views").getJSONObject(0)
            assertEquals(native.getJSONObject("visibleBounds").toString(), compact.getJSONObject("visibleBounds").toString())
        }
    }

    @Test
    fun `observation supplement truncates at the requested node budget`() {
        val root = node().put("children", JSONArray().put(node()).put(node()))
        val result = ArtseekProtocol.visibleTree(data(root), 100, 200, 1)
        assertEquals(1, result.getJSONArray("native_views").length())
        assertTrue(result.getBoolean("truncated"))
    }

    @Test
    fun `app window display content service and age must still match`() {
        val before = ArtseekProtocol.WindowStamp("com.example.visible", 7, 0, 22, 30, 1_000)
        assertTrue(before.matches(before.copy(capturedAtElapsedMs = 2_000), 2_000))
        for (after in listOf(before.copy(packageName = "com.example.other"), before.copy(windowId = 8),
            before.copy(displayId = 1), before.copy(serviceToken = 23), before.copy(contentGeneration = 31))) {
            assertFalse(before.matches(after, 2_000))
        }
        assertFalse(before.matches(before, 999))
        assertFalse(before.matches(before, 4_001))
        assertFalse(before.copy(displayId = 1).matches(before.copy(displayId = 1), 2_000))
    }

    private fun data(tree: JSONObject): JSONObject = JSONObject().put("roots", JSONArray()
        .put(JSONObject().put("hasWindowFocus", true).put("tree", tree)))

    private fun node(): JSONObject = JSONObject().put("className", "android.widget.EditText")
        .put("effectiveVisible", true).put("visibility", "VISIBLE").put("inViewport", true)
        .put("clickable", true).put("scrollable", false).put("enabled", true)
        .put("visibleBounds", JSONObject().put("left", 10).put("top", 10).put("right", 90).put("bottom", 30))
}
