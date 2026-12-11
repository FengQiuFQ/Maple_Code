package io.github.mangi.eta.data.sync

import java.io.ByteArrayOutputStream
import java.util.zip.DeflaterOutputStream
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SyncCompressionTest {
    @Test
    fun compressesRepetitiveUtf8WithoutChangingBytes() {
        val plain = "同步内容 abc\n".repeat(10_000).toByteArray()
        val encoded = SyncCompression.encode(plain)
        assertTrue(encoded.size < plain.size / 20)
        assertArrayEquals(plain, SyncCompression.decode(encoded))
    }

    @Test
    fun keepsIncompressiblePayloadsWithoutAddingAnEnvelope() {
        val plain = Random(1).nextBytes(256)
        assertSame(plain, SyncCompression.encode(plain))
    }

    @Test
    fun acceptsLegacyPlainJson() {
        val plain = """{"updatedAt":50,"deleted":false,"payload":"legacy"}""".toByteArray()
        assertSame(plain, SyncCompression.decode(plain))
    }

    @Test
    fun rejectsTruncationAndTrailingData() {
        val encoded = SyncCompression.encode(ByteArray(10_000) { 65 })
        listOf(encoded.copyOf(encoded.size - 1), encoded + byteArrayOf(0)).forEach { broken ->
            expectFailure { SyncCompression.decode(broken) }
        }
    }

    @Test
    fun enforcesDecodedSizeBeforeAndAfterCompression() {
        val oversized = ByteArray(SyncCompression.MAX_PLAIN_BYTES + 1)
        expectFailure { SyncCompression.encode(oversized) }
        val output = ByteArrayOutputStream()
        output.write(byteArrayOf(0x4d, 0x53, 0x59, 0x4e, 0x43, 0x02))
        DeflaterOutputStream(output).use { it.write(oversized) }
        expectFailure { SyncCompression.decode(output.toByteArray()) }
    }

    private fun expectFailure(block: () -> Unit) {
        try {
            block()
            fail("expected invalid compressed record")
        } catch (_: IllegalArgumentException) {
        }
    }
}
