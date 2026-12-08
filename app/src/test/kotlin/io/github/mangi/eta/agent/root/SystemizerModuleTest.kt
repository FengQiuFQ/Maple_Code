package io.github.mangi.eta.agent.root

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemizerModuleTest {
    @Test
    fun moduleAndEntryNamesAreDerivedFromThePackage() {
        assertEquals("maple_systemizer_dev_mapleai_code", SystemizerModule.moduleId("dev.mapleai.code"))
        assertEquals("system/priv-app/dev_mapleai_code/dev_mapleai_code.apk", SystemizerModule.apkEntry("dev.mapleai.code"))
        assertEquals(
            "system/etc/permissions/privapp-permissions-com_google_android_googlequicksearchbox.xml",
            SystemizerModule.permissionsEntry("com.google.android.googlequicksearchbox"),
        )
        assertEquals("system/priv-app/a_b/split_config.arm64_v8a.apk", SystemizerModule.splitEntry("a.b", "split_config.arm64_v8a.apk"))
        assertEquals("system/priv-app/a_b/lib/arm64/libx.so", SystemizerModule.nativeLibraryEntry("a.b", "arm64", "libx.so"))
        assertEquals("system/priv-app/a_b/lib/_/file", SystemizerModule.nativeLibraryEntry("a.b", "/", ".."))
    }

    @Test
    fun modulePropIsSingleLinePerKeyAndKeepsVersion() {
        val prop = SystemizerModule.moduleProp("a.b", "Label\nwith=newline", "1.2\n3", 0)
        val lines = prop.trimEnd().lines()
        assertEquals("id=maple_systemizer_a_b", lines[0])
        assertTrue(lines[1].startsWith("name=Label with=newline"))
        assertEquals("version=1.2 3", lines[2])
        assertEquals("versionCode=1", lines[3])
        assertEquals(6, lines.size)
        assertTrue(SystemizerModule.moduleProp("a.b", " ", null, 42).contains("name=a.b"))
        assertTrue(SystemizerModule.moduleProp("a.b", "x", null, 42).contains("version=42\n"))
    }

    @Test
    fun privappXmlListsSortedDistinctEscapedPermissions() {
        val xml = SystemizerModule.privappPermissionsXml(
            "a.b",
            listOf("android.permission.WRITE_SECURE_SETTINGS", "android.permission.CAPTURE_AUDIO_HOTWORD", "android.permission.CAPTURE_AUDIO_HOTWORD", "x\"<y>"),
        )
        assertTrue(xml.contains("<privapp-permissions package=\"a.b\">"))
        val hotword = xml.indexOf("CAPTURE_AUDIO_HOTWORD")
        val secure = xml.indexOf("WRITE_SECURE_SETTINGS")
        assertTrue(hotword in 0 until secure)
        assertEquals(1, Regex("CAPTURE_AUDIO_HOTWORD").findAll(xml).count())
        assertTrue(xml.contains("x&quot;&lt;y&gt;"))
    }

    @Test
    fun installCommandMatchesTheManager() {
        val magisk = RootManagerInfo(RootManagerKind.MAGISK, "/debug_ramdisk/magisk", "27.0", null)
        assertEquals("'/debug_ramdisk/magisk' --install-module '/data/x.zip'", magisk.installCommand("/data/x.zip"))
        val ksu = RootManagerInfo(RootManagerKind.KERNELSU, "/data/adb/ksud", "1.0", "meta_overlayfs")
        assertEquals("'/data/adb/ksud' module install '/data/it'\\''s.zip'", ksu.installCommand("/data/it's.zip"))
        assertFalse(ksu.needsMetamodule)
        assertTrue(ksu.copy(metamodule = null).needsMetamodule)
        assertFalse(magisk.needsMetamodule)
    }

    @Test
    fun probeParsingPrefersMagiskAndReadsModuleFlags() {
        val probe = SystemizerModule.parseProbe(
            """
            bin.magisk=/debug_ramdisk/magisk
            ver.magisk=27.0:MAGISK:R
            bin.ksud=/data/adb/ksud
            overlay=1
            module.installed=1
            """.trimIndent(),
        )
        assertEquals(RootManagerKind.MAGISK, probe.manager?.kind)
        assertEquals("27.0:MAGISK:R", probe.manager?.version)
        assertNull(probe.manager?.metamodule)
        assertEquals(SystemizerModuleState.INSTALLED, probe.moduleState)
    }

    @Test
    fun kernelSuWithAndWithoutMetamoduleIsReportedAsFound() {
        val without = SystemizerModule.parseProbe("bin.ksud=/data/adb/ksud\nver.ksud=ksud 1.0.5\n")
        assertEquals(RootManagerKind.KERNELSU, without.manager?.kind)
        assertTrue(without.manager!!.needsMetamodule)
        assertFalse(without.manager!!.kernelOverlay)

        val with = SystemizerModule.parseProbe("bin.ksud=/data/adb/ksud\nmetamodule=meta-overlayfs\noverlay=1\n")
        assertEquals("meta-overlayfs", with.manager?.metamodule)
        assertTrue(with.manager!!.kernelOverlay)
        assertFalse(with.manager!!.needsMetamodule)
    }

    @Test
    fun probeWithoutAbsoluteBinaryHasNoManagerAndStatePriorityHolds() {
        assertNull(SystemizerModule.parseProbe("bin.magisk=magisk\nnoise\n=x\n").manager)
        assertEquals(SystemizerModuleState.NONE, SystemizerModule.parseProbe("").moduleState)
        assertEquals(
            SystemizerModuleState.PENDING_REMOVAL,
            SystemizerModule.parseProbe("module.installed=1\nmodule.remove=1\nmodule.update=1").moduleState,
        )
        assertEquals(SystemizerModuleState.PENDING_INSTALL, SystemizerModule.parseProbe("module.update=1").moduleState)
        assertEquals(SystemizerModuleState.PENDING_INSTALL, SystemizerModule.parseProbe("module.installed=1\nmodule.pending=1").moduleState)
        assertEquals(SystemizerModuleState.DISABLED, SystemizerModule.parseProbe("module.installed=1\nmodule.disabled=1").moduleState)
    }

    @Test
    fun pollOutputSeparatesExitCodeFromLog() {
        val running = SystemizerModule.parsePoll("RUNNING\n- Copying files\n")
        assertFalse(running.finished)
        assertNull(running.exitCode)
        assertEquals("- Copying files", running.log)

        val done = SystemizerModule.parsePoll("EXIT=1\n- Extracting\n! Unzip error\n")
        assertTrue(done.finished)
        assertEquals(1, done.exitCode)
        assertEquals("! Unzip error", SystemizerModule.lastMeaningfulLine(done.log))

        val garbled = SystemizerModule.parsePoll("EXIT=\n")
        assertTrue(garbled.finished)
        assertNull(garbled.exitCode)
    }

    @Test
    fun scriptsQuoteEveryPathAndWriteExitCodeAtomically() {
        val id = SystemizerModule.moduleId("a.b")
        val body = SystemizerModule.installScriptBody(id, "'/bin/magisk' --install-module '/x.zip'")
        assertTrue(body.contains("> '${SystemizerModule.ROOT_WORK_DIR}/$id.log' 2>&1"))
        assertTrue(body.contains("mv -f '${SystemizerModule.ROOT_WORK_DIR}/$id.exit.tmp' '${SystemizerModule.ROOT_WORK_DIR}/$id.exit'"))
        assertTrue(SystemizerModule.startInstallScript(id).endsWith("echo started"))
        assertTrue(SystemizerModule.removeScript(id).contains("touch '/data/adb/modules/$id'/remove"))
        assertEquals("'it'\\''s'", SystemizerModule.quote("it's"))
        assertNull(SystemizerModule.lastMeaningfulLine("  \n\n"))
    }
}
