package io.github.mangi.eta.ui.theme

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.mangi.eta.ui.components.maple.MapleMotion
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 主页动态壁纸：TextureView + MediaPlayer，循环、静音、居中裁切。首帧渲染前完全透明，
 * 由下面的视频首帧垫底；首帧出现后淡入。页面被覆盖（ON_PAUSE）暂停，恢复（ON_RESUME）继续，
 * 离开组合时释放播放器。播放失败时本层不再显示，首帧保留。
 */
@Composable
internal fun ThemeVideoWallpaper(file: File, modifier: Modifier = Modifier) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var firstFrame by remember(file) { mutableStateOf(false) }
    var failed by remember(file) { mutableStateOf(false) }
    val player = remember(file) {
        ThemeVideoPlayer(
            file = file,
            scope = scope,
            onFirstFrame = { firstFrame = true },
            onFailed = { failed = true },
        )
    }
    DisposableEffect(player, lifecycleOwner) {
        val lifecycle = lifecycleOwner.lifecycle
        val observer = observeThemeVideoPlayback(lifecycle, player::setPlaying)
        onDispose { lifecycle.removeObserver(observer) }
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    if (failed) return
    val alpha by animateFloatAsState(
        targetValue = if (firstFrame) 1f else 0f,
        animationSpec = MapleMotion.standard(),
        label = "theme_video_alpha",
    )
    key(player) {
        AndroidView(
            factory = { context -> player.createView(context) },
            modifier = modifier.graphicsLayer { this.alpha = alpha },
        )
    }
}

/** 导航保留的 STARTED 页面停止解码，恢复时仍复用原播放器。 */
internal fun observeThemeVideoPlayback(
    lifecycle: Lifecycle,
    setPlaying: (Boolean) -> Unit,
): LifecycleEventObserver {
    val observer = LifecycleEventObserver { _, _ ->
        setPlaying(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    setPlaying(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    lifecycle.addObserver(observer)
    return observer
}

/**
 * 视频壁纸的音轨（静音）走提示音用途：MediaPlayer 关不掉音轨，用默认的媒体用途时，
 * 系统会把这条静音音轨当作“正在播放音乐”，主题背景音乐与其他应用都会误以为有媒体在放。
 */
private val VideoWallpaperAudio = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
    .build()

/** 播放器与 TextureView 的绑定。所有回调在主线程；只有打开文件在 IO 线程。 */
private class ThemeVideoPlayer(
    private val file: File,
    private val scope: CoroutineScope,
    private val onFirstFrame: () -> Unit,
    private val onFailed: () -> Unit,
) : TextureView.SurfaceTextureListener {
    private var view: TextureView? = null
    private var surface: Surface? = null
    private var player: MediaPlayer? = null
    private var prepared = false
    private var playing = false
    private var released = false
    private var videoWidth = 0
    private var videoHeight = 0
    private val transform = Matrix()

    fun createView(context: Context): TextureView = TextureView(context).also { textureView ->
        view = textureView
        textureView.isOpaque = false
        textureView.surfaceTextureListener = this
        textureView.surfaceTexture?.let { open(it) }
    }

    fun setPlaying(value: Boolean) {
        playing = value
        val current = player ?: return
        if (!prepared) return
        try {
            if (value && !current.isPlaying) current.start()
            if (!value && current.isPlaying) current.pause()
        } catch (_: IllegalStateException) {
            fail()
        }
    }

    fun release() {
        released = true
        closePlayer()
        view?.surfaceTextureListener = null
        view = null
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        open(texture)
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        applyTransform()
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        closePlayer()
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

    private fun open(texture: SurfaceTexture) {
        if (released || surface != null) return
        val target = Surface(texture)
        surface = target
        scope.launch {
            // 打开文件放在 IO 线程；结果先放进 holder，协程在等待期间被取消时也能释放，不泄漏播放器。
            val holder = arrayOfNulls<MediaPlayer>(1)
            try {
                withContext(Dispatchers.IO) {
                    holder[0] = runCatching { MediaPlayer().apply { setDataSource(file.absolutePath) } }.getOrNull()
                }
            } catch (e: CancellationException) {
                holder[0]?.release()
                throw e
            }
            val created = holder[0]
            when {
                created == null -> fail()
                released || surface !== target -> created.release()
                else -> start(created, target)
            }
        }
    }

    private fun start(created: MediaPlayer, target: Surface) {
        player = created
        try {
            created.setSurface(target)
            created.setAudioAttributes(VideoWallpaperAudio)
            created.isLooping = true
            created.setVolume(0f, 0f)
            created.setOnPreparedListener {
                prepared = true
                applyTransform()
                if (playing) it.start()
            }
            created.setOnVideoSizeChangedListener { _, width, height ->
                videoWidth = width
                videoHeight = height
                applyTransform()
            }
            created.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) onFirstFrame()
                false
            }
            created.setOnErrorListener { _, _, _ ->
                fail()
                true
            }
            created.prepareAsync()
        } catch (_: Throwable) {
            fail()
        }
    }

    /** 居中裁切：按较大的缩放比铺满视图。 */
    private fun applyTransform() {
        val textureView = view ?: return
        val width = textureView.width.toFloat()
        val height = textureView.height.toFloat()
        if (width <= 0f || height <= 0f || videoWidth <= 0 || videoHeight <= 0) return
        val scale = maxOf(width / videoWidth, height / videoHeight)
        transform.setScale(
            videoWidth * scale / width,
            videoHeight * scale / height,
            width / 2f,
            height / 2f,
        )
        textureView.setTransform(transform)
    }

    private fun fail() {
        closePlayer()
        if (!released) onFailed()
    }

    private fun closePlayer() {
        prepared = false
        player?.let { current ->
            current.setOnPreparedListener(null)
            current.setOnVideoSizeChangedListener(null)
            current.setOnInfoListener(null)
            current.setOnErrorListener(null)
            runCatching { current.release() }
        }
        player = null
        surface?.release()
        surface = null
    }
}
