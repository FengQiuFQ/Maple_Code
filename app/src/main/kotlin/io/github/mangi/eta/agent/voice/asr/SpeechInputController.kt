package io.github.mangi.eta.agent.voice.asr

import android.content.Context
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.model.AsrProvider
import io.github.mangi.eta.data.model.SpeechCredentials
import io.github.mangi.eta.data.model.SpeechSettings
import io.github.mangi.eta.data.repository.SpeechSettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import io.github.mangi.eta.agent.voice.ui.EtaSpeechPhase
import io.github.mangi.eta.agent.voice.audio.SpeechAudioCapture
import io.github.mangi.eta.agent.voice.audio.SpeechAudioLease
import io.github.mangi.eta.agent.voice.audio.SpeechErrorCode
import io.github.mangi.eta.agent.voice.audio.SpeechFailure
import io.github.mangi.eta.agent.voice.audio.SpeechRecorder
import io.github.mangi.eta.agent.voice.audio.SpeechPcmSegmenter
import io.github.mangi.eta.agent.voice.audio.collectSpeechAudio
import io.github.mangi.eta.agent.voice.audio.pcmToWav
import io.github.mangi.eta.agent.voice.audio.speechFailure
import io.github.mangi.eta.agent.voice.audio.validateSpeechSettings

internal data class SpeechInputState(
    val phase: EtaSpeechPhase = EtaSpeechPhase.IDLE,
    val preview: String = "",
    val level: Float = 0f,
    val progress: String = "",
    val error: String? = null,
    val configureAvailable: Boolean = false,
    val holdToTalk: Boolean = false,
) {
    val active: Boolean get() = phase != EtaSpeechPhase.IDLE
}

