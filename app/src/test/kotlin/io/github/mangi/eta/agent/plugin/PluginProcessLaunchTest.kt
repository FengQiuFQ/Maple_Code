package io.github.mangi.eta.agent.plugin

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginProcessLaunchTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun guestPathsRemainInsideTheSelectedRootfs() {
        val root = temporary.newFolder("rootfs")
        assertEquals("/root/.maple-plugins/packages/sample", PluginProcessLaunch.guestPath(root, File(root, "root/.maple-plugins/packages/sample")))
        assertTrue(runCatching { PluginProcessLaunch.guestPath(root, File(root, "../outside")) }.isFailure)
        assertTrue(runCatching { PluginProcessLaunch.guestPath(root, root) }.isFailure)
    }

    @Test
    fun runtimeGrantsOnlyPackageHostAndPrivateTemporaryAndWorkspacePaths() {
        val command = PluginProcessLaunch.hostCommand("/host", "/packages/sample", "/private-tmp", "/packages/workspaces-sample")
        assertTrue(command.contains("node --permission"))
        assertTrue(command.contains("if node --allow-net --version >/dev/null 2>&1; then set -- --allow-net; else set --; fi"))
        assertTrue(command.contains("exec node --permission \"$@\" --allow-fs-read="))
        assertTrue(command.contains("--allow-fs-read='/host'"))
        assertTrue(command.contains("--allow-fs-write='/packages/sample'"))
        assertTrue(command.contains("--allow-fs-write='/private-tmp'"))
        assertTrue(command.contains("--allow-fs-write='/packages/workspaces-sample'"))
        assertTrue(command.endsWith("'/host/host.mjs' '/packages/sample' '/packages/workspaces-sample'"))
        assertFalse(command.contains("--allow-fs-write='/packages'"))
        assertFalse(command.contains("--allow-child-process"))
        assertFalse(command.contains("--allow-worker"))
        assertFalse(command.contains("--allow-addons"))
        assertFalse(command.contains("--experimental-loader"))
    }

    @Test
    fun privateWorkspacesAreSiblingsAndSurviveRestartAndPackageReplacement() {
        val old = temporary.newFolder("old")
        val legacy = File(old, ".maple-data/host-workspaces").apply { mkdirs() }
        File(legacy, "rules.md").writeText("original")
        val work = PluginProcessLaunch.prepareWorkspaces(old)
        assertEquals(old.parentFile, work.parentFile)
        assertFalse(legacy.exists())
        assertEquals(work, PluginProcessLaunch.prepareWorkspaces(old))
        val next = temporary.newFolder("next")
        copyPluginData(work, PluginProcessLaunch.workspaces(next))
        deletePluginDirectory(work)
        assertEquals("original", File(PluginProcessLaunch.prepareWorkspaces(next), "rules.md").readText())
        val fresh = PluginProcessLaunch.prepareWorkspaces(temporary.newFolder("fresh"))
        assertTrue(fresh.listFiles()!!.isEmpty())
    }

    @Test
    fun prootUsesOrdinaryIdentityAndNoWorkspaceOrPublicStorageMounts() {
        val root = temporary.newFolder("rootfs")
        val native = temporary.newFolder("native")
        val temp = temporary.newFolder("private")
        val payload = PluginProcessLaunch.payload(root, native, temp, "/tmp/plugin", "/package/.maple-data", "exec node host.mjs")
        assertTrue(payload.contains("'-i' '1000:1000'"))
        assertTrue(payload.contains("'/usr/bin/env' '-i'"))
        assertTrue(payload.contains("'HOME=/package/.maple-data'"))
        assertTrue(payload.contains("'--kill-on-exit'"))
        assertFalse(payload.contains("--root-id"))
        assertFalse(payload.contains("/workspace"))
        assertFalse(payload.contains("/storage/emulated"))
        assertFalse(payload.contains("su -c"))
    }
}
