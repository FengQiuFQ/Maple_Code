package io.github.mangi.eta.agent.device.privileged

import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import io.github.mangi.eta.agent.runtime.AgentRunController
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivilegedProcessCancellationTest {
    @Test
    fun cancelledRunDestroysTheAlreadyCreatedProcess() {
        val controller = AgentRunController().apply { cancel() }
        val process = FakeProcess(Mode.RUNNING)

        val failure = runCatching {
            BoundedProcessReader.run(process, 60_000L, 1_024, controller)
        }.exceptionOrNull()

        assertTrue(failure is AgentRunCancelledException)
        assertFalse(process.isAlive)
        assertTrue(process.destroyCalls.get() > 0)
        assertTrue(process.stdoutClosed)
        assertTrue(process.stderrClosed)
    }

    @Test
    fun cancellationEndsTheProcessWaitAndClosesBlockedReaders() {
        val controller = AgentRunController()
        val process = FakeProcess(Mode.RUNNING)
        val finished = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val worker = thread(name = "privileged-reader-cancellation-test", isDaemon = true) {
            try {
                BoundedProcessReader.run(process, 60_000L, 1_024, controller)
            } catch (error: Throwable) {
                failure.set(error)
            } finally {
                finished.countDown()
            }
        }

        try {
            assertTrue(process.waitStarted.await(1, TimeUnit.SECONDS))
            assertTrue(process.stdoutReadStarted.await(1, TimeUnit.SECONDS))
            assertTrue(process.stderrReadStarted.await(1, TimeUnit.SECONDS))

            controller.cancel()

            assertTrue(finished.await(2, TimeUnit.SECONDS))
            assertTrue(failure.get() is AgentRunCancelledException)
            assertFalse(process.isAlive)
            assertTrue(process.stdoutClosed)
            assertTrue(process.stderrClosed)
        } finally {
            controller.cancel()
            process.dispose()
            worker.join(1_000L)
        }
        assertFalse(worker.isAlive)
    }

    @Test
    fun completedCommandRemovesItsRunCancellationBinding() {
        val controller = AgentRunController()
        val process = FakeProcess(Mode.COMPLETE)

        val result = BoundedProcessReader.run(process, 60_000L, 1_024, controller)
        val destroysAfterCompletion = process.destroyCalls.get()
        controller.cancel()

        assertTrue(result.ok)
        assertEquals("done", result.stdout)
        assertEquals(destroysAfterCompletion, process.destroyCalls.get())
    }

    @Test
    fun timeoutDestroysTheProcessAndClosesBlockedReaders() {
        val process = FakeProcess(Mode.TIMEOUT)

        val result = BoundedProcessReader.run(process, 60_000L, 1_024, AgentRunController())

        assertTrue(result.timedOut)
        assertFalse(result.ok)
        assertNull(result.exitCode)
        assertFalse(process.isAlive)
        assertEquals(60_000L, process.requestedTimeoutMs)
        assertTrue(process.stdoutClosed)
        assertTrue(process.stderrClosed)
    }

    private enum class Mode { RUNNING, COMPLETE, TIMEOUT }

    private class FakeProcess(private val mode: Mode) : Process() {
        private val exited = CountDownLatch(if (mode == Mode.COMPLETE) 0 else 1)
        private val output = ByteArrayOutputStream()
        private val blockedStdout = CloseableBlockingInput()
        private val blockedStderr = CloseableBlockingInput()
        private val stdout: InputStream = if (mode == Mode.COMPLETE) ByteArrayInputStream("done".toByteArray()) else blockedStdout
        private val stderr: InputStream = if (mode == Mode.COMPLETE) ByteArrayInputStream(byteArrayOf()) else blockedStderr
        val waitStarted = CountDownLatch(1)
        val destroyCalls = AtomicInteger()
        val stdoutReadStarted: CountDownLatch get() = blockedStdout.readStarted
        val stderrReadStarted: CountDownLatch get() = blockedStderr.readStarted
        val stdoutClosed: Boolean get() = blockedStdout.closed.count == 0L
        val stderrClosed: Boolean get() = blockedStderr.closed.count == 0L

        @Volatile
        var requestedTimeoutMs: Long = -1L
            private set

        override fun getOutputStream(): OutputStream = output
        override fun getInputStream(): InputStream = stdout
        override fun getErrorStream(): InputStream = stderr

        override fun waitFor(): Int {
            exited.await()
            return 0
        }

        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
            requestedTimeoutMs = unit.toMillis(timeout)
            waitStarted.countDown()
            return when (mode) {
                Mode.COMPLETE -> true
                Mode.TIMEOUT -> false
                Mode.RUNNING -> exited.await(timeout, unit)
            }
        }

        override fun exitValue(): Int {
            if (isAlive) throw IllegalThreadStateException("process is running")
            return 0
        }

        override fun isAlive(): Boolean = exited.count > 0L

        override fun destroy() {
            destroyCalls.incrementAndGet()
            exited.countDown()
        }

        override fun destroyForcibly(): Process {
            destroy()
            return this
        }

        fun dispose() {
            destroy()
            stdout.close()
            stderr.close()
            output.close()
        }
    }

    private class CloseableBlockingInput : InputStream() {
        val readStarted = CountDownLatch(1)
        val closed = CountDownLatch(1)

        override fun read(): Int {
            readStarted.countDown()
            closed.await()
            return -1
        }

        override fun close() {
            closed.countDown()
        }
    }
}
