package io.github.mangi.eta.data.theme

import java.io.ByteArrayInputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThemeContainerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val config = """{"meta_name":"Night","isBackgroundEnabled":true}"""
    private val background = ByteArray(70_000) { (it * 31).toByte() }

    @Test
    fun finasuContainerRoundTrip() {
        val plain = ThemeTestPackages.zip(listOf("theme.json" to config.toByteArray(), "background.jpg" to background))
        val packageBytes = ThemeTestPackages.fpt(plain)
        val directory = temporaryFolder.newFolder("fpt")

        val extracted = ThemeContainer.extract(ByteArrayInputStream(packageBytes), directory)

        assertEquals(ThemePackageFormat.FINASU, extracted.format)
        assertEquals(config, extracted.config)
        assertEquals(setOf("background.jpg"), extracted.files.keys)
        assertArrayEquals(background, extracted.files.getValue("background.jpg").readBytes())
    }

    @Test
    fun sukisuContainerRoundTrip() {
        val plain = ThemeTestPackages.zip(
            listOf(
                "theme.json" to """{"version":6}""".toByteArray(),
                "background" to background,
                "dynamic_wallpaper" to ThemeTestPackages.MP4_BYTES,
            ),
        )
        val packageBytes = ThemeTestPackages.sukisu(plain)
        val directory = temporaryFolder.newFolder("suki")

        val extracted = ThemeContainer.extract(ByteArrayInputStream(packageBytes), directory)

        assertEquals(ThemePackageFormat.SUKISU, extracted.format)
        assertEquals("""{"version":6}""", extracted.config)
        assertEquals(setOf("background", "dynamic_wallpaper"), extracted.files.keys)
        assertArrayEquals(background, extracted.files.getValue("background").readBytes())
    }

    @Test
    fun tamperedSukisuPackageFailsAuthentication() {
        val plain = ThemeTestPackages.zip(listOf("theme.json" to "{}".toByteArray(), "background" to background))
        val packageBytes = ThemeTestPackages.sukisu(plain)
        packageBytes[packageBytes.size / 2] = (packageBytes[packageBytes.size / 2].toInt() xor 0x01).toByte()

        val failure = expectFailure { ThemeContainer.extract(ByteArrayInputStream(packageBytes), temporaryFolder.newFolder()) }

        assertEquals(ThemeFailureReason.PACKAGE_INVALID, failure.reason)
    }

    @Test
    fun truncatedFinasuPackageIsRejected() {
        val plain = ThemeTestPackages.zip(listOf("theme.json" to config.toByteArray(), "background.jpg" to background))
        val packageBytes = ThemeTestPackages.fpt(plain)
        val truncated = packageBytes.copyOf(packageBytes.size - 7)

        val failure = runCatching {
            ThemeContainer.extract(ByteArrayInputStream(truncated), temporaryFolder.newFolder())
        }.exceptionOrNull()

        assertTrue("expected a failure, got $failure", failure != null)
        assertEquals(ThemeFailureReason.PACKAGE_INVALID, failure!!.toPackageFailure().reason)
    }

    @Test
    fun missingThemeJsonIsRejected() {
        val plain = ThemeTestPackages.zip(listOf("background.jpg" to background))

        val failure = expectFailure {
            ThemeContainer.extract(ByteArrayInputStream(ThemeTestPackages.fpt(plain)), temporaryFolder.newFolder())
        }

        assertEquals(ThemeFailureReason.PACKAGE_INVALID, failure.reason)
    }

    @Test
    fun unsafeEntryNamesAreRejected() {
        listOf("../evil", "a/b.png", "a\\b.png", "nul\u0000.png", "..", ".", "").forEach { name ->
            assertFalse(name, ThemeContainer.isSafeEntryName(name))
        }
        listOf("background.jpg", "background", "nav_icon_Home.png", "background_music_1.mp3", "a..b").forEach { name ->
            assertTrue(name, ThemeContainer.isSafeEntryName(name))
        }

        val plain = ThemeTestPackages.zip(listOf("theme.json" to "{}".toByteArray(), "../evil.png" to background))
        val directory = temporaryFolder.newFolder("unsafe")
        val failure = expectFailure { ThemeContainer.extract(ByteArrayInputStream(ThemeTestPackages.fpt(plain)), directory) }

        assertEquals(ThemeFailureReason.PACKAGE_INVALID, failure.reason)
        assertFalse(directory.parentFile!!.resolve("evil.png").exists())
    }

    @Test
    fun streamingGcmMatchesPlatformImplementation() {
        val random = SecureRandom()
        for (size in listOf(0, 1, 15, 16, 17, 31, 32, 33, 1000, 65_535, 65_536, 65_537, 200_003)) {
            val plain = ByteArray(size).also(random::nextBytes)
            val iv = ByteArray(12).also(random::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, ThemeContainer.sukisuKey, GCMParameterSpec(128, iv))
            val encrypted = cipher.doFinal(plain)

            val decrypted = GcmDecryptingInputStream(ByteArrayInputStream(encrypted), ThemeContainer.sukisuKey, iv)
                .readAllBytes()

            assertArrayEquals("size $size", plain, decrypted)
        }
    }

    @Test
    fun streamingGcmRejectsWrongTag() {
        val iv = ByteArray(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, ThemeContainer.sukisuKey, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(ByteArray(100) { it.toByte() })
        encrypted[encrypted.size - 1] = (encrypted.last().toInt() xor 0x80).toByte()

        val failure = expectFailure {
            GcmDecryptingInputStream(ByteArrayInputStream(encrypted), ThemeContainer.sukisuKey, iv).readAllBytes()
        }

        assertEquals(ThemeFailureReason.PACKAGE_INVALID, failure.reason)
    }

    @Test
    fun sniffDetectsFormatByBytes() {
        assertEquals(ThemePackageFormat.SUKISU, ThemeContainer.sniff("SKTH....".toByteArray()))
        assertEquals(ThemePackageFormat.FINASU, ThemeContainer.sniff(byteArrayOf(1, 2, 3, 4)))
    }

    private fun expectFailure(block: () -> Unit): ThemeStoreException {
        try {
            block()
        } catch (error: ThemeStoreException) {
            return error
        }
        fail("expected ThemeStoreException")
        throw AssertionError()
    }
}
