package io.github.mangi.eta.ui.theme

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.view.animation.DecelerateInterpolator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.mangi.eta.agent.voice.audio.SpeechAudioLease
import io.github.mangi.eta.data.theme.ThemeRuntime
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 把正在使用的主题和界面状态交给 [ThemeMusicController]。只放在主界面一处。
 * 主题停用、取消勾选音乐或关掉开关时停止；界面销毁按离开前台处理。
 */
@Composable
internal fun ThemeMusicHost(runtime: ThemeRuntime?) {
    val context = LocalContext.current
    val playback = runtime?.musicPlayback()
    val file = remember(runtime?.directory, playback?.fileName) { runtime?.path(playback?.fileName) }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val speech by SpeechAudioLease.active.collectAsState()
    val foreground = lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    SideEffect {
        ThemeMusicController.update(
            context = context,
            file = file,
            enabled = playback?.enabled == true,
            loop = playback?.loop ?: true,
            volume = playback?.volume ?: 1f,
            foreground = foreground,
            speech = speech,
        )
    }
    DisposableEffect(Unit) {
        onDispose { ThemeMusicController.detach() }
    }
}

/**
 * 主题背景音乐，进程内只有一个：界面重建（旋转、切换明暗）时不中断、不从头播。
 *
 * - 只在应用处于前台时播放；离开前台后淡出暂停，闲置一分钟释放解码器并记住位置，回来时接着放。
 * - 开始播放前其他应用正在放音乐则不打断它，等它停下后自动开始；播放中被通话或其他音频打断时暂停，
 *   短暂打断结束后自动继续。“其他应用在放音乐”只看媒体与游戏用途的播放器，见 [isOtherMedia]。
 * - 耳机或蓝牙音频断开时立即暂停；本应用录音或朗读期间暂停，结束后继续。
 * - 开始与离开前台时短淡入淡出；被打断、录音开始时立即停，不把音乐录进去。
 *
 * 所有方法在主线程调用。
 */
internal object ThemeMusicController {
    private val mutableState = MutableStateFlow<ThemeMusicState>(ThemeMusicState.Off)
    val state: StateFlow<ThemeMusicState> = mutableState.asStateFlow()

    private const val FADE_IN_MS = 700L
    private const val FADE_OUT_MS = 350L

    /** 界面重建会先停再起：离开前台这么久之后才算真的切到后台。 */
    private const val BACKGROUND_GRACE_MS = 700L

    /** 在后台闲置这么久后释放解码器。 */
    private const val IDLE_RELEASE_MS = 60_000L

    /** 其他应用要求压低音量（导航播报等）时的音量比例。 */
    private const val DUCK_LEVEL = 0.2f

    /** 让步给其他应用后，它的媒体播放停下这么久才开始：切歌的间隙不算停下。 */
    private const val OTHER_AUDIO_SETTLE_MS = 1_500L

