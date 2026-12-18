package io.github.mangi.eta.ui.components

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 只有用户点开的明确视频链接才发起播放，不探测普通链接，也不携带模型服务凭据。 */
internal object ChatVideoLinks {
    fun remoteUrl(value: String): String? {
        val url = value.trim()
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase(Locale.ROOT) !in setOf("https", "http") ||
            uri.host.isNullOrBlank() || uri.rawUserInfo != null
        ) return null
        val extension = uri.path.orEmpty().substringAfterLast('.', "").lowercase(Locale.ROOT)
        return url.takeIf { extension in extensions }
    }

    private val extensions = setOf("mp4", "webm", "m4v", "mov", "mkv", "3gp")
}

internal data class ChatVideoPreviewRequest(val id: Long, val uri: String, val title: String)

/** 文件入口只提交已通过原有路径/大小校验并复制到 FileProvider 缓存的 URI。 */
internal object ChatVideoPreviewRequests {
    private val ids = AtomicLong()
    internal val events = MutableSharedFlow<ChatVideoPreviewRequest?>(extraBufferCapacity = 4)

    fun openRemote(url: String): Boolean {
        val valid = ChatVideoLinks.remoteUrl(url) ?: return false
        val title = runCatching { URI(valid).path.substringAfterLast('/') }.getOrDefault("")
        return events.tryEmit(ChatVideoPreviewRequest(ids.incrementAndGet(), valid, title))
    }

    fun openStaged(context: Context, uri: Uri, title: String): Boolean {
        if (uri.scheme != "content" || uri.authority != "${context.packageName}.fileprovider") return false
        return events.tryEmit(ChatVideoPreviewRequest(ids.incrementAndGet(), uri.toString(), title))
    }

    fun dismiss() { events.tryEmit(null) }
}

/** 与图片预览共用壳层位置；没有播放请求时不创建 Android View 或解码器。 */
@Composable
internal fun ChatVideoPreviewHost() {
    var request by remember { mutableStateOf<ChatVideoPreviewRequest?>(null) }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        ChatVideoPreviewRequests.events.collect { next ->
            if (next != null) request = next
            visible = next != null
        }
    }
    request?.let { active ->
        key(active.id) {
            ChatVideoPreviewDialog(active, visible) { visible = false }
        }
    }
}

