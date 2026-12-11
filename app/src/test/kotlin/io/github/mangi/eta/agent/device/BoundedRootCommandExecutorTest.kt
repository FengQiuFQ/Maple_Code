package io.github.mangi.eta.agent.device

import io.github.mangi.eta.core.AgentLogger
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundedRootCommandExecutorTest {
    @Test
    fun defaultCommandsKeepTheirThirtySecondLimit() {
        val process = WaitingProcess(timeoutImmediately = true)
        BoundedRootCommandExecutor(NoOpLogger, rootAvailable = { true }, startProcess = { process }).use { executor ->
            val result = executor.execute("id", timeoutMillis = 60_000L)
            assertEquals(30_000L, process.requestedTimeoutMillis)
            assertTrue(result.timedOut)
        }
    }

    @Test
    fun androidShellCanUseItsFullSixtySecondLimit() {
        val process = WaitingProcess(timeoutImmediately = true)
        BoundedRootCommandExecutor(
            NoOpLogger,
            rootAvailable = { true },
            maxTimeoutMillis = 60_000L,
            startProcess = { process },
        ).use { executor ->
            val result = executor.execute("id", timeoutMillis = 60_000L)
            assertEquals(60_000L, process.requestedTimeoutMillis)
            assertTrue(result.timedOut)
        }
    }

    @Test
    fun closingAnActiveExecutorStopsTheCommandWithoutRevokingRoot() {
        val process = WaitingProcess(timeoutImmediately = false)
        val worker = Executors.newSingleThreadExecutor()
        val executor = BoundedRootCommandExecutor(NoOpLogger, rootAvailable = { true }, startProcess = { process })
        try {
            val result = worker.submit<BoundedRootCommandExecutor.Result> { executor.execute("sleep 60", 60_000L) }
            assertTrue(process.waiting.await(5, TimeUnit.SECONDS))

            executor.close()

            assertEquals("ROOT_EXECUTOR_CLOSED", result.get(5, TimeUnit.SECONDS).errorCode)
            assertTrue(process.destroyed)
        } finally {
            executor.close()
            worker.shutdownNow()
        }
    }

    private class WaitingProcess(private val timeoutImmediately: Boolean) : Process() {
        val waiting = CountDownLatch(1)
        private val exited = CountDownLatch(1)
        private val stdout = ByteArrayInputStream(byteArrayOf())
        private val stderr = ByteArrayInputStream(byteArrayOf())
        private val stdin = ByteArrayOutputStream()
        @Volatile var requestedTimeoutMillis = 0L
        @Volatile var destroyed = false

        override fun getOutputStream() = stdin
        override fun getInputStream() = stdout
        override fun getErrorStream() = stderr
        override fun waitFor(): Int {
            exited.await()
            return 143
        }
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
            if (requestedTimeoutMillis == 0L) requestedTimeoutMillis = unit.toMillis(timeout)
            waiting.countDown()
            return !timeoutImmediately && exited.await(timeout, unit)
        }
        override fun exitValue(): Int {
            check(destroyed)
            return 143
        }
        override fun isAlive(): Boolean = !destroyed
        override fun destroy() {
            destroyed = true
            exited.countDown()
        }
        override fun destroyForcibly(): Process {
            destroy()
            return this
        }
    }

    private object NoOpLogger : AgentLogger {
        override fun debug(message: () -> String) = Unit
        override fun info(message: String) = Unit
        override fun warn(message: String) = Unit
        override fun error(message: String, throwable: Throwable?) = Unit
    }
}