    private val main = Handler(Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setWillPauseWhenDucked(false)
        .setOnAudioFocusChangeListener({ change -> onFocusChange(change) }, main)
        .build()

    private var appContext: Context? = null
    private var audio: AudioManager? = null

    // 输入。
    private var source: File? = null
    private var enabled = false
    private var loop = true
    private var volume = 1f
    private var foreground = false
    private var speech = false

    // 播放器与焦点。
    private var player: MediaPlayer? = null
    private var prepared = false
    private var playing = false
    private var resumePositionMs = 0
    private var failure: ThemeMusicFailure? = null

    /** 需要用户继续、或回到前台才重试的停止原因。 */
    private var blocked: ThemeMusicState? = null
    private var transientLoss = false
    private var ducked = false
    private var focusHeld = false
    private var noisyRegistered = false
    private var watchingOthers = false

    /** 用户点了“继续播放”：这一次不因其他应用在放音乐而让步。 */
    private var userResume = false
    private var gain = 0f
    private var fade: ValueAnimator? = null

    private val enterBackground = Runnable {
        foreground = false
        sync()
    }
    private val releaseIdle = Runnable {
        releasePlayer(keepPosition = true)
        publish()
    }
    private val otherAudioSettled = Runnable {
        val manager = audio ?: return@Runnable
        if (blocked != ThemeMusicState.OtherAudio || otherMediaPlaying(manager)) return@Runnable
        blocked = null
        sync()
    }

    /** 让步期间盯着系统的播放变化：其他应用的媒体播放都停下后，稍等再开始。 */
    private val playbackWatcher = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
            main.removeCallbacks(otherAudioSettled)
            if (configs.none { it.isOtherMedia() }) main.postDelayed(otherAudioSettled, OTHER_AUDIO_SETTLE_MS)
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != AudioManager.ACTION_AUDIO_BECOMING_NOISY || !playing) return
            blocked = ThemeMusicState.Unplugged
            sync()
        }
    }

    fun update(
        context: Context,
        file: File?,
        enabled: Boolean,
        loop: Boolean,
        volume: Float,
        foreground: Boolean,
        speech: Boolean,
    ) {
        if (appContext == null) {
            appContext = context.applicationContext
            audio = context.applicationContext.getSystemService(AudioManager::class.java)
        }
        if (file != source) {
            releasePlayer(keepPosition = false)
            source = file
            failure = null
            blocked = null
            resumePositionMs = 0
        }
        this.enabled = enabled
        this.loop = loop
        this.volume = volume.coerceIn(0f, 1f)
        this.speech = speech
        runCatching { player?.isLooping = loop }
        setForeground(foreground)
        sync()
    }

    /** 主界面销毁：按离开前台处理，新界面接上时取消。 */
    fun detach() {
        setForeground(false)
    }

    /** 拖动音量拉条时实时试听；松手写入后由 [update] 接管。 */
    fun previewVolume(value: Float) {
        volume = value.coerceIn(0f, 1f)
        applyVolume()
    }

    /** “继续播放”：清掉停止原因与失败，重新打开并播放。 */
    fun resume() {
        blocked = null
        transientLoss = false
        failure = null
        userResume = true
        sync()
    }

    private fun setForeground(value: Boolean) {
        if (value) {
            main.removeCallbacks(enterBackground)
            if (!foreground) {
                // 从后台回来：上次的让步、断开、播完都重新判断。
                blocked = null
                foreground = true
            }
        } else if (foreground) {
            main.removeCallbacks(enterBackground)
            main.postDelayed(enterBackground, BACKGROUND_GRACE_MS)
        }
    }

    private fun sync() {
        val file = source
        if (file == null || !enabled) {
            if (playing) {
                pause(fadeOut = true, keepFocus = false) { releasePlayer(keepPosition = false); publish() }
            } else {
                releasePlayer(keepPosition = false)
            }
        } else {
            val wanted = foreground && !speech && failure == null && blocked == null && !transientLoss
            when {
                wanted && player == null -> preparePlayer(file)
                wanted && prepared && !playing -> start()
                !wanted && playing -> pause(fadeOut = !foreground, keepFocus = transientLoss)
            }
            // 停着且不是在等短暂打断结束：交还焦点。
            if (!playing && fade == null && focusHeld && !(transientLoss && foreground)) {
                abandonFocus()
                unregisterNoisy()
            }
        }
        main.removeCallbacks(releaseIdle)
        if (player != null && !foreground) main.postDelayed(releaseIdle, IDLE_RELEASE_MS)
        updateOtherAudioWatch()
        applyVolume()
        publish()
    }

    /** 只在前台、因其他应用在放音乐而让步时监听系统播放变化，其余时候不注册。 */
    private fun updateOtherAudioWatch() {
        val manager = audio ?: return
        val watch = blocked == ThemeMusicState.OtherAudio && foreground && enabled && source != null
        if (watch == watchingOthers) return
        watchingOthers = watch
        main.removeCallbacks(otherAudioSettled)
        if (watch) {
            runCatching { manager.registerAudioPlaybackCallback(playbackWatcher, main) }
            // 注册前其他应用可能已经停下，此后不会再有变化回调：先按当前状态判断一次。
            if (!otherMediaPlaying(manager)) main.postDelayed(otherAudioSettled, OTHER_AUDIO_SETTLE_MS)
        } else {
            runCatching { manager.unregisterAudioPlaybackCallback(playbackWatcher) }
        }
    }

    /**
     * 其他应用是否正在放媒体声音。不用 [AudioManager.isMusicActive]：它把音乐流上的一切都算进去，
     * 包括本应用静音播放的主页视频、刚结束还在排空的朗读（助手用途也走音乐流）、导航播报，
     * 背景音乐因此总以为别人在放音乐。系统公开给普通应用的播放配置只包含正在播放的播放器，
     * 这里只数其中媒体、游戏用途的（见 [isOtherMedia]）。检查时本播放器尚未开始，不会数到自己；
     * 本应用的视频壁纸使用提示音用途，也不计入。
     */
    private fun otherMediaPlaying(manager: AudioManager): Boolean =
        runCatching { manager.activePlaybackConfigurations.any { it.isOtherMedia() } }.getOrDefault(false)

    /** 媒体与游戏用途算“在放音乐”；未标注用途的只在内容类型是音乐或影片时才算。 */
    private fun AudioPlaybackConfiguration.isOtherMedia(): Boolean {
        val attributes = audioAttributes
        return when (attributes.usage) {
            AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME -> true
            AudioAttributes.USAGE_UNKNOWN ->
                attributes.contentType == AudioAttributes.CONTENT_TYPE_MUSIC ||
                    attributes.contentType == AudioAttributes.CONTENT_TYPE_MOVIE
            else -> false
        }
    }

    private fun preparePlayer(file: File) {
        if (!file.isFile) {
            failure = ThemeMusicFailure.Missing
            return
        }
        val next = MediaPlayer()
        player = next
        prepared = false
        gain = 0f
        try {
            next.setAudioAttributes(attributes)
            next.setDataSource(file.absolutePath)
            next.isLooping = loop
            next.setVolume(0f, 0f)
            next.setOnPreparedListener { ready ->
                if (player !== ready) return@setOnPreparedListener
                prepared = true
                if (resumePositionMs > 0) runCatching { ready.seekTo(resumePositionMs) }
                resumePositionMs = 0
                sync()
            }
            next.setOnErrorListener { failed, what, extra ->
                if (player === failed) {
                    fail(failureOf(what, extra))
                    sync()
                } else {
                    runCatching { failed.release() }
                }
                true
            }
            next.setOnCompletionListener { completed ->
                if (player !== completed || completed.isLooping) return@setOnCompletionListener
                playing = false
                blocked = ThemeMusicState.Finished
                sync()
            }
            next.prepareAsync()
        } catch (error: IOException) {
            fail(ThemeMusicFailure.Io)
        } catch (error: RuntimeException) {
            // setDataSource 的 IllegalArgumentException / SecurityException / IllegalStateException。
            fail(ThemeMusicFailure.Unsupported)
        }
    }

    private fun start() {
        val current = player ?: return
        val manager = audio ?: return
        if (!focusHeld) {
            if (!userResume && otherMediaPlaying(manager)) {
                blocked = ThemeMusicState.OtherAudio
                return
            }
            if (manager.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                blocked = ThemeMusicState.Interrupted
                return
            }
            focusHeld = true
        }
        userResume = false
        registerNoisy()
        try {
            current.start()
        } catch (error: IllegalStateException) {
            fail(ThemeMusicFailure.Player(0, 0))
            return
        }
        playing = true
        fadeTo(1f, FADE_IN_MS, onEnd = null)
    }

    private fun pause(fadeOut: Boolean, keepFocus: Boolean, then: (() -> Unit)? = null) {
        playing = false
        val current = player
        val finish = {
            runCatching { if (current?.isPlaying == true) current.pause() }
            if (!keepFocus) {
                abandonFocus()
                unregisterNoisy()
            }
            then?.invoke()
            Unit
        }
        if (fadeOut && current != null) {
            fadeTo(0f, FADE_OUT_MS, finish)
        } else {
            cancelFade()
            gain = 0f
            applyVolume()
            finish()
        }
    }

    private fun onFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                ducked = false
                transientLoss = false
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> ducked = true
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> transientLoss = true
            AudioManager.AUDIOFOCUS_LOSS -> {
                focusHeld = false
                transientLoss = false
                blocked = ThemeMusicState.Interrupted
            }
        }
        sync()
    }

    private fun fail(reason: ThemeMusicFailure) {
        releasePlayer(keepPosition = false)
        failure = reason
    }

    private fun failureOf(what: Int, extra: Int): ThemeMusicFailure = when (extra) {
        MediaPlayer.MEDIA_ERROR_IO -> ThemeMusicFailure.Io
        MediaPlayer.MEDIA_ERROR_MALFORMED, MediaPlayer.MEDIA_ERROR_UNSUPPORTED -> ThemeMusicFailure.Unsupported
        else -> ThemeMusicFailure.Player(what, extra)
    }

    private fun releasePlayer(keepPosition: Boolean) {
        cancelFade()
        val current = player
        if (current != null) {
            if (keepPosition && prepared && blocked != ThemeMusicState.Finished) {
                resumePositionMs = runCatching { current.currentPosition }.getOrDefault(0)
            }
            player = null
            prepared = false
            playing = false
            gain = 0f
            runCatching { current.release() }
        }
        abandonFocus()
        unregisterNoisy()
    }

    private fun applyVolume() {
        val level = (volume * gain * if (ducked) DUCK_LEVEL else 1f).coerceIn(0f, 1f)
        runCatching { player?.setVolume(level, level) }
    }

    private fun fadeTo(target: Float, durationMs: Long, onEnd: (() -> Unit)?) {
        cancelFade()
        val animator = ValueAnimator.ofFloat(gain, target)
        animator.duration = durationMs
        animator.interpolator = DecelerateInterpolator()
        animator.addUpdateListener {
            gain = it.animatedValue as Float
            applyVolume()
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false

            override fun onAnimationCancel(animation: Animator) {
                cancelled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                if (fade === animation) fade = null
                if (!cancelled) onEnd?.invoke()
            }
        })
        fade = animator
        animator.start()
    }

    private fun cancelFade() {
        val running = fade ?: return
        fade = null
        running.cancel()
    }

    private fun abandonFocus() {
        if (!focusHeld) return
        focusHeld = false
        ducked = false
        audio?.abandonAudioFocusRequest(focusRequest)
    }

    private fun registerNoisy() {
        val context = appContext ?: return
        if (noisyRegistered) return
        runCatching {
            context.registerReceiver(
                noisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                Context.RECEIVER_NOT_EXPORTED,
            )
            noisyRegistered = true
        }
    }

    private fun unregisterNoisy() {
        if (!noisyRegistered) return
        noisyRegistered = false
        runCatching { appContext?.unregisterReceiver(noisyReceiver) }
    }

    private fun publish() {
        val failed = failure
        val stop = blocked
        mutableState.value = when {
            source == null || !enabled -> ThemeMusicState.Off
            failed != null -> ThemeMusicState.Failed(failed)
            stop != null -> stop
            speech -> ThemeMusicState.Speech
            transientLoss -> ThemeMusicState.Interrupted
            !foreground -> ThemeMusicState.Paused
            playing -> ThemeMusicState.Playing
            else -> ThemeMusicState.Loading
        }
    }
}
