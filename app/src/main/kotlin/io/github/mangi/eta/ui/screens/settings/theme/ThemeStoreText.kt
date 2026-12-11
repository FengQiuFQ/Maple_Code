package io.github.mangi.eta.ui.screens.settings.theme

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.data.theme.ThemeExtra
import io.github.mangi.eta.data.theme.ThemeFailureReason
import io.github.mangi.eta.data.theme.ThemePart
import io.github.mangi.eta.data.theme.ThemeStoreException
import io.github.mangi.eta.ui.components.maple.MapleTone

/*
 * 主题商店的文案映射：失败原因、主题部分、未应用内容、卡片状态。全部来自 strings_maple_theme.xml。
 */

@StringRes
internal fun ThemeFailureReason.messageRes(): Int = when (this) {
    ThemeFailureReason.NETWORK -> R.string.theme_failure_network
    ThemeFailureReason.TIMEOUT -> R.string.theme_failure_timeout
    ThemeFailureReason.HTTP -> R.string.theme_failure_http
    ThemeFailureReason.ACCESS_DENIED -> R.string.theme_failure_access_denied
    ThemeFailureReason.MAINTENANCE -> R.string.theme_failure_maintenance
    ThemeFailureReason.CATALOG_INVALID -> R.string.theme_failure_catalog_invalid
    ThemeFailureReason.UNSUPPORTED_FORMAT -> R.string.theme_failure_unsupported_format
    ThemeFailureReason.PACKAGE_INVALID -> R.string.theme_failure_package_invalid
    ThemeFailureReason.CHECKSUM_MISMATCH -> R.string.theme_failure_checksum_mismatch
    ThemeFailureReason.TOO_LARGE -> R.string.theme_failure_too_large
    ThemeFailureReason.STORAGE -> R.string.theme_failure_storage
    ThemeFailureReason.SOURCE_URL_INVALID -> R.string.theme_failure_source_url_invalid
    ThemeFailureReason.SOURCE_DUPLICATE -> R.string.theme_failure_source_duplicate
    ThemeFailureReason.NOT_FOUND -> R.string.theme_failure_not_found
    ThemeFailureReason.UNKNOWN -> R.string.theme_failure_unknown
}

/** 本地文案 + 服务端或系统给出的原因（有时）。 */
@Composable
internal fun themeFailureText(error: Throwable): String {
    val failure = error as? ThemeStoreException
    val reason = failure?.reason ?: ThemeFailureReason.UNKNOWN
    val base = stringResource(reason.messageRes())
    val detail = (failure?.detail ?: error.takeIf { failure == null }?.message)?.trim()?.takeIf { it.isNotEmpty() }
    return if (detail == null) base else stringResource(R.string.theme_failure_with_detail, base, detail)
}

@StringRes
internal fun ThemePart.titleRes(): Int = when (this) {
    ThemePart.COLORS -> R.string.theme_part_colors
    ThemePart.DARK_MODE -> R.string.theme_part_dark_mode
    ThemePart.WALLPAPER -> R.string.theme_part_wallpaper
    ThemePart.PAGE_WALLPAPERS -> R.string.theme_part_page_wallpapers
    ThemePart.VIDEO -> R.string.theme_part_video
    ThemePart.FONT -> R.string.theme_part_font
    ThemePart.MUSIC -> R.string.theme_part_music
}

@StringRes
internal fun ThemePart.summaryRes(): Int = when (this) {
    ThemePart.COLORS -> R.string.theme_part_colors_summary
    ThemePart.DARK_MODE -> R.string.theme_part_dark_mode_summary
    ThemePart.WALLPAPER -> R.string.theme_part_wallpaper_summary
    ThemePart.PAGE_WALLPAPERS -> R.string.theme_part_page_wallpapers_summary
    ThemePart.VIDEO -> R.string.theme_part_video_summary
    ThemePart.FONT -> R.string.theme_part_font_summary
    ThemePart.MUSIC -> R.string.theme_part_music_summary
}

