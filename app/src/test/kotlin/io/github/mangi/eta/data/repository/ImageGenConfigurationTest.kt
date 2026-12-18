package io.github.mangi.eta.data.repository

import io.github.mangi.eta.data.model.ImageGenCredentials
import io.github.mangi.eta.data.model.ImageGenSettings
import io.github.mangi.eta.data.model.OpenAiImageConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class ImageGenConfigurationTest {
    private val oldSettings = ImageGenSettings(openAi = OpenAiImageConfig(baseUrl = "https://old.fixture/v1"))
    private val newSettings = ImageGenSettings(openAi = OpenAiImageConfig(baseUrl = "https://new.fixture/v1"))
    private val oldCredentials = ImageGenCredentials(openAiApiKey = "old-fixture-key")
    private val newCredentials = ImageGenCredentials(openAiApiKey = "new-fixture-key")

    @Test
    fun automaticSetupRechecksUserChoiceInsideTheSaveLockAndWritesNothingWhenItChanged() = runBlocking {
        var settings = oldSettings
        var credentials = oldCredentials
        val saved = ImageGenSettingsRepository.saveConfiguration(
            newSettings, newCredentials, readSettings = { error("must not read or overwrite") },
            readCredentials = { error("must not read or overwrite") },
            writeSettings = { settings = it }, writeCredentials = { credentials = it },
            canWrite = { false },
        )
        assertFalse(saved)
        assertEquals(oldSettings, settings)
        assertEquals(oldCredentials, credentials)
    }

    @Test
    fun readersWaitUntilBothConnectionPartsAreSaved() = runBlocking {
        var settings = oldSettings
        var credentials = oldCredentials
        val firstPartWritten = CompletableDeferred<Unit>()
        val finishWrite = CompletableDeferred<Unit>()
        val save = async(start = CoroutineStart.UNDISPATCHED) {
            ImageGenSettingsRepository.saveConfiguration(
                newSettings, newCredentials,
                readSettings = { settings }, readCredentials = { credentials },
                writeSettings = { settings = it },
                writeCredentials = {
                    credentials = it
                    if (it == newCredentials) {
                        firstPartWritten.complete(Unit)
                        finishWrite.await()
                    }
                },
            )
        }
        firstPartWritten.await()
        val read = async(start = CoroutineStart.UNDISPATCHED) {
            ImageGenSettingsRepository.withConfiguration { settings to credentials }
        }
        assertFalse(read.isCompleted)
        finishWrite.complete(Unit)
        save.await()

        assertEquals(newSettings to newCredentials, read.await())
    }

    @Test
    fun failedSettingsWriteRestoresBothPreviousConnectionParts() = runBlocking {
        var settings = oldSettings
        var credentials = oldCredentials
        val failure = IllegalStateException("fixture write failed")
        val result = runCatching {
            ImageGenSettingsRepository.saveConfiguration(
                newSettings, newCredentials,
                readSettings = { settings }, readCredentials = { credentials },
                writeSettings = {
                    settings = it
                    if (it == newSettings) throw failure
                },
                writeCredentials = { credentials = it },
            )
        }

        assertSame(failure, result.exceptionOrNull())
        assertEquals(oldSettings to oldCredentials, ImageGenSettingsRepository.withConfiguration { settings to credentials })
    }

    @Test
    fun cancellationRollsBackInANonCancelledContextBeforeUnlocking() = runBlocking {
        var settings = oldSettings
        var credentials = oldCredentials
        val firstPartWritten = CompletableDeferred<Unit>()
        val save = launch(start = CoroutineStart.UNDISPATCHED) {
            ImageGenSettingsRepository.saveConfiguration(
                newSettings, newCredentials,
                readSettings = { settings }, readCredentials = { credentials },
                writeSettings = { currentCoroutineContext().ensureActive(); settings = it },
                writeCredentials = {
                    currentCoroutineContext().ensureActive()
                    credentials = it
                    if (it == newCredentials) {
                        firstPartWritten.complete(Unit)
                        awaitCancellation()
                    }
                },
            )
        }
        firstPartWritten.await()
        save.cancelAndJoin()

        assertEquals(oldSettings to oldCredentials, ImageGenSettingsRepository.withConfiguration { settings to credentials })
    }

    @Test
    fun rollbackKeepsTheOriginalEncryptedSnapshotEvenWhenItIsNotReadable() = runBlocking {
        var settings = oldSettings
        var encrypted: String? = "fixture-undecodable-old-blob"
        val failure = IllegalStateException("fixture settings write failed")

        val result = runCatching {
            ImageGenSettingsRepository.saveConfiguration<String?>(
                newSettings, "fixture-new-blob",
                readSettings = { settings }, readCredentials = { encrypted },
                writeSettings = { if (it == newSettings) throw failure else settings = it },
                writeCredentials = { encrypted = it },
            )
        }

        assertSame(failure, result.exceptionOrNull())
        assertEquals(oldSettings, settings)
        assertEquals("fixture-undecodable-old-blob", encrypted)
    }
}