internal class SpeechInputController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val automaticEndpoint: Boolean = false,
    private val beforeCapture: () -> Unit = {},
    private val afterCapture: () -> Unit = {},
    private val refiner: SpeechTranscriptRefiner = SpeechTranscriptRefiner(),
    private val createRecorder: () -> SpeechAudioCapture = ::SpeechRecorder,
    private val recognizeStream: suspend (
        SpeechSettings,
        SpeechCredentials,
        ReceiveChannel<ByteArray>,
        () -> Unit,
        (String) -> Unit,
        () -> Unit,
        Int,
    ) -> String = ::recognizeSpeechStream,
    private val recognizeSegmentStream: suspend (
        SpeechSettings,
        SpeechCredentials,
        ReceiveChannel<ByteArray>,
        () -> Unit,
        (String) -> Unit,
        (String) -> Unit,
    ) -> Unit = ::recognizeSpeechSegmentsStream,
    private val recognizeFile: suspend (
        Context,
        SpeechSettings,
        SpeechCredentials,
        ByteArray,
        (String) -> Unit,
    ) -> String = ::recognizeSpeechFile,
    private val loadSettings: suspend () -> SpeechSettings = SpeechSettingsRepository::settings,
    private val loadCredentials: suspend () -> SpeechCredentials = { SpeechSettingsRepository.credentials(context) },
    private val onHoldResult: ((String) -> Unit)? = null,
    private val onResult: (String) -> Unit,
) {
    private val mutableState = MutableStateFlow(SpeechInputState())
    val state = mutableState.asStateFlow()
    private var generation = 0L
    private var finishRequested = false
    private var job: Job? = null
    private var recorder: SpeechAudioCapture? = null
    private var lease: SpeechAudioLease? = null
    private var capturing = false

    /**
     * [holdToTalk] 表示用户按住说话：松手才结束，期间的停顿不会自动发送。
     * 普通入口的停顿自动发送由 [automaticEndpoint] 决定，聊天听写始终等待用户确认。
     * [onSegment] 是 MapleDive 的持续短句入口：只交付确定句子，按住说话时忽略该参数。
     */
    fun start(
        settings: SpeechSettings? = null,
        credentials: SpeechCredentials? = null,
        holdToTalk: Boolean = false,
        onSegment: ((String) -> Unit)? = null,
    ) {
        cancel()
        val session = generation
        mutableState.value = SpeechInputState(
            phase = EtaSpeechPhase.STARTING,
            progress = AppStrings.get(R.string.voice_i18n_progress_connecting, "正在连接"),
            holdToTalk = holdToTalk,
        )
        job = scope.launch(Dispatchers.Main.immediate) {
            try {
                val rawConfig = settings ?: loadSettings()
                if (!rawConfig.recognitionEnabled) return@launch
                lease = SpeechAudioLease(context) { cancel() }.also { it.acquire(playback = false) }
                val rawSecrets = credentials ?: loadCredentials()
                val (config, secrets) = SpeechSettingsRepository.resolveDeepSeekFallback(
                    rawConfig, rawSecrets, autoInput = settings == null && credentials == null,
                )
                validateSpeechSettings(config, secrets, synthesis = false)
                if (onSegment != null && !holdToTalk) {
                    recognizeSegments(session, config, secrets, onSegment)
                    return@launch
                }
                val endpointSilenceMs = if (automaticEndpoint && !holdToTalk) config.autoSendSilenceMs else 0
                val audio = createRecorder()
                recorder = audio
                fun update(transform: (SpeechInputState) -> SpeechInputState) {
                    scope.launch(Dispatchers.Main.immediate) {
                        if (generation == session) mutableState.value = transform(mutableState.value)
                    }
                }
                val text = coroutineScope {
                    var recording: Job? = null
                    val begin = {
                        if (recording == null) {
                            beforeCapture()
                            capturing = true
                            recording = launch {
                                try {
                                    audio.record(
                                        onReady = {
                                            update {
                                                it.copy(
                                                    phase = EtaSpeechPhase.LISTENING,
                                                    progress = if (it.holdToTalk) {
                                                        AppStrings.get(
                                                            R.string.voice_i18n_progress_hold_to_talk,
                                                            "松开发送，移出取消",
                                                        )
                                                    } else {
                                                        AppStrings.get(
                                                            R.string.voice_i18n_progress_listening_tap_done,
                                                            "正在聆听，点击完成结束",
                                                        )
                                                    },
                                                )
                                            }
                                        },
                                        onLevel = { level -> update { it.copy(level = level) } },
                                    )
                                } finally {
                                    if (generation == session) releaseCapture()
                                }
                                update {
                                    it.copy(
                                        phase = EtaSpeechPhase.RECOGNIZING,
                                        level = 0f,
                                        progress = if (it.holdToTalk) {
                                            AppStrings.get(
                                                R.string.voice_i18n_progress_recognizing_and_sending,
                                                "正在识别并发送",
                                            )
                                        } else {
                                            AppStrings.get(R.string.voice_i18n_progress_recognizing, "正在识别")
                                        },
                                    )
                                }
                            }
                        }
                        Unit
                    }
                    try {
                        if (config.asr == AsrProvider.QWEN_REALTIME || config.asr == AsrProvider.DOUBAO) {
                            recognizeStream(
                                config,
                                secrets,
                                audio.frames,
                                begin,
                                { preview -> update { it.copy(preview = preview) } },
                                { audio.finish() },
                                endpointSilenceMs,
                            )
                        } else {
                            begin()
                            val wav = withTimeout(65_000) { collectSpeechAudio(audio.frames) }
                            // 关闭录音队列可能同步唤醒收集器，旧会话不能在取消传播完成前启动请求。
                            coroutineContext.ensureActive()
                            if (generation != session) throw CancellationException("Speech session replaced")
                            recognizeFile(context, config, secrets, wav) { progress ->
                                update { it.copy(phase = EtaSpeechPhase.RECOGNIZING, progress = progress) }
                            }
                        }
                    } finally {
                        audio.cancel()
                        recording?.cancel()
                    }
                }
                if (text.isBlank()) {
                    throw SpeechFailure(
                        SpeechErrorCode.NO_SPEECH,
                        AppStrings.get(R.string.voice_i18n_no_speech_recognized, "没有识别到语音，请重试"),
                    )
                }
                val final = refined(session, config.refineTranscript, text)
                if (generation == session) {
                    val holdMode = mutableState.value.holdToTalk
                    cancel()
                    if (holdMode && onHoldResult != null) {
                        onHoldResult(final)
                    } else {
                        onResult(final)
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException && error !is kotlinx.coroutines.TimeoutCancellationException) throw error
                if (generation == session) {
                    val failure = error.speechFailure()
                    AndroidAgentLogger.warn("Maple_Code speech recognition failed: code=${failure.code} type=${error.javaClass.simpleName}")
                    cancel()
                    mutableState.value = SpeechInputState(
                        error = failure.userMessage,
                        configureAvailable = failure.code == SpeechErrorCode.CONFIGURATION ||
                            failure.code == SpeechErrorCode.CREDENTIALS ||
                            failure.code == SpeechErrorCode.AUTHENTICATION,
                    )
                }
            } finally {
                if (generation == session) cancel()
            }
        }
    }

    /** 短句模式的录音只开一次，识别队列按序消费；结束排空，取消整代丢弃。 */
    private suspend fun recognizeSegments(
        session: Long,
        config: SpeechSettings,
        secrets: SpeechCredentials,
        onSegment: (String) -> Unit,
    ) = coroutineScope {
        val audio = createRecorder()
        audio.enableShortFrames()
        recorder = audio
        val streaming = config.asr == AsrProvider.QWEN_REALTIME || config.asr == AsrProvider.DOUBAO
        // 采集总量至多 60 秒 PCM；网络慢时队列仍有同一上限，不阻塞麦克风读取。
        val inputs = Channel<ByteArray>(Channel.UNLIMITED)
        val transcripts = Channel<String>(Channel.UNLIMITED)
        fun update(transform: (SpeechInputState) -> SpeechInputState) {
            scope.launch(Dispatchers.Main.immediate) {
                if (generation == session) mutableState.value = transform(mutableState.value)
            }
        }
        fun checkSession() {
            coroutineContext.ensureActive()
            if (generation != session) throw CancellationException("Speech session replaced")
        }
        val recording = launch(start = CoroutineStart.LAZY) {
            beforeCapture()
            capturing = true
            val limit = launch { delay(65_000); audio.finish() }
            try {
                audio.record(
                    onReady = {
                        update { it.copy(phase = EtaSpeechPhase.LISTENING,
                            progress = AppStrings.get(R.string.voice_i18n_fg_listening, "正在聆听")) }
                    },
                    onLevel = { level -> update { it.copy(level = level) } },
                )
            } finally {
                limit.cancel()
                audio.finish()
                if (generation == session) releaseCapture()
                update { it.copy(phase = EtaSpeechPhase.RECOGNIZING, level = 0f,
                    progress = AppStrings.get(R.string.voice_i18n_progress_recognizing, "正在识别")) }
            }
        }
        val collecting = launch {
            val endpoint = SpeechPcmSegmenter()
            try {
                for (frame in audio.frames) {
                    checkSession()
                    val complete = endpoint.accept(frame)
                    if (streaming) inputs.send(frame) else complete.forEach { inputs.send(pcmToWav(it)) }
                    if (endpoint.shouldFinish) {
                        audio.finish()
                        break
                    }
                }
                checkSession()
                if (!streaming) endpoint.finish()?.let { inputs.send(pcmToWav(it)) }
            } catch (failure: CancellationException) {
                // 取消不能伪装成正常 EOF，否则流服务会提交尚未完成的尾句。
                inputs.cancel(failure)
                throw failure
            } finally {
                inputs.close()
            }
        }
        val recognizing = launch {
            try {
                if (streaming) {
                    recognizeSegmentStream(config, secrets, inputs, { recording.start() },
                        { preview -> update { it.copy(preview = preview) } },
                        { text -> if (generation == session) transcripts.trySend(text) })
                } else {
                    recording.start()
                    for (wav in inputs) {
                        checkSession()
                        val text = recognizeFile(context, config, secrets, wav) { progress ->
                            update { if (capturing) it else it.copy(progress = progress) }
                        }
                        transcripts.send(text)
                    }
                }
            } catch (error: Throwable) {
                transcripts.close(error)
                throw error
            } finally {
                transcripts.close()
            }
        }
        try {
            for (text in transcripts) {
                checkSession()
                if (text.isBlank()) continue
                val final = refined(session, config.refineTranscript, text, showProgress = !capturing)
                checkSession()
                mutableState.value = mutableState.value.copy(preview = final)
                onSegment(final)
            }
        } finally {
            audio.cancel()
            recording.cancel()
            collecting.cancel()
            recognizing.cancel()
            inputs.cancel()
            transcripts.cancel()
        }
    }

    /** 纠错失败不影响交付；只有纠错仍属于当前会话时才展示进度。 */
    private suspend fun refined(session: Long, refineTranscript: Boolean, text: String, showProgress: Boolean = true): String {
        if (!refineTranscript || generation != session) return text
        if (showProgress) mutableState.value = mutableState.value.copy(
            phase = EtaSpeechPhase.RECOGNIZING,
            preview = text,
            progress = AppStrings.get(R.string.voice_i18n_progress_refining, "正在校对"),
            level = 0f,
        )
        return try {
            refiner.refine(text)
        } catch (error: Exception) {
            if (error is CancellationException && error !is kotlinx.coroutines.TimeoutCancellationException) throw error
            val failure = error.speechFailure()
            AndroidAgentLogger.warn("Maple_Code speech refine skipped: code=${failure.code} type=${error.javaClass.simpleName}")
            text
        }
    }

    fun finish() {
        if (!mutableState.value.active || finishRequested) return
        finishRequested = true
        if (mutableState.value.phase == EtaSpeechPhase.STARTING) { cancel(); return }
        val progressText = if (mutableState.value.holdToTalk) {
            AppStrings.get(R.string.voice_i18n_progress_recognizing_and_sending, "正在识别并发送")
        } else {
            AppStrings.get(R.string.voice_i18n_progress_recognizing, "正在识别")
        }
        mutableState.value = mutableState.value.copy(phase = EtaSpeechPhase.RECOGNIZING, progress = progressText, level = 0f)
        // 关闭队列可以同步排空所有结果并回到 IDLE，之后不可再覆盖状态。
        recorder?.finish()
    }

    fun cancel() {
        generation++
        finishRequested = false
        // 先取消识别协程，避免关闭录音队列被当作正常录音完成而提交请求。
        job?.cancel(); job = null
        recorder?.cancel(); recorder = null
        releaseCapture()
        lease?.close(); lease = null
        mutableState.value = SpeechInputState()
    }

    private fun releaseCapture() {
        if (capturing) afterCapture()
        capturing = false
    }
}
