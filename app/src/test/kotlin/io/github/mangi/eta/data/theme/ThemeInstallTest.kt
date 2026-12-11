package io.github.mangi.eta.data.theme

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThemeInstallTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun finisherDropsUndecodableMediaAndExtractsPoster() {
        val install = temporaryFolder.newFolder("install")
        val assets = File(install, "assets").apply { mkdirs() }
        ThemeTestPackages.write(assets, "background_home.png", ThemeTestPackages.PNG_BYTES)
        ThemeTestPackages.write(assets, "background_kernel.png", "not an image".toByteArray())
        ThemeTestPackages.write(assets, "video_background.mp4", ThemeTestPackages.MP4_BYTES)
        val draft = ThemeManifest(
            id = "",
            format = ThemePackageFormat.FINASU,
            name = "Demo",
            shared = ThemeVariant(
                video = "video_background.mp4",
                pages = mapOf(ThemePageSlot.HOME to "background_home.png", ThemePageSlot.TERMINAL to "background_kernel.png"),
            ),
            font = "font.ttf",
        )
        val media = FakeThemeMedia(dominant = 0xFFAA3344.toInt())

        val manifest = ThemeManifestFinisher.finish(draft, assets, install, media)

        assertEquals(mapOf(ThemePageSlot.HOME to "background_home.png"), manifest.shared.pages)
        assertEquals("video_background.mp4", manifest.shared.video)
        assertEquals(ThemeManifestFinisher.VIDEO_POSTER, manifest.shared.videoPoster)
        assertTrue(File(assets, ThemeManifestFinisher.VIDEO_POSTER).isFile)
        assertNull(manifest.font)
        assertEquals(0xFFAA3344.toInt(), manifest.seedColor)
        assertEquals(ThemeManifestFinisher.PREVIEW_THUMBNAIL, manifest.preview)
        assertEquals(listOf("background_home.png"), media.thumbnails)
        assertEquals(
            setOf(ThemePart.COLORS, ThemePart.DARK_MODE, ThemePart.WALLPAPER, ThemePart.PAGE_WALLPAPERS, ThemePart.VIDEO),
            manifest.parts,
        )
    }

    @Test
    fun finisherKeepsPlayableMusicAsPartAndListsBrokenMusicAsExtra() {
        val install = temporaryFolder.newFolder("install-music")
        val assets = File(install, "assets").apply { mkdirs() }
        ThemeTestPackages.write(assets, "background_music_1.mp3", byteArrayOf(0x49, 0x44, 0x33, 0x04))
        val draft = ThemeManifest(
            id = "",
            format = ThemePackageFormat.FINASU,
            name = "Music",
            music = ThemeMusicSpec(file = "background_music_1.mp3"),
        )

        val kept = ThemeManifestFinisher.finish(draft, assets, install, FakeThemeMedia())
        assertEquals("background_music_1.mp3", kept.music?.file)
        assertTrue(ThemePart.MUSIC in kept.parts)
        assertFalse(ThemeExtra.MUSIC in kept.extras)

        val missing = ThemeManifestFinisher.finish(
            draft.copy(music = ThemeMusicSpec(file = "background_music_9.mp3")),
            assets,
            install,
            FakeThemeMedia(),
        )
        assertNull(missing.music)
        assertFalse(ThemePart.MUSIC in missing.parts)
        assertTrue(ThemeExtra.MUSIC in missing.extras)
    }

    @Test
    fun olderFinasuInstallsGainMusicFromSavedConfig() {
        val directory = temporaryFolder.newFolder("old-install")
        val assets = File(directory, ThemeInstaller.ASSETS).apply { mkdirs() }
        ThemeTestPackages.write(assets, "background_music_7.mp3", byteArrayOf(0x49, 0x44, 0x33, 0x04))
        File(directory, ThemeInstaller.ORIGINAL_CONFIG)
            .writeText("""{"isMusicEnabled":true,"musicFilename":"background_music_7.mp3","musicVolume":0.3}""")
        val old = ThemeManifest(
            id = "old-install",
            format = ThemePackageFormat.FINASU,
            name = "Old",
            parts = setOf(ThemePart.COLORS),
            extras = setOf(ThemeExtra.MUSIC, ThemeExtra.NAV_ICONS),
        )

        val upgraded = ThemeManifestUpgrade.upgrade(old, directory)

        assertEquals(ThemeMusicSpec(file = "background_music_7.mp3", volume = 0.3f), upgraded.music)
        assertEquals(setOf(ThemePart.COLORS, ThemePart.MUSIC), upgraded.parts)
        assertEquals(setOf(ThemeExtra.NAV_ICONS), upgraded.extras)
        // 已经认识音乐、不是 FinaSU、或没有音乐的清单原样返回。
        assertEquals(upgraded, ThemeManifestUpgrade.upgrade(upgraded, directory))
        val suki = old.copy(format = ThemePackageFormat.SUKISU)
        assertEquals(suki, ThemeManifestUpgrade.upgrade(suki, directory))
    }

    @Test
    fun finisherAddsExtensionsToSukisuEntriesAndPrefersStorePreview() {
        val install = temporaryFolder.newFolder("install-suki")
        val assets = File(install, "assets").apply { mkdirs() }
        ThemeTestPackages.write(assets, "background_light", ThemeTestPackages.PNG_BYTES)
        ThemeTestPackages.write(assets, "dynamic_wallpaper", ThemeTestPackages.MP4_BYTES)
        val storePreview = ThemeTestPackages.write(temporaryFolder.newFolder("cache"), "abc", ThemeTestPackages.PNG_BYTES)
        val draft = ThemeManifest(
            id = "",
            format = ThemePackageFormat.SUKISU,
            name = "",
            shared = ThemeVariant(video = "dynamic_wallpaper"),
            light = ThemeVariant(wallpaper = "background_light"),
            dark = ThemeVariant(wallpaper = "background_dark"),
        )

        val manifest = ThemeManifestFinisher.finish(draft, assets, install, FakeThemeMedia(), storePreview)

        assertEquals("background_light.png", manifest.light?.wallpaper)
        assertTrue(File(assets, "background_light.png").isFile)
        assertNull(manifest.dark?.wallpaper)
        assertEquals("dynamic_wallpaper.mp4", manifest.shared.video)
        assertEquals("preview.png", manifest.preview)
        assertTrue(File(install, "preview.png").isFile)
        assertTrue(ThemePart.VIDEO in manifest.parts)
        assertFalse(ThemePart.FONT in manifest.parts)
    }

    @Test
    fun installerStagesAndMovesIntoPlace() {
        val root = temporaryFolder.newFolder("themes")
        val config = """{"isBackgroundEnabled":true,"meta_name":"Night Sky","meta_author":"Yuki","useSystemDynamicColor":false}"""
        val packageFile = ThemeTestPackages.write(
            temporaryFolder.root,
            "night.fpt",
            ThemeTestPackages.fpt(
                ThemeTestPackages.zip(listOf("theme.json" to config.toByteArray(), "background.jpg" to ThemeTestPackages.PNG_BYTES)),
            ),
        )
        val installer = ThemeInstaller(root, FakeThemeMedia(), clock = { 1234L })

        val installed = installer.install(packageFile, ThemeInstallRequest(id = "local-0123456789abcdef"))

        assertEquals("local-0123456789abcdef", installed.id)
        assertEquals("Night Sky", installed.manifest.name)
        assertEquals("Yuki", installed.manifest.author)
        assertEquals(1234L, installed.manifest.installedAt)
        assertEquals("background.jpg", installed.manifest.shared.wallpaper)
        assertEquals(File(root, "installed/local-0123456789abcdef"), installed.directory)
        assertTrue(File(installed.directory, "manifest.json").isFile)
        assertTrue(File(installed.directory, "theme.json").isFile)
        assertTrue(installed.previewFile?.isFile == true)
        assertTrue(File(root, "staging").listFiles().isNullOrEmpty())

        val reloaded = installer.loadAll()
        assertEquals(listOf(installed.manifest), reloaded.map { it.manifest })

        installer.delete(installed.id)
        assertTrue(installer.loadAll().isEmpty())
    }

    @Test
    fun installerCleansStagingOnInvalidPackage() {
        val root = temporaryFolder.newFolder("themes-bad")
        val packageFile = ThemeTestPackages.write(temporaryFolder.root, "bad.sukisu", "SKTH".toByteArray() + ByteArray(40))
        val installer = ThemeInstaller(root, FakeThemeMedia())

        val failure = runCatching { installer.install(packageFile, ThemeInstallRequest(id = "bad")) }.exceptionOrNull()

        assertTrue(failure is ThemeStoreException)
        assertEquals(ThemeFailureReason.PACKAGE_INVALID, (failure as ThemeStoreException).reason)
        assertTrue(File(root, "staging").listFiles().isNullOrEmpty())
        assertFalse(File(root, "installed/bad").exists())
    }

    @Test
    fun seedColorPrefersSaturatedHue() {
        val red = 0xFFD02020.toInt()
        val grey = 0xFF808080.toInt()
        val pixels = IntArray(400) { if (it < 120) red else grey }

        val seed = ThemeSeedColor.dominant(pixels)

        assertEquals(red, seed)
        assertNull(ThemeSeedColor.dominant(IntArray(100) { grey }))
    }
}
