package io.github.mangi.eta.agent.device.adb

import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real loopback ADB framing, without starting an Android helper or using device permissions. */
class AdbStreamProcessTest {
    @Test fun helperOutputAndCommandsShareTheSameBidirectionalExecStream() = withServer(
        server = { socket ->
            val input = DataInputStream(socket.getInputStream())
            val output = socket.getOutputStream()
            val open = AdbMessage.read(input)!!
            assertEquals(AdbMessage.OPEN, open.command)
            assertEquals("exec:helper\u0000", open.data.toString(Charsets.UTF_8))
            output.write(AdbMessage(AdbMessage.OKAY, 55, open.arg0).encode())
            output.write(AdbMessage(AdbMessage.WRTE, 55, open.arg0, "READY:".toByteArray()).encode())
            assertEquals(AdbMessage.OKAY, AdbMessage.read(input)!!.command)
            output.write(AdbMessage(AdbMessage.WRTE, 55, open.arg0, "7\n".toByteArray()).encode())
            assertEquals(AdbMessage.OKAY, AdbMessage.read(input)!!.command)
            val request = AdbMessage.read(input)!!
            assertEquals(AdbMessage.WRTE, request.command)
            assertEquals("{\"display_id\":7}\n", request.data.toString(Charsets.UTF_8))
            output.write(AdbMessage(AdbMessage.OKAY, 55, open.arg0).encode())
            assertEquals(AdbMessage.CLSE, AdbMessage.read(input)!!.command)
        },
        client = { connection ->
            val process = AdbStreamProcess(connection.exec("helper"))
            assertEquals("READY:7", process.getInputStream().bufferedReader().readLine())
            process.getOutputStream().write("{\"display_id\":7}\n".toByteArray())
            process.destroy()
            assertTrue(process.waitFor(1, TimeUnit.SECONDS))
            assertFalse(process.isAlive())
        },
    )

    @Test fun aLostAdbConnectionClosesTheHelperPipe() = withServer(
        server = { socket ->
            val open = AdbMessage.read(DataInputStream(socket.getInputStream()))!!
            socket.getOutputStream().write(AdbMessage(AdbMessage.OKAY, 55, open.arg0).encode())
        },
        client = { connection ->
            val process = AdbStreamProcess(connection.exec("helper"))
            assertEquals(-1, process.getInputStream().read())
            assertFalse(process.isAlive())
        },
    )

    private fun withServer(server: (Socket) -> Unit, client: (AdbConnection) -> Unit) {
        ServerSocket(0, 1, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))).use { listener ->
            listener.soTimeout = 3_000
            val result = CompletableFuture<Unit>()
            thread(isDaemon = true, name = "fixture-adbd") {
                try {
                    listener.accept().use { socket ->
                        socket.soTimeout = 3_000
                        assertEquals(AdbMessage.CNXN, AdbMessage.read(DataInputStream(socket.getInputStream()))!!.command)
                        socket.getOutputStream().write(AdbMessage(AdbMessage.CNXN, AdbMessage.VERSION, AdbMessage.MAX_PAYLOAD, "device::\u0000".toByteArray()).encode())
                        server(socket)
                    }
                    result.complete(Unit)
                } catch (error: Throwable) { result.completeExceptionally(error) }
            }
            val tls = AdbTls(AdbIdentity.generate("fixture"), KeyingMaterialExporter { _, _, _ -> error("Plain test handshake") })
            AdbConnection.open("127.0.0.1", listener.localPort, tls, timeoutMs = 3_000).use(client)
            result.get(4, TimeUnit.SECONDS)
        }
    }
}
