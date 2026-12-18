package io.github.mangi.eta.agent.device.adb

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AdbMessageTest {
    @Test fun anExecPacketSurvivesEncodingAndReading() {
        val original = AdbMessage(AdbMessage.WRTE, 1, 7, "screen reply\n".toByteArray())
        val parsed = AdbMessage.read(DataInputStream(ByteArrayInputStream(original.encode())))!!
        assertEquals(AdbMessage.WRTE, parsed.command)
        assertEquals(1, parsed.arg0)
        assertEquals(7, parsed.arg1)
        assertArrayEquals(original.data, parsed.data)
    }

    @Test fun invalidMagicAndOversizedPayloadAreRejected() {
        val encoded = AdbMessage(AdbMessage.WRTE, 1, 7, byteArrayOf(1, 2, 3)).encode()
        val wrongMagic = encoded.clone().apply { this[20] = (this[20].toInt() xor 1).toByte() }
        assertThrows(IOException::class.java) { AdbMessage.read(DataInputStream(ByteArrayInputStream(wrongMagic))) }
        assertThrows(IOException::class.java) { AdbMessage.read(DataInputStream(ByteArrayInputStream(encoded)), 2) }
    }
}
