package io.github.mangi.eta.data.theme

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginThemeSpecTest {
    @Test
    fun themeIdentityCannotShadowPackagesOrBuiltins() {
        val item = JSONObject("""{"id":"paper","label":"Paper"}""")
        assertEquals("plugin:@maple/theme:paper", parsePluginThemeSpec("@maple/theme", item)?.id)
        assertEquals("@maple/theme", pluginThemeOwner("plugin:@maple/theme:paper"))
        assertNull(parsePluginThemeSpec("other:package", item))
        assertNull(parsePluginThemeSpec("package", JSONObject("""{"id":"bad/path"}""")))
        assertNull(parsePluginThemeSpec("package", JSONObject().put("id", "x".repeat(33))))
        for (id in listOf("paper", "plugin:package:theme:extra", "plugin::theme", "plugin:package:")) {
            assertNull(id, pluginThemeOwner(id))
        }
    }

    @Test
    fun colorsAreStrictAndAlphaOnlyBelongsToContainerFills() {
        val spec = parsePluginThemeSpec("colors", JSONObject("""{
          "id":"custom","light":{"primary":"#123456","surface":"#80123456","cardFill":"#80123456",
          "sheetFill":"#C0123456","unknown":"#111111","onSurface":"javascript:test","link":123}}
        """))!!
        assertEquals(0xFF123456.toInt(), spec.light["primary"])
        assertEquals(0x80123456.toInt(), spec.light["cardFill"])
        assertEquals(0xC0123456.toInt(), spec.light["sheetFill"])
        assertEquals(3, spec.light.size)
        assertNull(parsePluginThemeColor("#FFF"))
        assertNull(parsePluginThemeColor(" #123456"))
        assertNull(parsePluginThemeColor("#80123456"))
    }

    @Test
    fun lightAndDarkPalettesRemainIndependent() {
        val spec = parsePluginThemeSpec("adaptive", JSONObject("""{
          "id":"custom","seed":"#102030","seedDark":"#A0B0C0",
          "light":{"onSurface":"#112233"},"dark":{"onSurface":"#DDEEFF"}}
        """))!!
        assertEquals(0xFF102030.toInt(), spec.keyColor(false))
        assertEquals(0xFFA0B0C0.toInt(), spec.keyColor(true))
        assertEquals(0xFF112233.toInt(), spec.colors(false)["onSurface"])
        assertEquals(0xFFDDEEFF.toInt(), spec.colors(true)["onSurface"])
        assertEquals(0xFF102030.toInt(), parsePluginThemeSpec("a", JSONObject("""{"id":"x","seed":"#102030"}"""))?.keyColor(true))
    }

    @Test
    fun invalidEnumsAndOutOfRangeDimensionsNeverReachUi() {
        val spec = parsePluginThemeSpec("bounds", JSONObject("""{
          "id":"bounded","tintHue":361,"tintChroma":-1,"glowOpacity":"1",
          "surface":{"preset":"outlined","pattern":"javascript","patternOpacity":0.8},
          "bubble":{"userStyle":"accent","assistantStyle":"card","cornerStyle":"bevel","corners":999,"sendButtonShape":"square"}}
        """))!!
        assertNull(spec.tintHue)
        assertNull(spec.tintChroma)
        assertNull(spec.corners)
        assertFalse(spec.surface.containsKey("pattern"))
        assertEquals("outlined", spec.surface["preset"])
        assertEquals("accent", spec.bubble["userStyle"])
        assertEquals("bevel", spec.bubble["cornerStyle"])
        assertEquals("square", spec.bubble["sendButtonShape"])
    }

    @Test
    fun supportedPresetIdsUseMapleMappingsAndOwnValuesWin() {
        for (id in listOf("paper", "bamboo-celadon", "terminal-noir", "sakura-card", "amber-cafe")) {
            val spec = parsePluginThemeSpec("preset", JSONObject().put("id", "custom").put("extends", id))!!
            assertNotNull(spec.seed)
            assertNotNull(spec.seedDark)
            assertTrue(spec.surface.isNotEmpty())
            assertTrue(spec.bubble.isNotEmpty())
        }
        val spec = parsePluginThemeSpec("preset", JSONObject("""{
          "id":"custom","extends":"paper","seed":"#123456","bubble":{"composerStyle":"outlined","corners":0}}
        """))!!
        assertEquals(0xFF123456.toInt(), spec.seed)
        assertEquals("outlined", spec.bubble["composerStyle"])
        assertEquals(0f, spec.corners)
        assertNull(pluginThemePreset("plugin:somebody:custom"))
    }

    @Test
    fun inheritedSurfaceAndBubbleRolesCanBeOverriddenIndependently() {
        val item = JSONObject("""{"id":"night","extends":"terminal-noir","bubble":{"headerStyle":"minimal"},"surface":{"pattern":"none"}}""")
        val spec = parsePluginThemeSpec("theme", item)!!
        assertEquals("outlined", spec.surface["preset"])
        assertEquals("none", spec.surface["pattern"])
        assertEquals("minimal", spec.bubble["headerStyle"])
        assertEquals("dashed", spec.bubble["turnDivider"])
        assertEquals("square", spec.bubble["sendButtonShape"])
        assertEquals(10f, spec.corners)
    }

    @Test
    fun parsingDoesNotMutateTheHostContribution() {
        val item = JSONObject("""{"id":"x","extends":"paper","light":{"primary":"#abcdef"},"bubble":{"corners":36}}""")
        val before = item.toString()
        val first = parsePluginThemeSpec("a", item)!!
        assertEquals(before, item.toString())
        assertEquals(0xFFABCDEF.toInt(), first.light["primary"])
        assertEquals(36f, first.corners)
        assertEquals(first, parsePluginThemeSpec("a", item))
    }

    @Test
    fun declaredGlowUsesProtocolDefaultWithoutInventingAnyColors() {
        val spec = parsePluginThemeSpec("theme", JSONObject("""{"id":"x","light":{"glowPrimary":"#112233"}}"""))!!
        assertEquals(1f, spec.glowOpacity)
        assertEquals(setOf("glowPrimary"), spec.light.keys)
        assertTrue(spec.dark.isEmpty())
        assertNull(spec.seed)
        val off = parsePluginThemeSpec("theme", JSONObject("""{"id":"x","glowOpacity":0}"""))!!
        assertEquals(0f, off.glowOpacity)
        assertTrue(off.light.isEmpty())
    }
}
