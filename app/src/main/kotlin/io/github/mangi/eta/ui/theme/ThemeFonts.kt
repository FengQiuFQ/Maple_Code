package io.github.mangi.eta.ui.theme

import android.graphics.Typeface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.text.font.FontFamily
import java.io.File
import top.yukonga.miuix.kmp.theme.TextStyles

/**
 * 主题字体：在 IO 线程用 [Typeface.createFromFile] 加载，同一文件只加载一次（主界面、悬浮窗、浏览器共用）。
 * 加载失败时静默回落默认字体。代码字体 EtaMonospace 不受影响，它在调用处单独指定。
 */
internal object ThemeFonts {
    private val cache = ThemeFileCache<Unit, FontFamily>(maxSize = 1) { file, _ ->
        FontFamily(Typeface.createFromFile(file))
    }

    fun cached(file: File, contentVersion: Long = 0L): FontFamily? = cache.cached(file, Unit, contentVersion)

    suspend fun load(file: File, contentVersion: Long = 0L): FontFamily? = cache.load(file, Unit, contentVersion)

    fun evict(directory: File) = cache.evict(directory)
}

@Composable
internal fun rememberThemeFontFamily(file: File?, contentVersion: Long = 0L): FontFamily? {
    val initial = file?.let { ThemeFonts.cached(it, contentVersion) }
    val family by produceState(initial, file?.absolutePath, contentVersion) {
        value = file?.let { ThemeFonts.load(it, contentVersion) }
    }
    return family
}

/** 所有 MIUIX 文字样式换成 [family]，字号、字重、行高不变。 */
internal fun TextStyles.withFontFamily(family: FontFamily): TextStyles = copy(
    main = main.copy(fontFamily = family),
    paragraph = paragraph.copy(fontFamily = family),
    body1 = body1.copy(fontFamily = family),
    body2 = body2.copy(fontFamily = family),
    button = button.copy(fontFamily = family),
    footnote1 = footnote1.copy(fontFamily = family),
    footnote2 = footnote2.copy(fontFamily = family),
    headline1 = headline1.copy(fontFamily = family),
    headline2 = headline2.copy(fontFamily = family),
    subtitle = subtitle.copy(fontFamily = family),
    title1 = title1.copy(fontFamily = family),
    title2 = title2.copy(fontFamily = family),
    title3 = title3.copy(fontFamily = family),
    title4 = title4.copy(fontFamily = family),
)
