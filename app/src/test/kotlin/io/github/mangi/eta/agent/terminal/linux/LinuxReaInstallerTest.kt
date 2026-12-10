package io.github.mangi.eta.agent.terminal.linux

import io.github.mangi.eta.agent.mcp.BuiltinReaMcp
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LinuxReaInstallerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun bundledRuntimeMatchesThePinnedArchive() {
        val archive = asset("rea-runtime-${LinuxReaInstaller.VERSION}.tar.xz")
        assertEquals(LinuxReaInstaller.RUNTIME_BYTES, archive.length())
        assertEquals(LinuxReaInstaller.RUNTIME_SHA256, LinuxReaInstaller.sha256(archive))
        assertTrue(asset("LICENSE").readText().contains("Copyright (c) 2026 morluto"))
    }

    @Test
    fun readyProbeRequiresExactMarkerAndBothRuntimeAndProvider() {
        val rootfs = temporaryFolder.newFolder("rootfs")
        val root = File(rootfs, BuiltinReaMcp.ROOT.removePrefix("/"))
        write(root, ".maple-rea-ready", LinuxReaInstaller.MARKER_CONTENT)
        assertFalse(linuxReaReady(rootfs))
        write(root, "runtime/scripts/rea.mjs", "runtime")
        assertFalse(linuxReaReady(rootfs))
        write(root, "providers/${LinuxReaInstaller.JADX_ARTIFACT.fileName}", "provider")
        assertTrue(linuxReaReady(rootfs))
        write(root, ".maple-rea-ready", "profile=0")
        assertFalse(linuxReaReady(rootfs))
    }

    @Test
    fun installationRequiresFullJdkAndUsesTheFixedProviderArtifact() {
        assertTrue(LinuxReaInstaller.javaInstallCommand(LinuxDistribution.ALPINE).contains("openjdk25-jdk"))
        assertTrue(LinuxReaInstaller.javaInstallCommand(LinuxDistribution.DEBIAN).contains("openjdk-25-jdk-headless"))
        assertTrue(LinuxReaInstaller.VERIFY_COMMAND.contains("jdk.compiler@"))
        assertTrue(LinuxReaInstaller.LAUNCHER.contains("/usr/bin/javac"))
        assertFalse(LinuxReaInstaller.LAUNCHER.contains("install.sh"))
        assertEquals("0.7.1", LinuxReaInstaller.JADX_ARTIFACT.version)
        assertEquals(42_619_858L, LinuxReaInstaller.JADX_ARTIFACT.sizeBytes)
        assertEquals("6e5eacf500b64292bfb73c49797c1958f6ee44646e43e868039ae7feb573ff75", LinuxReaInstaller.JADX_ARTIFACT.sha256)
    }

    @Test
    fun activationKeepsPreviousInstallationUntilVerificationAndRollbackRestoresIt() {
        val rootfs = temporaryFolder.newFolder("rootfs")
        File(rootfs, "usr/local/bin").mkdirs()
        requireSymlinkSupport(rootfs)
        val root = File(rootfs, BuiltinReaMcp.ROOT.removePrefix("/"))
        write(root, "bin/rea", "old-runtime")
        write(root, ".maple-rea-ready", "old-marker")
        val staging = temporaryFolder.newFolder("staging")
        write(staging, "bin/rea", "new-runtime")

        ReaRootlessInstallation.activate(rootfs, staging)

        assertEquals("new-runtime", File(root, "bin/rea").readText())
        assertFalse(File(root, ".maple-rea-ready").exists())
        assertEquals("old-marker", File(root.parentFile, "rea.previous/.maple-rea-ready").readText())
        ReaRootlessInstallation.rollback(rootfs)
        assertEquals("old-runtime", File(root, "bin/rea").readText())
        assertEquals("old-marker", File(root, ".maple-rea-ready").readText())
        assertFalse(File(root.parentFile, "rea.previous").exists())
    }

    @Test
    fun activationFailureRestoresOldDirectoryWithoutAReadyMarkerForNewRuntime() {
        val rootfs = temporaryFolder.newFolder("rootfs")
        val root = File(rootfs, BuiltinReaMcp.ROOT.removePrefix("/"))
        write(root, "bin/rea", "old-runtime")
        write(root, ".maple-rea-ready", "old-marker")
        val staging = temporaryFolder.newFolder("broken-staging")
        write(staging, "runtime/scripts/rea.mjs", "missing-launcher")

        assertTrue(runCatching { ReaRootlessInstallation.activate(rootfs, staging) }.isFailure)
        assertEquals("old-runtime", File(root, "bin/rea").readText())
        assertEquals("old-marker", File(root, ".maple-rea-ready").readText())
        assertFalse(File(root.parentFile, "rea.previous").exists())
    }

    private fun asset(name: String): File = sequenceOf(File("src/main/assets/rea", name), File("app/src/main/assets/rea", name))
        .first { it.isFile }

    private fun write(root: File, relative: String, content: String) {
        File(root, relative).apply { parentFile!!.mkdirs(); writeText(content) }
    }

    private fun requireSymlinkSupport(root: File) {
        val probe = File(root, "symlink-probe").toPath()
        val supported = runCatching { Files.createSymbolicLink(probe, File("target").toPath()); Files.delete(probe) }.isSuccess
        assumeTrue("Host needs symbolic-link support for the rootless activation check", supported)
    }
}
