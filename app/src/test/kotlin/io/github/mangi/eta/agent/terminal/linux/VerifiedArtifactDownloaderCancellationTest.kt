package io.github.mangi.eta.agent.terminal.linux

import io.github.mangi.eta.core.AgentLogger
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VerifiedArtifactDownloaderCancellationTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun cancellationBeforeResponseHeadersClosesTheCallWithoutTryingAnotherSource() {
        assertCancellation(partialBody = false)
    }

    @Test
    fun cancellationDuringBodyReadClosesTheCallAndRemovesThePartialArtifact() {
        assertCancellation(partialBody = true)
    }

    private fun assertCancellation(partialBody: Boolean) = runBlocking {
        val executor = Executors.newSingleThreadExecutor()
        val accepted = AtomicReference<Socket>()
        val requestReceived = CountDownLatch(1)
        val bodyReadStarted = CountDownLatch(1)
        val requested = CopyOnWriteArrayList<String>()
        ServerSocket(0).use { server ->
            val disconnected = executor.submit<Boolean> {
                server.accept().use { socket ->
                    accepted.set(socket)
                    socket.soTimeout = 5_000
                    val input = socket.getInputStream().bufferedReader()
                    while (!input.readLine().isNullOrEmpty()) { /* Consume request headers. */ }
                    if (partialBody) {
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Length: 3\r\nConnection: close\r\n\r\na".toByteArray())
                            flush()
                        }
                    }
                    requestReceived.countDown()
                    input.read() == -1
                }
            }
            val client = OkHttpClient.Builder()
                .readTimeout(30, TimeUnit.SECONDS)
                .eventListener(object : EventListener() {
                    override fun callStart(call: Call) {
                        requested += call.request().url.encodedPath
                    }

                    override fun responseBodyStart(call: Call) {
                        bodyReadStarted.countDown()
                    }
                })
                .build()
            val url = "http://127.0.0.1:${server.localPort}"
            val artifact = VerifiedArtifact(
                id = "fixture",
                version = "1",
                fileName = "fixture.bin",
                url = "$url/first",
                sha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                sizeBytes = 3,
                fallbackUrls = listOf("$url/fallback"),
            )
            val target = File(temporaryFolder.root, artifact.fileName)
            val job = launch(Dispatchers.IO) {
                VerifiedArtifactDownloader(client, NoopLogger, retryDelayMillis = 0)
                    .fetch(artifact, target, InstallLogSink.None)
                fail("A cancelled artifact download must not complete normally")
            }
            try {
                assertTrue(requestReceived.await(3, TimeUnit.SECONDS))
                if (partialBody) assertTrue(bodyReadStarted.await(3, TimeUnit.SECONDS))
                withTimeout(2_000) { job.cancelAndJoin() }

                assertTrue(disconnected.get(2, TimeUnit.SECONDS))
                assertEquals(listOf("/first"), requested.toList())
                assertFalse(target.exists())
            } finally {
                job.cancel()
                accepted.get()?.close()
                disconnected.cancel(true)
                executor.shutdownNow()
                client.connectionPool.evictAll()
                client.dispatcher.executorService.shutdownNow()
            }
        }
    }

    private object NoopLogger : AgentLogger {
        override fun debug(message: () -> String) = Unit
        override fun info(message: String) = Unit
        override fun warn(message: String) = Unit
        override fun error(message: String, throwable: Throwable?) = Unit
    }
}
