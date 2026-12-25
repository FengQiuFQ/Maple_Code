package io.github.mangi.eta.ui.components.plugin

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginBindingTest {
    @Test
    fun readsNestedObjectsArraysAndNumericObjectKeys() {
        val data = JSONObject("""{"rows":[{"name":"Maple","empty":null}],"object":{"0":3},"flag":false,"zero":0}""")
        assertEquals("Maple", pluginBindingRead(data, "data.rows[0].name"))
        assertEquals("Maple", pluginBindingRead(data, "data.rows.0.name"))
        assertEquals(3, pluginBindingRead(data, "data.object[0]"))
        assertEquals(false, pluginBindingRead(data, "data.flag"))
        assertEquals(0, pluginBindingRead(data, "data.zero"))
        assertSame(data, pluginBindingRead(data, "data"))
        for (path in listOf("data.rows[0].empty", "data.rows[2]", "data.rows.length", "data.nope.x")) {
            assertNull(path, pluginBindingRead(data, path))
        }
    }

    @Test
    fun rejectsMalformedAndExcessivelyDeepReadPaths() {
        val data = JSONObject().put("a", 1)
        for (path in listOf("a", "database.a", "data..a", "data.a[]", "data.a[-1]", "data.a[0x1]", "data.a]", "data.a[2147483648]")) {
            assertNull(path, parsePluginBindingPath(path))
            assertNull(path, pluginBindingRead(data, path))
        }
        assertEquals(16, parsePluginBindingPath("data" + ".a".repeat(16))?.size)
        assertNull(parsePluginBindingPath("data" + ".a".repeat(17)))
    }

    @Test
    fun onlyAnExactSingleDollarKeyIsABinding() {
        val data = JSONObject().put("title", "Maple")
        val binding = JSONObject().put("$", "data.title")
        val ordinary = JSONObject().put("$", "data.title").put("extra", true)
        assertEquals("Maple", resolvePluginBinding(binding, data))
        assertNull(pluginBindingPath(ordinary))
        assertSame(ordinary, resolvePluginBinding(ordinary, data))
        assertNull(pluginBindingPath(JSONObject().put("$", 1)))
    }

    @Test
    fun aBoundObjectIsDataEvenWhenItLooksLikeAFormulaOrBinding() {
        val formula = JSONObject().put("=", "1 + 2")
        val binding = JSONObject().put("$", "data.secret")
        val rows = JSONArray().put(JSONObject().put("type", "text").put("text", formula))
        val data = JSONObject().put("formula", formula).put("binding", binding).put("rows", rows).put("secret", "value")
        val scope = PluginBindingScope(data)
        assertSame(formula, scope.resolve(JSONObject().put("$", "data.formula")))
        assertSame(binding, scope.resolve(JSONObject().put("$", "data.binding")))
        assertSame(rows, scope.resolve(JSONObject().put("$", "data.rows")))
    }

    @Test
    fun resolvesTemplateValuesAndBlocksDynamicComponentTypes() {
        val data = JSONObject("""{"name":"Maple","type":"text","price":"2.5","count":4}""")
        val source = JSONObject("""{"type":"metric","label":{"$":"data.name"},"value":{"=":"data.price * data.count"},"children":[{"type":{"$":"data.type"}},{"type":{"=":"1+1"}}]}""")
        val resolved = PluginBindingScope(data).resolve(source) as JSONObject
        assertEquals("Maple", resolved.getString("label"))
        assertEquals(10.0, resolved.getDouble("value"), 0.0)
        assertTrue(resolved.getJSONArray("children").getJSONObject(0).isNull("type"))
        assertTrue(resolved.getJSONArray("children").getJSONObject(1).isNull("type"))
        assertTrue(source.get("label") is JSONObject)
    }

    @Test
    fun inputBindingsMakeWritableDataOverrideLiteralValues() {
        val source = JSONObject("""{"type":"form","children":[{"type":"textField","bind":"data.form.name","value":"literal"},{"type":"number","bind":"data.form.amount"}]}""")
        val template = pluginInputBindings(source) as JSONObject
        val data = JSONObject("""{"form":{"name":"remote","amount":"2.5"}}""")
        val resolved = PluginBindingScope(data).resolve(template) as JSONObject
        assertEquals("remote", resolved.getJSONArray("children").getJSONObject(0).get("value"))
        assertEquals("2.5", resolved.getJSONArray("children").getJSONObject(1).get("value"))
        assertEquals("literal", source.getJSONArray("children").getJSONObject(0).get("value"))
        val bound = JSONObject().put("$", "data.template")
        assertSame(bound, pluginInputBindings(bound))
    }

    @Test
    fun writablePathsMatchSdkObjectOnlyGrammarAndLimits() {
        for (path in listOf("data.form.first-name", "data._", "data.A0", "data." + "a".repeat(64))) {
            assertTrue(path, pluginWritablePath(path))
        }
        for (path in listOf("data", "data.", "form.name", "data..name", "data.a[0]", "data.1name", "data.__proto__.x", "data.prototype", "data.constructor", "data." + "a".repeat(65), "data" + ".a".repeat(17))) {
            assertFalse(path, pluginWritablePath(path))
        }
        assertFalse(pluginWritablePath("data." + List(4) { "a".repeat(64) }.joinToString(".")))
    }

    @Test
    fun writesDraftWithoutChangingPluginOwnedNestedObjects() {
        val remote = JSONObject("""{"form":{"name":"before","keep":{"n":1}},"untouched":2}""")
        val draft = JSONObject().put("form", remote.getJSONObject("form")).put("untouched", 2)
        assertTrue(pluginBindingWrite(draft, "data.form.name", "after"))
        assertEquals("before", remote.getJSONObject("form").getString("name"))
        assertEquals("after", draft.getJSONObject("form").getString("name"))
        assertNotSame(remote.getJSONObject("form"), draft.getJSONObject("form"))
        assertSame(remote.getJSONObject("form").getJSONObject("keep"), draft.getJSONObject("form").getJSONObject("keep"))
        assertEquals(2, draft.getInt("untouched"))
        assertTrue(pluginBindingWrite(draft, "data.form.name", null))
        assertTrue(draft.getJSONObject("form").has("name"))
        assertTrue(draft.getJSONObject("form").isNull("name"))
    }

    @Test
    fun writesMissingObjectsButRejectsInvalidPathsBeforeMutation() {
        val draft = JSONObject().put("form", "old")
        assertTrue(pluginBindingWrite(draft, "data.form.name", "Maple"))
        assertEquals("Maple", draft.getJSONObject("form").getString("name"))
        val before = draft.toString()
        assertFalse(pluginBindingWrite(draft, "data.form[0]", 1))
        assertFalse(pluginBindingWrite(draft, "data.form.name", Double.NaN))
        assertEquals(before, draft.toString())
    }

    @Test
    fun deeplyNestedTemplatesStopAtTheResolutionLimit() {
        var source = JSONObject().put("value", 1)
        repeat(70) { source = JSONObject().put("child", source) }
        var resolved = PluginBindingScope(JSONObject()).resolve(source) as JSONObject
        repeat(64) { resolved = resolved.getJSONObject("child") }
        assertTrue(resolved.isNull("child"))
    }
}
