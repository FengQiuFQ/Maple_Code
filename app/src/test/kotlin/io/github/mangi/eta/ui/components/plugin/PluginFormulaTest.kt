package io.github.mangi.eta.ui.components.plugin

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginFormulaTest {
    @Test
    fun matchesSdkArithmeticAndWorkbenchLocalDraftFormula() {
        val data = JSONObject("""{"a":"3","b":4,"rows":[2],"form":{"amount":"2.5","count":4}}""")
        formula(11.0, "data.a + data.b * data.rows[0]", data)
        formula(1.0, "data.b-data.a", data)
        formula(5.0, "clamp(abs(-8), 0, max(2, 5))", data)
        formula(1.0, "-5 % -3", data)
        formula(10.0, "data.form.amount * data.form.count", data)
        formula(2.0, "+.5 + 1.5e0", data)
        formula(14.0, "2 * (3 + 4)", data)
    }

    @Test
    fun preservesArrayIndexSemanticsWithoutExposingArrayProperties() {
        val data = JSONObject("""{"rows":[[2,3]],"object":{"length":"2.5","0":4}}""")
        formula(3.0, "data.rows[0][1]", data)
        formula(2.5, "data.object.length", data)
        formula(4.0, "data.object[0]", data)
        formula(7.0, "data[0]", JSONArray().put(7))
        for (source in listOf("data.rows.length", "data.rows[0].length", "data.rows[1]", "data.rows[999999]", "data.rows[1000000]")) {
            assertNull(source, evaluatePluginFormula(source, data))
        }
    }

    @Test
    fun acceptsOnlyFiniteNumbersAndDecimalNumericText() {
        for (text in listOf("3", " -2.5 ", ".5", "+2.", "1e2", "-1E-2")) {
            val data = JSONObject().put("n", text)
            formula(text.trim().toDouble(), "data.n", data)
        }
        for (value in listOf("", " ", "0x10", "1_000", "NaN", "Infinity", "1e999", true, JSONObject.NULL)) {
            assertNull(value.toString(), evaluatePluginFormula("data.n", JSONObject().put("n", value)))
        }
        assertNull(evaluatePluginFormula("data.n", mapOf("n" to Double.POSITIVE_INFINITY)))
    }

    @Test
    fun rejectsUnboundedOrExecutableSyntaxAndWrongFunctionArities() {
        val data = JSONObject().put("a", 3)
        val invalid = listOf(
            "", "1/0", "0/0", "1%0", "1e999", "data.missing", "Math.random()", "while(true){}", "data.a=4",
            "data.a()", "data['a']", "1;2", "1+", "1 2", "true", "sqrt(4)", "2^3", "1<2", "min(1)", "max(1,2,3)",
            "abs()", "abs(1,2)", "clamp(1,3,2)", "clamp(1,2)", "clamp(1,2,3,4)", "1".repeat(257), "(".repeat(20) + "1" + ")".repeat(20)
        )
        for (source in invalid) assertNull(source, evaluatePluginFormula(source, data))
        assertNull(evaluatePluginFormula(null, data))
    }

    @Test
    fun enforcesTokenDepthAndDataPathSegmentBudgets() {
        formula(64.0, List(64) { "1" }.joinToString("+"), JSONObject())
        assertNull(evaluatePluginFormula(List(65) { "1" }.joinToString("+"), JSONObject()))
        assertNull(evaluatePluginFormula("-".repeat(16) + "1", JSONObject()))
        var data = JSONObject().put("a", 2)
        repeat(15) { data = JSONObject().put("a", data) }
        formula(2.0, "data" + ".a".repeat(16), data)
        assertNull(evaluatePluginFormula("data" + ".a".repeat(17), data))
    }

    @Test
    fun reportsInvalidFormulaLocationsAndLeavesBoundDataUntouched() {
        val marker = JSONObject().put("$", "data.template")
        val data = JSONObject().put("template", JSONObject().put("=", "1+2"))
        val source = JSONObject().put("value", JSONObject().put("=", "1/0")).put("data", marker)
            .put("items", JSONArray().put(JSONObject().put("=", "2*3")))
        val invalid = mutableListOf<String>()
        val resolved = resolvePluginFormulas(source, data, invalid::add) as JSONObject
        assertTrue(resolved.isNull("value"))
        assertEquals(listOf("view.value"), invalid)
        assertSame(marker, resolved.getJSONObject("data"))
        assertEquals(6.0, resolved.getJSONArray("items").getDouble(0), 0.0)
        assertTrue(source.get("value") is JSONObject)
    }

    private fun formula(expected: Double, source: String, data: Any?) {
        assertEquals(source, expected, evaluatePluginFormula(source, data) ?: error(source), 0.0)
    }
}