@StringRes
internal fun ThemeExtra.titleRes(): Int = when (this) {
    ThemeExtra.NAV_ICONS -> R.string.theme_extra_nav_icons
    ThemeExtra.MUSIC -> R.string.theme_extra_music
    ThemeExtra.SOUND_EFFECTS -> R.string.theme_extra_sound_effects
    ThemeExtra.HOME_LAYOUT -> R.string.theme_extra_home_layout
    ThemeExtra.CARD_ARTWORK -> R.string.theme_extra_card_artwork
    ThemeExtra.TITLE_IMAGE -> R.string.theme_extra_title_image
    ThemeExtra.LANGUAGE -> R.string.theme_extra_language
    ThemeExtra.APP_ICON -> R.string.theme_extra_app_icon
}

/** 按枚举顺序列出部分名称，用本地化的顿号 / 逗号连接。 */
@Composable
internal fun themePartsText(parts: Set<ThemePart>): String {
    val separator = stringResource(R.string.theme_list_separator)
    return ThemePart.entries.filter { it in parts }.map { stringResource(it.titleRes()) }.joinToString(separator)
}

@Composable
internal fun themeExtrasText(extras: Set<ThemeExtra>): String {
    val separator = stringResource(R.string.theme_list_separator)
    return ThemeExtra.entries.filter { it in extras }.map { stringResource(it.titleRes()) }.joinToString(separator)
}

/** 卡片与详情的状态文字；未下载时返回 null。 */
@Composable
internal fun StoreThemeStatus.label(): Pair<String, MapleTone>? = when (this) {
    StoreThemeStatus.NotDownloaded -> null
    StoreThemeStatus.Queued -> stringResource(R.string.theme_state_queued) to MapleTone.Neutral
    is StoreThemeStatus.Downloading -> downloadingText(percent) to MapleTone.Accent
    StoreThemeStatus.Verifying -> stringResource(R.string.theme_state_verifying) to MapleTone.Accent
    StoreThemeStatus.Installing -> stringResource(R.string.theme_state_installing) to MapleTone.Accent
    is StoreThemeStatus.Failed -> stringResource(R.string.theme_state_failed) to MapleTone.Danger
    is StoreThemeStatus.Downloaded -> stringResource(R.string.theme_state_downloaded) to MapleTone.Neutral
    is StoreThemeStatus.InUse -> stringResource(R.string.theme_state_in_use) to MapleTone.Positive
}

@Composable
internal fun downloadingText(percent: Int?): String = if (percent == null) {
    stringResource(R.string.theme_state_downloading_indeterminate)
} else {
    stringResource(R.string.theme_state_downloading, percent)
}

@Composable
internal fun formatThemeSize(bytes: Long?): String? {
    if (bytes == null || bytes <= 0L) return null
    return Formatter.formatShortFileSize(LocalContext.current, bytes)
}

/** 壁纸遮罩的数值说明：负值提亮、正值压暗、0 为原图。 */
@Composable
internal fun dimValueText(percent: Int): String = when {
    percent > 0 -> stringResource(R.string.theme_adjust_dim_darken, percent)
    percent < 0 -> stringResource(R.string.theme_adjust_dim_lighten, -percent)
    else -> stringResource(R.string.theme_adjust_dim_none)
}

/** “作者 · 版本 · 大小”，缺项省略。 */
@Composable
internal fun themeMetaLine(author: String, version: String, sizeBytes: Long?): String {
    val parts = buildList {
        add(author.trim().ifEmpty { stringResource(R.string.theme_author_unknown) })
        version.trim().takeIf { it.isNotEmpty() }?.let { add(stringResource(R.string.theme_detail_version, it)) }
        formatThemeSize(sizeBytes)?.let { add(it) }
    }
    return parts.joinToString(" · ")
}
