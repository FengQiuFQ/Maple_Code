package io.github.mangi.eta.ui.screens.settings.theme

import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.theme.InstalledTheme
import io.github.mangi.eta.data.theme.StoreTheme
import io.github.mangi.eta.data.theme.ThemePackageFormat
import io.github.mangi.eta.data.theme.ThemeStoreService
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleRowIconButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.maplePressScale
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.theme.rememberThemeBitmap
import java.io.File
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 商店预览解码的长边像素：卡片与详情共用同一份缓存。 */
internal const val ThemePreviewMaxPx = 720

/** FinaSU 预览是竖版整屏截图，SukiSU 预览是 16:9 横图。 */
internal const val PortraitPreviewAspect = 9f / 16f
internal const val LandscapePreviewAspect = 16f / 9f

/** 已下载列表与“当前主题”行的缩略图。 */
internal val ThemeThumbnailSize: Dp = 44.dp
private val ThemeThumbnailCorner: Dp = 10.dp

/** 商店预览图的本地文件；服务端失败时为 null，界面显示占位。 */
@Composable
internal fun rememberStorePreviewFile(service: ThemeStoreService, url: String?): File? {
    val file by produceState<File?>(initialValue = null, service, url) {
        value = url?.let { service.previewFile(it) }
    }
    return file
}

/**
 * 主题预览图：按容器裁剪铺满，[alignment] 决定裁剪时保留哪一侧（竖版截图保留顶部）。
 * 解码完成前显示占位色块，完成后淡入。
 */
@Composable
internal fun ThemePreviewImage(
    file: File?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.TopCenter,
    maxDimension: Int = ThemePreviewMaxPx,
    contentVersion: Long = 0L,
) {
    val bitmap = rememberThemeBitmap(file, maxDimension, contentVersion)
    Box(modifier = modifier.background(MiuixTheme.colorScheme.surfaceContainerHigh)) {
        MapleCrossfade(
            state = bitmap,
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) { shown ->
            if (shown != null) {
                Image(
                    bitmap = shown,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    alignment = alignment,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Wallpaper,
                        contentDescription = null,
                        modifier = Modifier.size(MapleDimens.IconSize),
                        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
    }
}

/** 列表行首的小缩略图。 */
@Composable
internal fun ThemeThumbnail(file: File?, modifier: Modifier = Modifier, contentVersion: Long = 0L) {
    ThemePreviewImage(
        file = file,
        contentDescription = null,
        maxDimension = 160,
        contentVersion = contentVersion,
        modifier = modifier
            .padding(end = MapleDimens.IconEndPadding)
            .size(ThemeThumbnailSize)
            .squircleClip(ThemeThumbnailCorner),
    )
}

/**
 * 在线目录的一张主题卡：预览、名称、作者与状态行。竖版预览裁剪保留顶部；
 * 整张卡可点按，按下轻微下沉。
 */
@Composable
internal fun StoreThemeCard(
    theme: StoreTheme,
    status: StoreThemeStatus,
    previewFile: File?,
    portrait: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMapleHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val corner = CardDefaults.CornerRadius
    Column(
        modifier = modifier
            .maplePressScale(interactionSource)
            .squircleClip(corner)
            .background(MiuixTheme.colorScheme.surfaceContainer)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
            ) {
                haptics.click()
                onClick()
            },
    ) {
        ThemePreviewImage(
            file = previewFile,
            contentDescription = theme.name,
            alignment = if (portrait) Alignment.TopCenter else Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(if (portrait) PortraitPreviewAspect else LandscapePreviewAspect),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MapleDimens.PageHorizontal, vertical = MapleDimens.IconEndPadding),
        ) {
            Text(
                text = theme.name,
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = theme.author.ifBlank { stringResource(R.string.theme_author_unknown) },
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // 状态行固定占一行，同一排卡片高度一致；未下载时显示版本或大小。
            val label = status.label()
            val fallback = listOfNotNull(
                theme.version.trim().takeIf { it.isNotEmpty() }?.let { stringResource(R.string.theme_detail_version, it) },
                formatThemeSize(theme.sizeBytes),
            ).joinToString(" · ").ifEmpty { " " }
            StatusText(
                text = label?.first ?: fallback,
                tone = label?.second ?: MapleTone.Neutral,
            )
        }
    }
}

/** 一排主题卡；不足一排时用空位补齐，保持列宽一致。 */
@Composable
internal fun <T> ThemeCardRow(
    items: List<T>,
    columns: Int,
    modifier: Modifier = Modifier,
    cell: @Composable (item: T, cellModifier: Modifier) -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.PageHorizontal)
            .padding(bottom = MapleDimens.GroupSpacing),
        horizontalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing),
        verticalAlignment = Alignment.Top,
    ) {
        for (index in 0 until columns) {
            val item = items.getOrNull(index)
            if (item != null) cell(item, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
        }
    }
}

/** 已下载主题的一行：缩略图、名称、作者与大小；行尾是状态或“应用”，以及删除。 */
@Composable
internal fun InstalledThemeRow(
    theme: InstalledTheme,
    inUse: Boolean,
    onOpen: () -> Unit,
    onApply: () -> Unit,
    onDelete: () -> Unit,
) {
    val haptics = rememberMapleHaptics()
    val manifest = theme.manifest
    BasicComponent(
        title = manifest.name,
        summary = themeMetaLine(manifest.author, manifest.version, theme.sizeBytes),
        startAction = { ThemeThumbnail(theme.previewFile, contentVersion = manifest.installedAt) },
        endActions = {
            if (inUse) {
                StatusText(text = stringResource(R.string.theme_state_in_use), tone = MapleTone.Positive)
            } else {
                MapleInlineButton(
                    text = stringResource(R.string.theme_action_apply_short),
                    onClick = onApply,
                    primary = true,
                )
            }
            MapleRowIconButton(
                icon = Icons.Rounded.Delete,
                contentDescription = stringResource(R.string.theme_action_delete),
                onClick = onDelete,
            )
        },
        onClick = {
            haptics.click()
            onOpen()
        },
    )
}

/** 包格式决定预览比例：FinaSU 竖版，SukiSU 横版。 */
internal val ThemePackageFormat.portraitPreview: Boolean
    get() = this == ThemePackageFormat.FINASU

/**
 * 弹窗、面板收起动画期间继续显示最后一个非空值，避免内容在退场时突然清空。
 */
@Composable
internal fun <T : Any> rememberRetained(value: T?): T? {
    val last = remember { mutableStateOf(value) }
    SideEffect {
        if (value != null) last.value = value
    }
    return value ?: last.value
}
