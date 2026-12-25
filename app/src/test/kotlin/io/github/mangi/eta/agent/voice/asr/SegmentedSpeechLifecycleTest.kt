package io.github.mangi.eta.agent.voice.asr

import android.app.Application
import android.os.Looper
import io.github.mangi.eta.agent.voice.audio.SpeechAudioCapture
import io.github.mangi.eta.agent.voice.audio.SpeechAudioLease
import io.github.mangi.eta.agent.voice.ui.EtaSpeechPhase
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.model.AsrProvider
import io.github.mangi.eta.data.model.SpeechCredentials
import io.github.mangi.eta.data.model.SpeechSettings
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SegmentedSpeechLifecycleTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val captures = mutableListOf<FakeCapture>()
    private val requests = mutableListOf<FileRequest>()
    private val segments = mutableListOf<String>()
    private val results = mutableListOf<String>()
    private val callbackLoopers = mutableListOf<Looper?>()
    private var captureStarts = 0
    private var captureEnds = 0
    private val settings = SpeechSettings(asr = AsrProvider.DEEPSEEK, autoSendSilenceMs = 0)
    private val credentials = SpeechCredentials(deepseekAsr = "fixture-key", qwenAsr = "fixture-key")
    private lateinit var controller: SpeechInputController

    @Before fun setup() {
        val context = RuntimeEnvironment.getApplication()
        AppStrings.init(context)
        controller = SpeechInputController(
            context = context,
            scope = scope,
            beforeCapture = { captureStarts++ },
            afterCapture = { captureEnds++ },
            createRecorder = { FakeCapture().also(captures::add) },
            recognizeStream = { _, _, _, _, _, _, _ -> error("Segment mode must use its own stream") },
            recognizeSegmentStream = { _, _, frames, ready, preview, segment ->
                val capture = captures.last()
                capture.streamStarts++
                capture.streamPreview = preview
                capture.streamSegment = segment
                ready()
                try {
                    for (frame in frames) {
                        if (capture.dropConnection) {
                            capture.dropConnection = false
                            throw IOException("connection reset")
                        }
                        capture.streamedBytes += frame.size
                    }
                    capture.finalOnClose?.let(segment)
                } catch (error: CancellationException) {
                    capture.streamCanceled = true
                    throw error
                }
            },
            recognizeFile = { _, _, _, wav, progress ->
                val request = FileRequest(wav, progress).also(requests::add)
                try {
                    request.result.await()
                } catch (error: CancellationException) {
                    request.canceled = true
                    throw error
                }
            },
            onResult = results::add,
        )
    }

    @After fun close() {
        controller.cancel()
        scope.cancel()
        idle()
        AppStrings.resetForTest()
    }

    @Test fun deepSeekOverlapsUploadsButDeliversOnlyCompleteSegmentsInOrder() {
        val capture = start()
        assertTrue(capture.shortFrames)
        capture.emit(240, 2_000)
        capture.emit(600, 0)
        idle()
        assertEquals(1, requests.size)
        assertFalse(capture.finished)
        assertEquals(EtaSpeechPhase.LISTENING, controller.state.value.phase)
        assertTrue(segments.isEmpty())

        capture.emit(300, 3_000)
        capture.emit(600, 0)
        idle()
        assertEquals(2, requests.size)
        assertEquals(1, captures.size)
        requests[1].result.complete("打开网络")
        idle()
        assertTrue(segments.isEmpty())
        assertFalse(capture.finished)
        assertEquals(EtaSpeechPhase.LISTENING, controller.state.value.phase)
        requests[0].result.complete("打开设置")
        idle()
        assertEquals(listOf("打开设置", "打开网络"), segments)
        assertTrue(callbackLoopers.all { it == Looper.getMainLooper() })
        assertTrue(results.isEmpty())

        controller.finish()
        idle()
        assertFalse(controller.state.value.active)
        assertTrue(capture.canceled)
        assertEquals(1, captureStarts)
        assertEquals(1, captureEnds)
    }

    @Test fun finishDrainsLastVoicedSegmentExactlyOnce() {
        val capture = start()
        capture.emit(300, 2_000)
        idle()
        assertTrue(requests.isEmpty())
        controller.finish()
        controller.finish()
        idle()
        assertTrue(capture.finished)
        assertEquals(1, captureEnds)
        val request = requests.single()
        assertEquals("RIFF", request.wav.copyOfRange(0, 4).toString(Charsets.US_ASCII))
        assertEquals(44 + 300 * 32, request.wav.size)
        request.result.complete("返回桌面")
        idle()
        assertEquals(listOf("返回桌面"), segments)
        assertFalse(controller.state.value.active)
        assertEquals(1, captureEnds)
    }

    @Test fun finishAlsoDrainsQueuedSegmentsBehindAnInFlightRequest() {
        val capture = start()
        capture.emit(240, 2_000)
        capture.emit(600, 0)
        capture.emit(300, 3_000)
        idle()
        controller.finish()
        idle()
        assertEquals(2, requests.size)
        requests[0].result.complete("第一句")
        idle()
        assertEquals(2, requests.size)
        assertEquals(listOf("第一句"), segments)
        requests[1].result.complete("最后一句")
        idle()
        assertEquals(listOf("第一句", "最后一句"), segments)
        assertFalse(controller.state.value.active)
    }

    @Test fun longSilenceAndShortNoiseKeepListeningForTheNextQuietCommand() {
        val capture = start()
        capture.emit(60, 2_000)
        capture.emit(75_000, 0)
        idle()
        assertFalse(capture.finished)
        assertTrue(requests.isEmpty())
        assertTrue(SpeechAudioLease.active.value)
        capture.emit(120, 160)
        capture.emit(360, 0)
        idle()
        requests.single().result.complete("返回")
        idle()
        assertEquals(listOf("返回"), segments)
        assertEquals("", controller.state.value.preview)
        assertTrue(controller.state.value.active)
    }

    @Test fun cancelDropsPendingAudioAndIgnoresOldProgressAndTranscript() {
        val oldCapture = start()
        oldCapture.emit(240, 2_000)
        oldCapture.emit(600, 0)
        oldCapture.emit(300, 3_000)
        oldCapture.emit(600, 0)
        idle()
        val oldRequest = requests.first()
        controller.cancel()
        idle()
        assertTrue(oldRequest.canceled)
        assertTrue(oldCapture.canceled)

        val current = start()
        oldRequest.progress("stale-progress")
        oldRequest.result.complete("旧指令")
        idle()
        assertNotEquals("stale-progress", controller.state.value.progress)
        assertTrue(segments.isEmpty())
        assertEquals(2, requests.size)
        assertTrue(requests.all { it.canceled })
        current.emit(240, 2_000)
        controller.finish()
        idle()
        requests.last().result.complete("新指令")
        idle()
        assertEquals(listOf("新指令"), segments)
    }

    @Test fun oneFailedClipDoesNotDiscardTheNextCommand() {
        val capture = start()
        capture.emit(240, 2_000)
        capture.emit(600, 0)
        capture.emit(240, 3_000)
        capture.emit(600, 0)
        idle()
        requests.first().result.completeExceptionally(IOException("fixture-failure"))
        idle()
        assertTrue(controller.state.value.active)
        assertFalse(capture.canceled)
        assertEquals(2, requests.size)
        requests[1].result.complete("下一句")
        idle()
        assertEquals(listOf("下一句"), segments)
        assertTrue(SpeechAudioLease.active.value)
        assertEquals(0, captureEnds)
    }

    @Test fun holdToTalkStillWaitsForReleaseAndUsesItsOrdinaryResultCallback() {
        val capture = start(holdToTalk = true)
        assertFalse(capture.shortFrames)
        capture.emit(240, 2_000)
        capture.emit(1_000, 0)
        idle()
        assertTrue(requests.isEmpty())
        controller.finish()
        idle()
        requests.single().result.complete("按住说完")
        idle()
        assertTrue(segments.isEmpty())
        assertEquals(listOf("按住说完"), results)
    }

    @Test fun streamingFinalsContinueOnTheSameCaptureAndFinalCloseDrainsItsTail() {
        val capture = start(settings.copy(asr = AsrProvider.QWEN_REALTIME))
        capture.streamPreview("未确定的草稿")
        idle()
        assertTrue(segments.isEmpty())
        capture.streamSegment("打开设置")
        idle()
        assertEquals(listOf("打开设置"), segments)
        assertEquals("", controller.state.value.preview)
        assertFalse(capture.finished)
        assertEquals(EtaSpeechPhase.LISTENING, controller.state.value.phase)
        capture.streamSegment("打开网络")
        idle()
        assertEquals(listOf("打开设置", "打开网络"), segments)
        assertEquals(1, captures.size)
        capture.finalOnClose = "最后一句"
        controller.finish()
        idle()
        assertEquals(listOf("打开设置", "打开网络", "最后一句"), segments)
        assertFalse(controller.state.value.active)
        assertEquals(1, captureEnds)
    }

    @Test fun canceledStreamingCallbacksCannotReachTheNextGeneration() {
        val old = start(settings.copy(asr = AsrProvider.QWEN_REALTIME))
        controller.cancel()
        idle()
        val current = start(settings.copy(asr = AsrProvider.QWEN_REALTIME))
        old.streamPreview("旧草稿")
        old.streamSegment("旧指令")
        current.streamPreview("新草稿")
        idle()
        assertTrue(old.streamCanceled)
        assertEquals("新草稿", controller.state.value.preview)
        assertTrue(segments.isEmpty())
        current.streamSegment("新指令")
        idle()
        assertEquals(listOf("新指令"), segments)
    }

    @Test fun streamReconnectPreservesMicAndIgnoresOldSocketCallbacks() {
        val capture = start(settings.copy(asr = AsrProvider.QWEN_REALTIME))
        val old = capture.streamSegment
        capture.dropConnection = true
        capture.emit(40, 0)
        idle()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(250))
        assertEquals(2, capture.streamStarts)
        assertEquals(1, captureStarts)
        assertFalse(capture.finished)
        old("旧句")
        capture.streamSegment("新句")
        idle()
        assertEquals(listOf("新句"), segments)
    }

    private fun start(config: SpeechSettings = settings, holdToTalk: Boolean = false): FakeCapture {
        controller.start(config, credentials, holdToTalk, onSegment = {
            callbackLoopers += Looper.myLooper()
            segments += it
        })
        idle()
        return captures.last()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private class FileRequest(val wav: ByteArray, val progress: (String) -> Unit) {
        val result = CompletableDeferred<String>()
        var canceled = false
    }

    private class FakeCapture : SpeechAudioCapture {
        override val frames = Channel<ByteArray>(Channel.UNLIMITED)
        private val stopped = CompletableDeferred<Unit>()
        var finished = false
        var canceled = false
        var streamedBytes = 0
        var dropConnection = false
        var streamStarts = 0
        var shortFrames = false
        var streamCanceled = false
        var streamPreview: (String) -> Unit = {}
        var streamSegment: (String) -> Unit = {}
        var finalOnClose: String? = null

        override fun enableShortFrames() { shortFrames = true }

        override suspend fun record(onReady: () -> Unit, onLevel: (Float) -> Unit) {
            try {
                onReady()
                stopped.await()
            } finally {
                frames.close()
            }
        }

        fun emit(ms: Int, amplitude: Int) {
            val pcm = ByteArray(ms * 32)
            for (index in pcm.indices step 2) {
                pcm[index] = amplitude.toByte()
                pcm[index + 1] = (amplitude shr 8).toByte()
            }
            check(frames.trySend(pcm).isSuccess)
        }

        override fun finish() {
            finished = true
            stopped.complete(Unit)
        }

        override fun cancel() {
            canceled = true
            finish()
            frames.cancel()
        }
    }
}
