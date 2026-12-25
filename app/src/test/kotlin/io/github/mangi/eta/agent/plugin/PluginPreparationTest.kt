package io.github.mangi.eta.agent.plugin

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginPreparationTest {
    @Test
    fun validatedFilesWaitForTheEnvironmentWithoutSerializingTheirDownload() = runBlocking {
        val unpacked = CompletableDeferred<Unit>()
        val installed = CompletableDeferred<Unit>()
        val result = async {
            preparePluginPackage({ installed.await() }) { preparing ->
                assertTrue(preparing())
                unpacked.complete(Unit)
                "validated"
            }
        }
        withTimeout(5_000) { unpacked.await() }
        assertFalse(result.isCompleted)
        installed.complete(Unit)
        assertEquals("validated", result.await())
    }

    @Test
    fun warmEnvironmentDoesNotMaskPackageProgress() = runBlocking {
        preparePluginPackage({}) { preparing -> assertFalse(preparing()) }
    }

    @Test
    fun aBadPackageStopsTheWaiterWithoutCancellingTheSharedInstall() = runBlocking {
        val shared = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val failure = runCatching {
            preparePluginPackage({
                try { shared.await() } finally { stopped.complete(Unit) }
            }) { throw IOException("invalid package") }
        }.exceptionOrNull()
        assertEquals("invalid package", failure?.message)
        assertTrue(stopped.isCompleted)
        assertTrue(shared.isActive)
        shared.complete(Unit)
        Unit
    }

    @Test
    fun aFailedEnvironmentCancelsDownloadAndKeepsTheOriginalReason() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val failure = runCatching {
            withTimeout(5_000) {
                preparePluginPackage({
                    started.await()
                    throw IOException("no space")
                }) {
                    started.complete(Unit)
                    try { awaitCancellation() } finally { stopped.complete(Unit) }
                }
            }
        }.exceptionOrNull()
        assertEquals("no space", failure?.message)
        assertTrue(stopped.isCompleted)
    }
}
