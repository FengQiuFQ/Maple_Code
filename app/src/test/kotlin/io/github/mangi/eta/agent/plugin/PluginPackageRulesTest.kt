package io.github.mangi.eta.agent.plugin

import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginPackageRulesTest {
    @Test
    fun npmRangesIncludePrereleasesAndHonorUpperBounds() {
        val version = "0.3.0-rc.2"
        listOf("*", "0.3", "^0.3.0-rc.1", ">=0.2.0-0 <0.4.0-0", "0.2.2 || 0.3.0-rc.2", ">= 0.3.0-rc.1 < 0.4.0").forEach {
            assertTrue(it, PluginSemver.satisfies(version, it))
        }
        listOf("", " ", ">=0.3.0-rc.4 <0.4.0-0", "^0.2.0-rc.1", "<0.3.0-0", "workspace:*", ">=banana", "* || broken").forEach {
            assertFalse(it, PluginSemver.satisfies(version, it))
        }
        assertTrue(PluginSemver.satisfies("1.2.0-alpha.1", "~1.2"))
        assertTrue(PluginSemver.satisfies("1.2.0-alpha.1", "1.2 - 1.3"))
        assertFalse(PluginSemver.satisfies("1.2.3-alpha.1", "~1.2.3"))
        assertTrue(PluginSemver.satisfies("1.3.0-alpha.1", ">1.2"))
        assertFalse(PluginSemver.satisfies("1.3.0-alpha.1", "<=1.2"))
        assertFalse(PluginSemver.valid("1.02.3"))
        assertFalse(PluginSemver.valid("1.2.3-01"))
        assertEquals(0, PluginSemver.compare("1.2.3+build.1", "1.2.3+build.2"))
    }

    @Test
    fun engineDeclarationOverridesPeersAndWorkspacePeersUseCurrentEngine() {
        val manifest = base().put("engines", JSONObject().put("dsh", "^0.3.0-rc.1"))
            .put("peerDependencies", JSONObject().put("@deepseek-ai/dsh-tools", "0.2.2-rc.1"))
        assertTrue(PluginPackageRules.compatibilityIssues(manifest).isEmpty())
        manifest.remove("engines")
        assertEquals(1, PluginPackageRules.compatibilityIssues(manifest).size)
        manifest.put("peerDependencies", JSONObject().put("@deepseek-ai/dsh-tools", "workspace:^"))
        assertTrue(PluginPackageRules.compatibilityIssues(manifest).isEmpty())
        manifest.put("engines", JSONObject().put("dsh", "workspace:^"))
        assertEquals(1, PluginPackageRules.compatibilityIssues(manifest).size)
    }

    @Test
    fun viewPackagesRetainReadableEngineMismatchWithoutChangingTheirManifest() {
        val manifest = base().put("engines", JSONObject().put("dsh", ">=0.3.0-rc.4 <0.4.0-0"))
            .put("dshGo", JSONObject().put("contributes", JSONObject().put("panels", org.json.JSONArray())))
        val before = manifest.toString()
        PluginPackageRules.validate(manifest)
        assertTrue(PluginPackageRules.compatibilityIssues(manifest).single().contains("0.3.0-rc.4"))
        assertEquals(before, manifest.toString())
    }

    @Test
    fun linuxArm64ChecksNpmAllowDenyAndBundlePlatforms() {
        PluginPackageRules.validate(base().put("os", org.json.JSONArray(listOf("!win32"))).put("cpu", org.json.JSONArray(listOf("arm64"))))
        for (manifest in listOf(
            base().put("os", org.json.JSONArray(listOf("win32"))),
            base().put("os", org.json.JSONArray(listOf("linux", "!linux"))),
            base().put("cpu", org.json.JSONArray(listOf("x64"))),
            base().put("dsh", JSONObject().put("bundle", JSONObject().put("platforms", org.json.JSONArray(listOf("wsl"))))),
        )) assertThrows(IOException::class.java) { PluginPackageRules.validate(manifest) }
        assertThrows(IOException::class.java) {
            PluginPackageRules.validate(base().put("dsh", JSONObject().put("bundle", JSONObject().put("platforms", org.json.JSONArray()))))
        }
    }

    private fun base() = JSONObject().put("name", "@maple/test-plugin").put("version", "1.2.3")
}
