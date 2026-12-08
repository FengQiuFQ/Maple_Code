package io.github.mangi.eta.data.account

import java.security.KeyPairGenerator
import java.security.spec.MGF1ParameterSpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MaplePasswordSealTest {
    @Test
    fun sealedPasswordOpensOnlyWithServerKeyAndBoundKeyId() {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
        val pem = "-----BEGIN PUBLIC KEY-----\n" +
            Base64.getMimeEncoder().encodeToString(keyPair.public.encoded) + "\n-----END PUBLIC KEY-----\n"
        val sealed = MaplePasswordSeal.seal("pässwörd-123", MapleLoginKey("kid-7", pem))

        val parts = sealed.split('.')
        assertEquals(4, parts.size)
        assertEquals("v2", parts[0])
        val decoder = Base64.getDecoder()
        val aesKey = Cipher.getInstance("RSA/ECB/OAEPPadding").run {
            init(
                Cipher.DECRYPT_MODE,
                keyPair.private,
                OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified("password-v2".toByteArray())),
            )
            doFinal(decoder.decode(parts[1]))
        }
        assertEquals(32, aesKey.size)
        val iv = decoder.decode(parts[2])
        assertEquals(12, iv.size)
        val plain = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(aesKey, "AES"), GCMParameterSpec(128, iv))
            updateAAD("password-v2:kid-7".toByteArray())
            doFinal(decoder.decode(parts[3]))
        }
        assertEquals("pässwörd-123", plain.toString(Charsets.UTF_8))
    }

    @Test
    fun everySealUsesFreshKeyMaterial() {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
        val pem = Base64.getEncoder().encodeToString(keyPair.public.encoded)
        val key = MapleLoginKey("kid", pem)

        assertNotEquals(MaplePasswordSeal.seal("same", key), MaplePasswordSeal.seal("same", key))
    }
}
