package io.github.mangi.eta.ui.components.plugin

import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginControlModelsTest {
    private fun input(type: String, properties: JSONObject.() -> Unit = {}): PluginControlSpec =
        requireNotNull(parsePluginControl(JSONObject().put("type", type).put("label", "Name").put("bind", "data.form.name").apply(properties)))

    @Test
    fun unicodeLengthAndClippingUseCodePointsInsteadOfUtf16Units() {
        val spec = input("textField") { put("minLength", 2); put("maxLength", 3) }
        assertEquals(2, pluginControlLength("A😀"))
        assertEquals("A😀", pluginControlClip("A😀B", 2))
        assertNull(spec.validate("A😀"))
        assertEquals(PluginControlError.Length, spec.validate("😀"))
        assertEquals(PluginControlError.Length, spec.validate("😀😀😀😀"))
    }

    @Test
    fun requiredAcceptsFalseAndZeroWhileOptionalNumberSubmitsNull() {
        assertNull(input("toggle") { put("required", true) }.validate(false))
        assertNull(input("number") { put("required", true) }.validate(0))
        assertEquals(PluginControlError.Required, input("textField") { put("required", true) }.validate("  "))
        assertEquals(PluginControlError.Required, input("chips") {
            put("required", true); put("multi", true); put("options", JSONArray().put("one"))
        }.validate(JSONArray()))
        assertNull(input("number").submitted(""))
        assertEquals(12.5, input("number").submitted("12.5"))
    }

    @Test
    fun numberDraftsAreValidatedOnlyAtSubmissionAndRejectNonDecimalInputs() {
        val spec = input("number") { put("min", -10); put("max", 10) }
        for (draft in listOf("-", ".", "1e", "NaN", "Infinity", "0x1p0", "1f")) {
            assertEquals(draft, PluginControlError.Number, spec.validate(draft))
        }
        assertNull(spec.validate("-0.25"))
        assertNull(spec.validate("1."))
        assertNull(spec.validate("1e-3"))
        assertEquals(PluginControlError.Bounds, spec.validate(10.1))
        assertEquals(PluginControlError.Number, spec.validate(Double.POSITIVE_INFINITY))
    }

    @Test
    fun rangeRequiresExactlyTwoOrderedFiniteValuesInBounds() {
        val spec = input("slider") { put("range", true); put("min", 0); put("max", 100); put("step", 5) }
        assertNull(spec.validate(JSONArray().put(20).put(80)))
        assertEquals(PluginControlError.Invalid, spec.validate(JSONArray().put(80).put(20)))
        assertEquals(PluginControlError.Invalid, spec.validate(JSONArray().put(20)))
        assertEquals(PluginControlError.Bounds, spec.validate(JSONArray().put(-1).put(80)))
        assertEquals(PluginControlError.Number, spec.validate(JSONArray().put("NaN").put(80)))
    }

    @Test
    fun sliderRequiresBetweenOneAndThousandEqualDivisions() {
        fun slider(step: Double) = parsePluginControl(JSONObject().put("type", "slider").put("label", "Slider").put("min", 0).put("max", 100).put("step", step))
        assertNotNull(slider(5.0))
        assertNotNull(slider(0.1))
        assertNull(slider(3.0))
        assertNull(slider(0.01))
        assertNull(slider(0.0))
    }

    @Test
    fun stepperClampsToExactEndpointsAndDisablesUnrepresentableDirections() {
        val spec = input("stepper") { put("min", 0.1); put("max", 0.3); put("step", 0.15) }
        assertEquals(0.3, pluginControlStep(spec, 0.25, true))
        assertEquals(0.1, pluginControlStep(spec, 0.2, false))
        assertNull(pluginControlStep(spec, 0.3, true))
        val precise = input("stepper") { put("min", 0); put("max", 1e12); put("step", 1e-9) }
        assertNull(pluginControlStep(precise, 1e11, true))
        assertNull(pluginControlStep(precise, 1e11, false))
        assertEquals("0.30000000000000004", pluginControlDisplay(0.1 + 0.2))
    }

    @Test
    fun choicesRejectValuesOutsideDeclaredOptionsAndKeepMultiShape() {
        val single = input("select") { put("options", JSONArray().put("one").put("two")) }
        assertNull(single.validate("one"))
        assertEquals(PluginControlError.Invalid, single.validate("three"))
        assertEquals(PluginControlError.Invalid, single.validate(JSONArray().put("one")))
        val multi = input("chips") { put("multi", true); put("options", JSONArray().put("one").put("two")) }
        assertNull(multi.validate(JSONArray().put("one").put("two")))
        assertEquals(PluginControlError.Invalid, multi.validate("one"))
        assertEquals(PluginControlError.Invalid, multi.validate(JSONArray().put("three")))
    }

    @Test
    fun calendarAndTimeUseRealDatesAndStrictWireFormats() {
        assertEquals(LocalDate.of(2024, 2, 29), pluginControlDate("2024-02-29"))
        for (invalid in listOf("2025-02-29", "2026-04-31", "1899-12-31", "2101-01-01", "2026-1-01")) assertNull(invalid, pluginControlDate(invalid))
        assertNotNull(pluginControlTime("00:00"))
        assertNotNull(pluginControlTime("23:59"))
        for (invalid in listOf("24:00", "12:60", "9:30", "09:30:00", "09:30Z")) assertNull(invalid, pluginControlTime(invalid))
        val date = input("date") { put("minDate", "2026-01-01"); put("maxDate", "2026-12-31") }
        assertNull(date.validate("2026-12-24"))
        assertEquals(PluginControlError.Date, date.validate("2027-01-01"))
    }

    @Test
    fun patternsAreNamedAndBoundedAndRatingsRequireIntegers() {
        assertTrue(pluginControlMatches("email", "person@example.test"))
        assertFalse(pluginControlMatches("email", "person@domain"))
        assertTrue(pluginControlMatches("slug", "maple-code-2"))
        assertFalse(pluginControlMatches("slug", "Maple_code"))
        assertFalse(pluginControlMatches(".*", "anything"))
        assertFalse(pluginControlMatches("alphanumeric", "a".repeat(4001)))
        assertNull(parsePluginControl(JSONObject().put("type", "textField").put("label", "Name").put("pattern", ".*")))
        assertNull(input("rating").validate(0))
        assertEquals(PluginControlError.Invalid, input("rating").validate(2.5))
        assertEquals(PluginControlError.Bounds, input("rating").validate(6))
    }

    @Test
    fun missingBindingsAreReadOnlyAndPasswordDefinitionsAreRejected() {
        val unbound = requireNotNull(parsePluginControl(JSONObject().put("type", "textField").put("label", "Name")))
        assertTrue(unbound.readOnly)
        assertNull(parsePluginControl(JSONObject().put("type", "textField").put("label", "Name").put("bind", "data.__proto__.name")))
        assertNull(parsePluginControl(JSONObject().put("type", "textField").put("label", "Name").put("password", true)))
        assertNull(parsePluginControl(JSONObject().put("type", "textField").put("label", "")))
    }

    @Test
    fun payloadBudgetMeasuresUtf8AfterMergingStaticArguments() {
        val action = JSONObject().put("id", "save").put("args", JSONObject().put("value", "old"))
        assertTrue(pluginControlPayloadFits(action, JSONObject().put("value", "new")))
        assertFalse(pluginControlPayloadFits("save", JSONObject().put("value", "字".repeat(1400))))
        assertFalse(pluginControlPayloadFits(JSONObject().put("args", JSONObject().put("hint", "x".repeat(1024))), JSONObject()))
        assertTrue(pluginControlPayloadFits("save", JSONObject().put("value", "x".repeat(4000))))
    }

    @Test
    fun upstreamWorkbenchInitialValuesValidateAndSubmitAllThirteenFields() {
        val fixture = javaClass.getResourceAsStream("/plugins/workbench-controls.json")!!.bufferedReader().use { JSONObject(it.readText()) }
        val fields = fixture.getJSONArray("controls")
        val data = fixture.getJSONObject("data")
        val values = JSONObject()
        val types = mutableSetOf<String>()
        for (index in 0 until fields.length()) {
            val field = fields.getJSONObject(index)
            val spec = requireNotNull(parsePluginControl(field))
            val value = spec.effective(pluginBindingRead(data, spec.bind!!))
            assertNull(spec.bind, spec.validate(value))
            values.put(spec.bind, spec.submitted(value) ?: JSONObject.NULL)
            types += spec.type
        }
        assertEquals(13, values.length())
        assertEquals(PluginControlTypes, types)
        assertEquals("Ada", values.getString("data.form.name"))
        assertEquals(12.5, values.getDouble("data.form.amount"), 0.0)
        assertEquals(2, values.getJSONArray("data.form.range").length())
        assertTrue(pluginControlPayloadFits("save", JSONObject().put("values", values)))
    }
}
