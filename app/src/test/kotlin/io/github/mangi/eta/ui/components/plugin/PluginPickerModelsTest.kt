package io.github.mangi.eta.ui.components.plugin

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class PluginPickerModelsTest {
    @Test
    fun promptSubmissionUsesTypedValuesAndCountsUnicodeCodePoints() {
        val prompt = parsePluginPickerPrompt(JSONObject("""{
          "promptId":"abcdefghijklmnopqrstuvwxyz012345","title":"Details","fields":[
            {"name":"name","type":"text","label":"Name","required":true,"maxLength":2},
            {"name":"n","type":"number","label":"Number","min":1,"max":3},
            {"name":"flag","type":"toggle","label":"Flag","required":true}
          ]
        }"""))!!
        val values = pluginPickerPromptValues(prompt.fields, mapOf("name" to "中😀", "n" to "2.5", "flag" to false, "extra" to "ignored"))
        assertEquals("中😀", values.getString("name"))
        assertEquals(2.5, values.getDouble("n"), 0.0)
        assertFalse(values.getBoolean("flag"))
        assertFalse(values.has("extra"))
        assertInvalid(prompt.fields, mapOf("name" to "中😀x", "flag" to false), PluginPickerInputReason.Length)
        assertInvalid(prompt.fields, mapOf("name" to " ", "flag" to false), PluginPickerInputReason.Required)
        assertInvalid(prompt.fields, mapOf("name" to "ok", "n" to "NaN", "flag" to false), PluginPickerInputReason.Number)
        assertInvalid(prompt.fields, mapOf("name" to "ok", "n" to "4", "flag" to false), PluginPickerInputReason.Bounds)
    }

    @Test
    fun textCleaningMatchesTheBridgeAndEmptyOptionalValuesAreOmitted() {
        val fields = listOf(PluginPickerField("text", "text", "Text", false, "", 500, null, null, emptyList(), null))
        assertEquals("one\ntwo\tthree", pluginPickerPromptValues(fields, mapOf("text" to "one\r\ntwo\tthree\u0000")).getString("text"))
        assertEquals(0, pluginPickerPromptValues(fields, mapOf("text" to "\u0000 \n")).length())
    }

    @Test
    fun selectValuesMustMatchDeclaredOptionsAndInvalidRequestsAreRejected() {
        val raw = JSONObject("""{"promptId":"abcdefghijklmnopqrstuvwxyz012345","title":"Choose","fields":[
          {"name":"kind","type":"select","label":"Kind","options":[{"value":"a","label":"A"}]}]}""")
        val prompt = parsePluginPickerPrompt(raw)!!
        assertNotNull(prompt)
        assertEquals("a", pluginPickerPromptValues(prompt.fields, mapOf("kind" to "a")).getString("kind"))
        assertInvalid(prompt.fields, mapOf("kind" to "b"), PluginPickerInputReason.Option)
        raw.getJSONArray("fields").getJSONObject(0).put("name", "constructor")
        assertNull(parsePluginPickerPrompt(raw))
        raw.put("promptId", "file:///device/path")
        assertNull(parsePluginPickerPrompt(raw))
    }

    @Test
    fun fileLabelsNeverContainDevicePathsAndRespectUnicodeLength() {
        assertEquals("测试.txt", pluginPickerFileName("content://provider/private/测试.txt"))
        assertEquals("file.txt", pluginPickerFileName("C:\\private\\file.txt\u0000"))
        val name = pluginPickerFileName("😀".repeat(129))
        assertEquals(128, name.codePointCount(0, name.length))
        assertEquals(256, name.length)
    }

    private fun assertInvalid(fields: List<PluginPickerField>, values: Map<String, Any?>, reason: PluginPickerInputReason) {
        try {
            pluginPickerPromptValues(fields, values)
            fail("Expected $reason")
        } catch (error: PluginPickerInputError) {
            assertEquals(reason, error.reason)
        }
    }
}
