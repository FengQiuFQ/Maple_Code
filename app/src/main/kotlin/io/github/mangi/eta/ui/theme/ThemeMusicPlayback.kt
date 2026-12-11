package io.github.mangi.eta.ui.theme

import io.github.mangi.eta.data.theme.ThemePart
import io.github.mangi.eta.data.theme.ThemeRuntime

/** 正在使用的主题实际要放的背景音乐：用户调整优先，其次主题自己的设置。 */
internal data class ThemeMusicPlayback(
    val fileName: String,
    val enabled: Boolean,
    val volume: Float,
    val loop: Boolean,
)

/** 没有应用音乐这一部分、或主题没有可播放的音乐时为 null。 */
internal fun ThemeRuntime.musicPlayback(): ThemeMusicPlayback? {
    val spec = manifest.music?.takeIf { has(ThemePart.MUSIC) } ?: return null
    val volume = (adjustments.musicVolume ?: spec.volume).takeIf { it.isFinite() } ?: spec.volume
    return ThemeMusicPlayback(
        fileName = spec.file,
        enabled = adjustments.musicEnabled ?: spec.autoplay,
        volume = volume.coerceIn(0f, 1f),
        loop = spec.loop,
    )
}

/** 背景音乐的真实状态，设置页据此显示说明和“继续播放”。 */
internal sealed interface ThemeMusicState {
    /** 没有背景音乐，或开关关闭。 */
    data object Off : ThemeMusicState

    /** 正在打开音乐文件。 */
    data object Loading : ThemeMusicState

    data object Playing : ThemeMusicState

    /** 应用不在前台。 */
    data object Paused : ThemeMusicState

    /** 开始播放时其他应用正在放音乐，没有打断它；它停下后自动开始。 */
    data object OtherAudio : ThemeMusicState

    /** 被通话、闹钟或其他应用的音频打断。 */
    data object Interrupted : ThemeMusicState

    /** 本应用正在录音或朗读。 */
    data object Speech : ThemeMusicState

    /** 耳机或蓝牙音频断开。 */
    data object Unplugged : ThemeMusicState

    /** 不循环的音乐已经播完。 */
    data object Finished : ThemeMusicState

    data class Failed(val failure: ThemeMusicFailure) : ThemeMusicState

    /** 停在这些状态时可以手动继续；切到后台再回来也会自动重试。 */
    val resumable: Boolean
        get() = this == OtherAudio || this == Interrupted || this == Unplugged || this == Finished || this is Failed
}

internal sealed interface ThemeMusicFailure {
    /** 音乐文件不在安装目录里。 */
    data object Missing : ThemeMusicFailure

    /** 读取文件失败。 */
    data object Io : ThemeMusicFailure

    /** 系统解码器不支持这个格式。 */
    data object Unsupported : ThemeMusicFailure

    /** 播放器返回的其他错误（MediaPlayer 的 what / extra）。 */
    data class Player(val what: Int, val extra: Int) : ThemeMusicFailure
}
