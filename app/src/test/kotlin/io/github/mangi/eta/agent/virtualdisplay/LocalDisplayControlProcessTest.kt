package io.github.mangi.eta.agent.virtualdisplay

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalDisplayControlProcessTest {
    @Test fun aReceivedLocalChannelWorksWithoutAnyAdbConnection() {
        val sink = ByteArrayOutputStream()
        val process = LocalDisplayControlProcess(ByteArrayInputStream("READY:7\n".toByteArray()), sink)
        assertTrue(process.isAlive())
        assertEquals("READY:7", process.getInputStream().bufferedReader().readLine())
        process.getOutputStream().write("release\n".toByteArray())
        assertEquals("release\n", sink.toString(Charsets.UTF_8.name()))
        assertEquals(-1, process.getInputStream().read())
        assertTrue(process.waitFor(1, TimeUnit.SECONDS))
        assertFalse(process.isAlive())
    }

    @Test fun stoppingTheScreenClosesBothDirectionsOfItsOwnChannel() {
        var sourceClosed = false
        var sinkClosed = false
        val source = object : ByteArrayInputStream(byteArrayOf(1)) {
            override fun close() { sourceClosed = true; super.close() }
        }
        val sink = object : ByteArrayOutputStream() {
            override fun close() { sinkClosed = true; super.close() }
        }
        val process = LocalDisplayControlProcess(source, sink)
        process.destroy()
        process.destroy()
        assertTrue(sourceClosed)
        assertTrue(sinkClosed)
        assertFalse(process.isAlive())
    }
}
