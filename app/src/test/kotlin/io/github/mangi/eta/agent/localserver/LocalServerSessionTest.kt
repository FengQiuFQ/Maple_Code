package io.github.mangi.eta.agent.localserver

import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalServerSessionTest {
    @Test
    fun stoppingCancelsARequestWaitingForModelHeadersAndClosesItsClient() {
        val executor = Executors.newFixedThreadPool(2)
        val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
        val session = LocalServerSession("old-token")
        SocketPair().use { local ->
            ServerSocket(0).use { model ->
                val requestReceived = CountDownLatch(1)
                val connection = requireNotNull(session.accept(local.accepted))
                val remoteClosed = executor.submit<Boolean> {
                    model.accept().use { socket ->
                        socket.soTimeout = 3_000
                        val input = socket.getInputStream().bufferedReader()
                        while (!input.readLine().isNullOrEmpty()) { /* Read model request headers. */ }
                        requestReceived.countDown()
                        input.read() == -1
                    }
                }
                val call = http.newCall(Request.Builder().url("http://127.0.0.1:${model.localPort}/model").build())
                val binding = connection.controller.register(call::cancel)
                val cancelled = executor.submit<Boolean> {
                    try {
                        call.execute().use { false }
                    } catch (_: IOException) {
                        call.isCanceled()
                    }
                }
                try {
                    assertTrue(requestReceived.await(3, TimeUnit.SECONDS))
                    session.stop()

                    assertTrue(connection.controller.isCancelled)
                    assertTrue(cancelled.get(3, TimeUnit.SECONDS))
                    assertTrue(remoteClosed.get(3, TimeUnit.SECONDS))
                    assertEquals(-1, local.peer.getInputStream().read())
                } finally {
                    binding.close()
                    session.stop()
                    call.cancel()
                    remoteClosed.cancel(true)
                    cancelled.cancel(true)
                    executor.shutdownNow()
                    http.connectionPool.evictAll()
                    http.dispatcher.executorService.shutdownNow()
                }
            }
        }
    }

    @Test
    fun stoppingClosesAcceptedConnectionsBeforeTheirHandlersStart() {
        val session = LocalServerSession("token")
        val pairs = List(6) { SocketPair() }
        try {
            val connections = pairs.map { requireNotNull(session.accept(it.accepted)) }
            session.stop()
            connections.forEach { assertTrue(it.controller.isCancelled) }
            pairs.forEach { assertEquals(-1, it.peer.getInputStream().read()) }
        } finally {
            session.stop()
            pairs.forEach(SocketPair::close)
        }
    }

    @Test
    fun aConnectionAcceptedAfterStopIsClosedWithoutStartingAHandler() {
        val session = LocalServerSession("token")
        session.stop()
        SocketPair().use { pair ->
            assertNull(session.accept(pair.accepted))
            assertEquals(-1, pair.peer.getInputStream().read())
        }
    }

    @Test
    fun anOldHandlerCannotCloseOrAuthenticateAReplacementSession() {
        val oldSession = LocalServerSession("old-token")
        val newSession = LocalServerSession("new-token")
        SocketPair().use { oldPair ->
            SocketPair().use { newPair ->
                val oldConnection = requireNotNull(oldSession.accept(oldPair.accepted))
                val newConnection = requireNotNull(newSession.accept(newPair.accepted))
                try {
                    oldSession.stop()
                    oldSession.finish(oldConnection)

                    assertFalse(newConnection.controller.isCancelled)
                    assertFalse(newConnection.socket.isClosed)
                    assertTrue(newSession.tokenMatches("new-token"))
                    assertFalse(newSession.tokenMatches("old-token"))
                    assertFalse(oldSession.tokenMatches("new-token"))
                } finally {
                    oldSession.stop()
                    newSession.stop()
                }
            }
        }
    }

    private class SocketPair : AutoCloseable {
        val peer: Socket
        val accepted: Socket

        init {
            ServerSocket(0).use { listener ->
                peer = Socket("127.0.0.1", listener.localPort).apply { soTimeout = 3_000 }
                accepted = listener.accept()
            }
        }

        override fun close() {
            peer.close()
            accepted.close()
        }
    }
}
