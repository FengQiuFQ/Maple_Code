package io.github.mangi.eta.data.sync

import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SyncCryptoAndMergeTest {
    // 测试用小参数，避免单元测试占用 64 MiB 内存。
    private fun keyCheck(pass: String) = SyncCrypto.createKeyCheck(pass.toCharArray(), iterations = 1, memoryKb = 1024)

    @Test
    fun encryptionRoundTripAndUnlock() {
        val (key, check) = keyCheck("correct horse")
        val blob = SyncCrypto.encrypt(key, "hello".toByteArray(), SyncCrypto.itemAad("memory", "m1"))
        assertArrayEquals("hello".toByteArray(), SyncCrypto.decrypt(key, blob, "memory/m1"))

        val unlocked = SyncCrypto.unlock("correct horse".toCharArray(), check)
        assertArrayEquals("hello".toByteArray(), SyncCrypto.decrypt(unlocked, blob, "memory/m1"))
    }

    @Test
    fun keyCheckUsesTheServersPaddedBase64WireFormat() {
        val (_, check) = keyCheck("correct horse")
        assertEquals(0, check.length % 4)
        val bytes = Base64.getDecoder().decode(check)
        assertEquals(check, Base64.getEncoder().encodeToString(bytes))
        val document = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
        assertEquals("argon2id", document.getValue("kdf").jsonPrimitive.content)
        assertEquals("1", document.getValue("v").jsonPrimitive.content)
    }

    @Test
    fun legacyJsonKeyChecksStillUnlock() {
        val (key, wrapped) = keyCheck("legacy passphrase")
        val legacy = Base64.getDecoder().decode(wrapped).decodeToString()
        val unlocked = SyncCrypto.unlock("legacy passphrase".toCharArray(), legacy)
        val encrypted = SyncCrypto.encrypt(key, "retained".toByteArray(), "memory/global")
        assertArrayEquals("retained".toByteArray(), SyncCrypto.decrypt(unlocked, encrypted, "memory/global"))
    }

    @Test
    fun invalidKeyCheckAndExcessiveKdfParametersFailBeforeDerivation() {
        val (_, wrapped) = keyCheck("passphrase")
        val legacy = Base64.getDecoder().decode(wrapped).decodeToString()
        val excessive = legacy.replace("\"m\":1024", "\"m\":2147483647")
        listOf("invalid base64", excessive).forEach { invalid ->
            try {
                SyncCrypto.unlock("passphrase".toCharArray(), invalid)
                fail("expected invalid key check")
            } catch (_: SyncKeyCheckException) {
            }
        }
    }

    @Test
    fun wrongPassphraseAndMovedCiphertextFail() {
        val (key, check) = keyCheck("one")
        try {
            SyncCrypto.unlock("two".toCharArray(), check)
            fail("expected wrong passphrase")
        } catch (_: SyncPassphraseException) {
        }
        val blob = SyncCrypto.encrypt(key, "x".toByteArray(), "provider/a")
        try {
            SyncCrypto.decrypt(key, blob, "provider/b")
            fail("aad mismatch must fail")
        } catch (_: Exception) {
        }
    }

    @Test
    fun mergeNewerWinsAndTieGoesToRemote() {
        val local = SyncRecord("memory", "m", updatedAt = 200, payload = "local")
        val remote = SyncRecord("memory", "m", updatedAt = 100, payload = "remote")
        assertEquals(SyncMergeDecision.PushLocal(local), SyncMerge.decide(local, remote))
        assertEquals(SyncMergeDecision.ApplyRemote(remote), SyncMerge.decide(local.copy(updatedAt = 50), remote))
        assertEquals(SyncMergeDecision.ApplyRemote(remote), SyncMerge.decide(local.copy(updatedAt = 100), remote))
        assertEquals(SyncMergeDecision.InSync, SyncMerge.decide(local, remote.copy(payload = "local")))
    }

    @Test
    fun tombstonesParticipateAndMissingSidesResolve() {
        val tombstone = SyncRecord("provider", "p", updatedAt = 300, deleted = true)
        val live = SyncRecord("provider", "p", updatedAt = 200, payload = "{}")
        assertEquals(SyncMergeDecision.PushLocal(tombstone), SyncMerge.decide(tombstone, live))
        assertEquals(SyncMergeDecision.ApplyRemote(tombstone), SyncMerge.decide(live, tombstone))
        assertEquals(SyncMergeDecision.PushLocal(live), SyncMerge.decide(live, null))
        assertEquals(SyncMergeDecision.ApplyRemote(live), SyncMerge.decide(null, live))
        assertTrue(SyncMerge.decide(null, null) is SyncMergeDecision.InSync)
    }
}
