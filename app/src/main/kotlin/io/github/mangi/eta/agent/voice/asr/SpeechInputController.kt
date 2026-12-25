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
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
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
        // 连接和重连不重启录音；限长缓存只保留最近 4 秒，文件识别最多排队 4 句。
        val inputs = if (streaming) Channel<ByteArray>(100, BufferOverflow.DROP_OLDEST) else Channel(4)
        val transcripts = Channel<String>(16)
        fun update(transform: (SpeechInputState) -> SpeechInputState) {
            scope.launch(Dispatchers.Main.immediate) {
                if (generation == session) mutableState.value = transform(mutableState.value)
            }
        }
        fun checkSession() {
            coroutineContext.ensureActive()
            if (generation != session) throw CancellationException("Speech session replaced")
        }
        fun report(error: Exception) {
            if (error is CancellationException && error !is kotlinx.coroutines.TimeoutCancellationException) throw error
            checkSession()
            val failure = error.speechFailure()
            when (failure.code) {
                SpeechErrorCode.NETWORK, SpeechErrorCode.TIMEOUT, SpeechErrorCode.NO_SPEECH,
                SpeechErrorCode.PROTOCOL, SpeechErrorCode.BACKPRESSURE, SpeechErrorCode.SERVER -> {
                    update { it.copy(preview = "", error = failure.userMessage) }
                }
                else -> throw error
            }
        }
        val recording = launch {
            beforeCapture()
            capturing = true
            try {
                audio.record(
                    onReady = {
                        update { it.copy(phase = EtaSpeechPhase.LISTENING,
                            progress = AppStrings.get(R.string.voice_i18n_fg_listening, "正在聆听")) }
                    },
                    onLevel = { level -> update { it.copy(level = level) } },
                )
            } finally {
                audio.finish()
                if (generation == session) releaseCapture()
                update { it.copy(phase = EtaSpeechPhase.RECOGNIZING, level = 0f,
                    progress = AppStrings.get(R.string.voice_i18n_progress_recognizing, "正在识别")) }
            }
        }
        val collecting = launch {
            val endpoint = if (streaming) null else SpeechPcmSegmenter()
            try {
                for (frame in audio.frames) {
                    checkSession()
                    if (endpoint == null) inputs.send(frame)
                    else for (pcm in endpoint.accept(frame)) {
                        if (!inputs.trySend(pcmToWav(pcm)).isSuccess) {
                            report(SpeechFailure(SpeechErrorCode.BACKPRESSURE,
                                AppStrings.get(R.string.voice_i18n_upload_backpressure, "网络上传不及时，请重试")))
                        }
                    }
                }
                checkSession()
                endpoint?.finish()?.let { inputs.send(pcmToWav(it)) }
            } catch (failure: CancellationException) {
                inputs.cancel(failure)
                throw failure
            } finally {
                inputs.close()
            }
        }
        val recognizing = launch {
            try {
                if (streaming) {
                    var backoff = 200L
                    do {
                        var connected = true
                        try {
                            recognizeSegmentStream(config, secrets, inputs,
                                { update { it.copy(error = null) } },
                                { preview -> if (connected) update { it.copy(preview = preview) } },
                                { text ->
                                    if (connected && generation == session && text.isNotBlank()) {
                                        backoff = 200L
                                        update { it.copy(preview = "", error = null) }
                                        if (!transcripts.trySend(text).isSuccess) {
                                            report(SpeechFailure(SpeechErrorCode.BACKPRESSURE,
                                                AppStrings.get(R.string.voice_i18n_socket_receive_backpressure, "语音数据处理不及时，请重试")))
                                        }
                                    }
                                })
                        } catch (error: Exception) {
                            report(error)
                        } finally {
                            connected = false
                        }
                        if (finishRequested || !recording.isActive) break
                        update { it.copy(preview = "") }
                        delay(backoff)
                        backoff = (backoff * 2).coerceAtMost(3_200L)
                        checkSession()
                    } while (!finishRequested && recording.isActive)
                } else {
                    // 无缓冲交接：上一句等待结果时，下一句已可上传；仍严格按录音顺序交付。
                    val pending = Channel<Deferred<String>>()
                    launch {
                        try {
                            for (wav in inputs) {
                                checkSession()
                                pending.send(async {
                                    try {
                                        withTimeout(if (config.asr == AsrProvider.QWEN_FILE) 30_000L else 12_000L) {
                                            recognizeFile(context, config, secrets, wav) { progress ->
                                                update { if (capturing) it else it.copy(progress = progress) }
                                            }
                                        }
                                    } catch (error: Exception) {
                                        report(error)
                                        ""
                                    }
                                })
                            }
                        } finally {
                            pending.close()
                        }
                    }
                    for (request in pending) {
                        val text = request.await()
                        if (text.isNotBlank()) transcripts.send(text)
                        else if (mutableState.value.error == null) report(SpeechFailure(SpeechErrorCode.NO_SPEECH,
                            AppStrings.get(R.string.voice_i18n_no_speech_recognized, "没有识别到语音，请重试")))
                    }
                }
            } finally {
                transcripts.close()
            }
        }
        // 只在停止收音后限制等待尾包的时间，活跃麦克风没有会话倒计时。
        val drainTimeout = if (streaming) launch {
            recording.join()
            delay(5_000)
            recognizing.cancel()
        } else null
        try {
            for (text in transcripts) {
                checkSession()
                val final = if (config.refineTranscript) {
                    withTimeoutOrNull(500L) { refined(session, true, text, showProgress = false) } ?: text
                } else text
                checkSession()
                mutableState.value = mutableState.value.copy(error = null)
                onSegment(final)
            }
        } finally {
            drainTimeout?.cancel()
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
