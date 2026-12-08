package io.github.mangi.eta.agent.terminal.linux

import io.github.mangi.eta.agent.terminal.linux.LinuxFileInspector.Kind
import io.github.mangi.eta.agent.terminal.linux.LinuxFileInspector.ToolGroup
import io.github.mangi.eta.agent.terminal.linux.LinuxFileInspector.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinuxFileInspectorTest {
    @Test
    fun zipMagicIsSplitByExtension() {
        assertEquals(Kind.APK, LinuxFileInspector.classify("/workspace/app.APK", "504b030414000800", "Zip archive data"))
        assertEquals(Kind.JAR, LinuxFileInspector.classify("/workspace/lib.jar", "504b030414000800", "Java archive data (JAR)"))
        assertEquals(Kind.ZIP, LinuxFileInspector.classify("/workspace/bundle.aab", "504b030414000800", "Zip archive data"))
        assertEquals(Kind.ZIP, LinuxFileInspector.classify("/workspace/empty.zip", "504b0506", ""))
        assertEquals(Kind.ZIP, LinuxFileInspector.classify("/workspace/no-extension", "504b0708", ""))
    }

    @Test
    fun otherMagicNumbersAreRecognised() {
        assertEquals(Kind.DEX, LinuxFileInspector.classify("/x/classes.dex", "6465780a30333500", "Dalvik dex file version 035"))
        assertEquals(Kind.ELF, LinuxFileInspector.classify("/x/libfoo.so", "7f454c4602010100", "ELF 64-bit LSB shared object"))
        assertEquals(Kind.BINARY_XML, LinuxFileInspector.classify("/x/AndroidManifest.xml", "0300080010270000", "data"))
        assertEquals(Kind.RESOURCE_TABLE, LinuxFileInspector.classify("/x/resources.arsc", "02000c0000100000", "data"))
        assertEquals(Kind.TEXT, LinuxFileInspector.classify("/x/notes", "efbbbf68656c6c6f", "UTF-8 Unicode (with BOM) text"))
        assertEquals(Kind.TEXT, LinuxFileInspector.classify("/x/empty", "", "empty"))
        assertEquals(Kind.OTHER, LinuxFileInspector.classify("/x/blob.bin", "0001020304050607", "data"))
    }

    @Test
    fun detectionOutputIsParsed() {
        val detection = LinuxFileInspector.parseDetection(
            "/workspace/app.apk",
            "size=123456\nmagic=504b030414000800\ndesc=Android package (APK), with zipflinger virtual entry\n",
        )!!
        assertEquals(Kind.APK, detection.kind)
        assertEquals(123_456L, detection.sizeBytes)
        assertEquals("Android package (APK), with zipflinger virtual entry", detection.description)
        assertEquals(
            listOf(View.ENTRIES, View.MANIFEST, View.RESOURCES, View.DEX_CLASSES, View.SIGNATURE, View.HEX),
            detection.views,
        )
        assertNull(LinuxFileInspector.parseDetection("/x", "magic=00\n"))
    }

    @Test
    fun everyKindOffersAtLeastTheHexView() {
        Kind.entries.forEach { kind -> assertTrue(View.HEX in LinuxFileInspector.viewsFor(kind)) }
    }

    @Test
    fun viewsMapToTheGroupsThatProvideTheirTools() {
        assertEquals(listOf(ToolGroup.NATIVE_TOOLS), LinuxFileInspector.toolGroupsFor(View.ELF, Kind.ELF))
        assertEquals(listOf(ToolGroup.ANDROID_BUILD), LinuxFileInspector.toolGroupsFor(View.XML_TREE, Kind.BINARY_XML))
        assertEquals(
            listOf(ToolGroup.ANDROID_BUILD, ToolGroup.APK_ANALYSIS),
            LinuxFileInspector.toolGroupsFor(View.MANIFEST, Kind.APK),
        )
        assertTrue(LinuxFileInspector.toolGroupsFor(View.ENTRIES, Kind.ZIP).isEmpty())
        assertTrue(LinuxFileInspector.toolGroupsFor(View.HEX, Kind.OTHER).isEmpty())
    }

    @Test
    fun infoZipListingIsParsedWithSpacesInNames() {
        val output = """
            Archive:  /workspace/app.apk
              Length      Date    Time    Name
            ---------  ---------- -----   ----
                 2840  1981-01-01 01:01   AndroidManifest.xml
                    0  1981-01-01 01:01   res/
               917412  1981-01-01 01:01   classes.dex
                  120  2024-05-06 10:20   assets/My Notes.txt
            ---------                     -------
               920372                     4 files
        """.trimIndent()

        val entries = LinuxFileInspector.parseUnzipListing(output)

        assertEquals(4, entries.size)
        assertEquals(LinuxFileInspector.ArchiveEntry("AndroidManifest.xml", 2_840, "1981-01-01 01:01"), entries[0])
        assertTrue(entries[1].isDirectory)
        assertEquals(917_412L, entries[2].sizeBytes)
        assertEquals("assets/My Notes.txt", entries[3].name)
    }

    @Test
    fun busyBoxListingAndTruncatedListingAreParsed() {
        val busybox = """
            Archive:  lib.jar
              Length      Date    Time    Name
            ---------  ---------- -----   ----
                   25  05-06-2024 10:20   META-INF/MANIFEST.MF
        """.trimIndent()
        // 输出被截断时没有表尾，已到达的行照常列出。
        assertEquals(listOf("META-INF/MANIFEST.MF"), LinuxFileInspector.parseUnzipListing(busybox).map { it.name })
        assertTrue(LinuxFileInspector.parseUnzipListing("unzip: cannot find zipfile directory").isEmpty())
    }

    @Test
    fun unzipPatternsMatchTheEntryLiterally() {
        assertEquals("res/drawable/icon.png", LinuxFileInspector.unzipLiteralPattern("res/drawable/icon.png"))
        assertEquals("a[[]1].txt", LinuxFileInspector.unzipLiteralPattern("a[1].txt"))
        assertEquals("[*]star[?].bin", LinuxFileInspector.unzipLiteralPattern("*star?.bin"))
        assertEquals("[-]rf/x-y", LinuxFileInspector.unzipLiteralPattern("-rf/x-y"))
    }

    @Test
    fun extractionGoesToAPerArchiveFolderInTheWorkspace() {
        assertEquals("/workspace/extracted/app.apk", LinuxFileInspector.extractDestination("/sdcard/Download/app.apk"))
        assertEquals("/workspace/extracted/my_app__1_.apk", LinuxFileInspector.extractDestination("/root/my app (1).apk"))
        assertEquals("/workspace/extracted/archive", LinuxFileInspector.extractDestination("/root/..."))
    }

    @Test
    fun pathsAreNormalisedLexically() {
        assertEquals("/workspace/a/c", LinuxFileInspector.normalizePath(" /workspace/./a/b/../c/ "))
        assertEquals("/", LinuxFileInspector.normalizePath("/"))
        assertNull(LinuxFileInspector.normalizePath("relative/path"))
        assertNull(LinuxFileInspector.normalizePath("/.."))
        assertNull(LinuxFileInspector.normalizePath("/workspace/a\nb"))
        assertNull(LinuxFileInspector.normalizePath("/workspace/a\u0000b"))
    }

    @Test
    fun scriptsQuoteThePathAndGuardTheFile() {
        val script = LinuxFileInspector.viewScript(View.HEX, Kind.OTHER, "/workspace/it's here.bin")
        assertTrue(script.contains("'/workspace/it'\\''s here.bin'"))
        assertTrue(script.startsWith("if [ ! -f "))
        val extract = LinuxFileInspector.extractScript(
            archive = "/workspace/app.apk",
            entry = "res/a[1].xml",
            destination = "/workspace/extracted/app.apk",
            target = "/workspace/extracted/app.apk/res/a[1].xml",
        )
        assertTrue(extract.contains("unzip -o -q '/workspace/app.apk' 'res/a[[]1].xml' -d '/workspace/extracted/app.apk'"))
    }
}
