package io.github.mangi.eta.agent.virtualdisplay

import android.os.ParcelFileDescriptor
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Once handed off, the helper's lifetime depends on this local socket, not Wi-Fi or adbd. */
internal class LocalDisplayControlProcess(
    private val source: InputStream,
    private val sink: OutputStream,
    private val shutdown: () -> Unit = {},
) : Process() {
    constructor(endpoint: ParcelFileDescriptor) : this(
        ParcelFileDescriptor.AutoCloseInputStream(endpoint),
        ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(endpoint.fileDescriptor)),
        { android.system.Os.shutdown(endpoint.fileDescriptor, android.system.OsConstants.SHUT_RDWR) },
    )
    private val ended = CountDownLatch(1)
    private val input = object : InputStream() {
        override fun read(): Int = source.read().also { if (it < 0) ended.countDown() }
        override fun read(bytes: ByteArray, offset: Int, count: Int): Int =
            source.read(bytes, offset, count).also { if (it < 0) ended.countDown() }
        override fun close() = destroy()
    }
    override fun getInputStream(): InputStream = input
    override fun getOutputStream(): OutputStream = sink
    override fun getErrorStream(): InputStream = java.io.ByteArrayInputStream(ByteArray(0))
    override fun isAlive(): Boolean = ended.count > 0
    override fun destroy() {
        ended.countDown()
        runCatching(shutdown)
        runCatching { sink.close() }
        runCatching { source.close() }
    }
    override fun destroyForcibly(): Process { destroy(); return this }
    override fun waitFor(): Int { ended.await(); return 0 }
    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = ended.await(timeout, unit)
    override fun exitValue(): Int = if (isAlive()) throw IllegalThreadStateException() else 0
}