@Composable
private fun ChatVideoPreviewDialog(request: ChatVideoPreviewRequest, visible: Boolean, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = remember(request.id) { ChatVideoPlayer(request.uri, scope) }
    var retry by remember { mutableIntStateOf(0) }
    var seekPosition by remember { mutableStateOf<Float?>(null) }
    DisposableEffect(player, lifecycle) {
        val observer = observeChatVideoPlayback(lifecycle, player::setForeground)
        onDispose {
            lifecycle.removeObserver(observer)
            player.release()
        }
    }
    LaunchedEffect(visible) {
        if (!visible) player.release()
    }
    LaunchedEffect(player, visible) {
        while (visible) {
            player.refreshPosition()
            delay(500)
        }
    }
    GlassDialog(
        show = visible,
        title = request.title.ifBlank { stringResource(R.string.maple_media_video_title) },
        backdrop = currentGlassOverlayBackdrop(),
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
            Box(
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                    .background(MiuixTheme.colorScheme.surface),
                contentAlignment = Alignment.Center,
            ) {
                key(retry) {
                    AndroidView(
                        factory = player::createView,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                MapleExpand(visible = !player.prepared && player.error == null) {
                    MapleLoadingState(text = stringResource(R.string.maple_media_video_loading))
                }
            }
            MapleExpand(visible = player.error != null) {
                player.error?.let { error ->
                    MapleErrorState(
                        message = if (error.systemCode != null) {
                            stringResource(R.string.maple_media_video_failed, error.systemCode, error.systemExtra ?: 0)
                        } else {
                            stringResource(R.string.maple_media_video_open_failed, error.type)
                        },
                        onAction = {
                            player.retry()
                            retry += 1
                        },
                    )
                }
            }
            Slider(
                value = seekPosition ?: player.positionMs.toFloat(),
                valueRange = 0f..player.durationMs.coerceAtLeast(1).toFloat(),
                enabled = player.prepared,
                onValueChange = { seekPosition = it },
                onValueChangeFinished = {
                    seekPosition?.let { player.seekTo(it.toInt()) }
                    seekPosition = null
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "${videoTime((seekPosition ?: player.positionMs.toFloat()).toInt())} / ${videoTime(player.durationMs)}",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            MaplePrimaryButton(
                text = stringResource(if (player.playing) R.string.maple_media_video_pause else R.string.maple_media_video_play),
                enabled = player.prepared,
                onClick = player::togglePlayback,
            )
            MapleSecondaryButton(text = stringResource(R.string.action_close), onClick = onDismiss)
        }
    }
}

internal fun observeChatVideoPlayback(lifecycle: Lifecycle, setForeground: (Boolean) -> Unit): LifecycleEventObserver {
    val observer = LifecycleEventObserver { _, _ ->
        setForeground(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    setForeground(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    lifecycle.addObserver(observer)
    return observer
}

internal fun videoTime(milliseconds: Int): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}

/** 单个按需播放器；数据源在 IO 打开，界面和回调只接受当前 Surface 对应的实例。 */
private data class VideoPlaybackFailure(val type: String = "", val systemCode: Int? = null, val systemExtra: Int? = null)

private class ChatVideoPlayer(private val uri: String, private val scope: CoroutineScope) : TextureView.SurfaceTextureListener {
    var prepared by mutableStateOf(false)
        private set
    var playing by mutableStateOf(false)
        private set
    var durationMs by mutableIntStateOf(0)
        private set
    var positionMs by mutableIntStateOf(0)
        private set
    var error by mutableStateOf<VideoPlaybackFailure?>(null)
        private set
    private var view: TextureView? = null
    private var surface: Surface? = null
    private var media: MediaPlayer? = null
    private var foreground = false
    private var wantsPlayback = true
    private var released = false
    private var videoWidth = 0
    private var videoHeight = 0

    fun createView(context: Context): TextureView = TextureView(context).also {
        view = it
        it.isOpaque = false
        it.surfaceTextureListener = this
        it.surfaceTexture?.let { texture -> open(context, texture) }
    }

    fun setForeground(value: Boolean) {
        foreground = value
        updatePlayback()
    }

    fun togglePlayback() {
        if (!prepared) return
        if (!wantsPlayback && positionMs >= durationMs) seekTo(0)
        wantsPlayback = !wantsPlayback
        updatePlayback()
    }

    fun seekTo(value: Int) {
        if (!prepared) return
        positionMs = value.coerceIn(0, durationMs)
        runCatching { media?.seekTo(positionMs) }.onFailure { fail(VideoPlaybackFailure(type = it.javaClass.simpleName)) }
    }

    fun refreshPosition() {
        if (prepared && playing) {
            runCatching { media?.currentPosition }.getOrNull()?.let { positionMs = it }
        }
    }

    fun retry() {
        closePlayer()
        view?.surfaceTextureListener = null
        view = null
        released = false
        wantsPlayback = true
        error = null
        positionMs = 0
    }

    fun release() {
        released = true
        closePlayer()
        view?.surfaceTextureListener = null
        view = null
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        view?.context?.let { open(it, texture) }
    }
    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = fitVideo()
    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        refreshPosition()
        closePlayer()
        return true
    }
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

    private fun open(context: Context, texture: SurfaceTexture) {
        if (released || surface != null) return
        val target = Surface(texture)
        surface = target
        scope.launch {
            val holder = arrayOfNulls<MediaPlayer>(1)
            try {
                withContext(Dispatchers.IO) {
                    val created = MediaPlayer()
                    holder[0] = created
                    created.setDataSource(context, Uri.parse(uri))
                }
            } catch (cancelled: CancellationException) {
                holder[0]?.release()
                throw cancelled
            } catch (failure: Exception) {
                holder[0]?.release()
                if (!released && surface === target) fail(VideoPlaybackFailure(type = failure.javaClass.simpleName))
                return@launch
            }
            val created = checkNotNull(holder[0])
            if (released || surface !== target) {
                created.release()
                return@launch
            }
            media = created
            runCatching {
                created.setSurface(target)
                created.setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                created.setOnPreparedListener {
                    if (media !== it || released) return@setOnPreparedListener
                    prepared = true
                    durationMs = it.duration.coerceAtLeast(0)
                    if (positionMs > 0) it.seekTo(positionMs.coerceAtMost(durationMs))
                    updatePlayback()
                }
                created.setOnVideoSizeChangedListener { current, width, height ->
                    if (media === current && !released) {
                        videoWidth = width
                        videoHeight = height
                        fitVideo()
                    }
                }
                created.setOnCompletionListener {
                    if (media === it && !released) {
                        positionMs = durationMs
                        wantsPlayback = false
                        playing = false
                    }
                }
                created.setOnErrorListener { current, what, extra ->
                    if (media === current && !released) fail(VideoPlaybackFailure(systemCode = what, systemExtra = extra))
                    true
                }
                created.prepareAsync()
            }.onFailure { fail(VideoPlaybackFailure(type = it.javaClass.simpleName)) }
        }
    }

    private fun updatePlayback() {
        val current = media ?: return
        if (!prepared || released) return
        runCatching {
            val shouldPlay = foreground && wantsPlayback
            if (shouldPlay && !current.isPlaying) current.start()
            if (!shouldPlay && current.isPlaying) current.pause()
            playing = shouldPlay
        }.onFailure { fail(VideoPlaybackFailure(type = it.javaClass.simpleName)) }
    }

    private fun fitVideo() {
        val target = view ?: return
        if (target.width <= 0 || target.height <= 0 || videoWidth <= 0 || videoHeight <= 0) return
        val scale = minOf(target.width.toFloat() / videoWidth, target.height.toFloat() / videoHeight)
        target.setTransform(Matrix().apply {
            setScale(videoWidth * scale / target.width, videoHeight * scale / target.height,
                target.width / 2f, target.height / 2f)
        })
    }

    private fun fail(failure: VideoPlaybackFailure) {
        error = failure
        closePlayer()
    }

    private fun closePlayer() {
        prepared = false
        playing = false
        media?.let { current ->
            media = null
            current.setOnPreparedListener(null)
            current.setOnVideoSizeChangedListener(null)
            current.setOnCompletionListener(null)
            current.setOnErrorListener(null)
            current.release()
        }
        surface?.release()
        surface = null
    }
}
