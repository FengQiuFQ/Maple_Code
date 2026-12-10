package io.github.mangi.eta.ui.screens.settings.theme

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.theme.InstalledTheme
import io.github.mangi.eta.data.theme.StoreTheme
import io.github.mangi.eta.data.theme.ThemeCatalogDialect
import io.github.mangi.eta.data.theme.ThemeStoreService
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.animateMapleProgress
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 详情页竖版预览的高度上限，横版预览按宽度铺满。 */
private val DetailPortraitPreviewHeight: Dp = 360.dp
private val DetailScreenshotHeight: Dp = 220.dp
private val DetailPreviewCorner: Dp = 16.dp

/** 详情面板展示的对象：商店条目或已安装主题。 */
internal sealed interface ThemeDetailTarget {
    /** [theme] 是打开时的条目；目录刷新后按 key 取最新的，找不到时沿用它。 */
    data class Store(val theme: StoreTheme) : ThemeDetailTarget

    data class Installed(val theme: InstalledTheme) : ThemeDetailTarget
}

/** 详情面板的动作；面板本身不调用服务，只把用户的选择交回商店页。 */
internal class ThemeDetailActions(
    val onDownload: (StoreTheme) -> Unit,
    val onCancelDownload: (StoreTheme) -> Unit,
    val onRetryDownload: (StoreTheme) -> Unit,
    val onApply: (InstalledTheme) -> Unit,
    val onDelete: (InstalledTheme) -> Unit,
)

/**
 * 主题详情：大图预览（SukiSU 另有截图）、名称、作者 · 版本 · 大小、简介、标签、许可、更新说明；
 * 已安装时列出包含与未应用的内容。动作随真实状态变化：下载（进度、取消）、失败重试、应用、删除。
 */
@Composable
internal fun ThemeDetailSheet(
    show: Boolean,
    storeTheme: StoreTheme?,
    installed: InstalledTheme?,
    status: StoreThemeStatus?,
    dialect: ThemeCatalogDialect?,
    service: ThemeStoreService,
    actions: ThemeDetailActions,
    onDismiss: () -> Unit,
    onDismissFinished: () -> Unit,
) {
    val maxHeight = rememberThemeSheetMaxHeight()
    val title = storeTheme?.name ?: installed?.manifest?.name
    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
        title = title,
        onDismissRequest = onDismiss,
        onDismissFinished = onDismissFinished,
        insideMargin = DpSize(0.dp, 0.dp),
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(top = contentPadding.calculateTopPadding())
                .navigationBarsPadding()
                .padding(bottom = MapleDimens.CardContentPadding),
        ) {
            if (storeTheme != null || installed != null) {
                val portrait = if (storeTheme != null) {
                    dialect != ThemeCatalogDialect.SUKISU
                } else {
                    installed?.manifest?.format?.portraitPreview ?: true
                }
                val previewFile = if (storeTheme != null) {
                    rememberStorePreviewFile(service, storeTheme.previewUrl) ?: installed?.previewFile
                } else {
                    installed?.previewFile
                }
                DetailPreview(
                    file = previewFile,
                    name = title.orEmpty(),
                    portrait = portrait,
                    contentVersion = installed?.manifest?.installedAt ?: 0L,
                )
                if (storeTheme != null && storeTheme.screenshotUrls.isNotEmpty()) {
                    SmallTitle(text = stringResource(R.string.theme_detail_screenshots))
                    Screenshots(service = service, urls = storeTheme.screenshotUrls, name = storeTheme.name)
                }
                DetailInfo(storeTheme = storeTheme, installed = installed, status = status)
                if (installed != null) {
                    DetailContents(installed)
                }
                DetailActions(storeTheme = storeTheme, installed = installed, status = status, actions = actions)
            }
        }
    }
}

@Composable
private fun DetailPreview(file: java.io.File?, name: String, portrait: Boolean, contentVersion: Long) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.PageHorizontal)
            .padding(bottom = MapleDimens.GroupSpacing),
        contentAlignment = Alignment.Center,
    ) {
        val shape = if (portrait) {
            Modifier
                .height(DetailPortraitPreviewHeight)
                .aspectRatio(PortraitPreviewAspect)
        } else {
            Modifier
                .fillMaxWidth()
                .aspectRatio(LandscapePreviewAspect)
        }
        ThemePreviewImage(
            file = file,
            contentDescription = name,
            alignment = if (portrait) Alignment.TopCenter else Alignment.Center,
            maxDimension = ThemePreviewMaxPx,
            contentVersion = contentVersion,
            modifier = shape.squircleClip(DetailPreviewCorner),
        )
    }
}

@Composable
private fun Screenshots(service: ThemeStoreService, urls: List<String>, name: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = MapleDimens.PageHorizontal)
            .padding(bottom = MapleDimens.GroupSpacing),
        horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
    ) {
        urls.forEach { url ->
            val file = rememberStorePreviewFile(service, url)
            ThemePreviewImage(
                file = file,
                contentDescription = name,
                modifier = Modifier
                    .height(DetailScreenshotHeight)
                    .aspectRatio(PortraitPreviewAspect)
                    .squircleClip(DetailPreviewCorner),
            )
        }
    }
}

@Composable
private fun DetailInfo(storeTheme: StoreTheme?, installed: InstalledTheme?, status: StoreThemeStatus?) {
    val manifest = installed?.manifest
    val author = storeTheme?.author ?: manifest?.author.orEmpty()
    val version = storeTheme?.version ?: manifest?.version.orEmpty()
    val size = storeTheme?.sizeBytes ?: installed?.sizeBytes
    val description = (storeTheme?.description ?: manifest?.description).orEmpty().trim()
    SettingsGroupCard {
        BasicComponent(
            title = themeMetaLine(author, version, size),
            summary = when {
                storeTheme == null && manifest?.sourceId == null -> stringResource(R.string.theme_detail_imported)
                else -> storeTheme?.downloads?.takeIf { it > 0 }?.let { count ->
                    pluralStringResource(
                        R.plurals.theme_detail_download_count,
                        count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                        count,
                    )
                }
            },
            endActions = {
                val label = status?.label()
                if (label != null) StatusText(text = label.first, tone = label.second)
            },
        )
        if (description.isNotEmpty()) {
            Text(
                text = description,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MapleDimens.CardContentPadding)
                    .padding(bottom = MapleDimens.CardContentPadding),
            )
        }
        val tags = storeTheme?.tags.orEmpty().filter { it.isNotBlank() }
        if (tags.isNotEmpty()) {
            BasicComponent(
                title = stringResource(R.string.theme_detail_tags),
                summary = tags.joinToString(stringResource(R.string.theme_list_separator)),
            )
        }
        storeTheme?.license?.trim()?.takeIf { it.isNotEmpty() }?.let { license ->
            BasicComponent(title = stringResource(R.string.theme_detail_license), summary = license)
        }
        storeTheme?.updatedAt?.trim()?.takeIf { it.isNotEmpty() }?.let { updated ->
            BasicComponent(title = stringResource(R.string.theme_detail_updated), summary = updated)
        }
        storeTheme?.changelog?.trim()?.takeIf { it.isNotEmpty() }?.let { changelog ->
            BasicComponent(title = stringResource(R.string.theme_detail_changelog), summary = changelog)
        }
    }
}

/** 已安装主题包含哪些部分、哪些内容在 Maple_Code 里没有对应位置。 */
@Composable
private fun DetailContents(installed: InstalledTheme) {
    val manifest = installed.manifest
    SmallTitle(text = stringResource(R.string.theme_detail_contents))
    SettingsGroupCard {
        BasicComponent(
            title = stringResource(R.string.theme_detail_contains),
            summary = themePartsText(manifest.parts).ifEmpty { stringResource(R.string.theme_detail_contains_none) },
        )
        if (manifest.extras.isNotEmpty()) {
            BasicComponent(
                title = stringResource(R.string.theme_detail_not_applied, themeExtrasText(manifest.extras)),
            )
        }
    }
}

@Composable
private fun DetailActions(
    storeTheme: StoreTheme?,
    installed: InstalledTheme?,
    status: StoreThemeStatus?,
    actions: ThemeDetailActions,
) {
    // 动作区随状态切换：下载 → 进度 → 完成后应用 / 删除；失败时给原因与重试。
    val stage = when {
        status is StoreThemeStatus.Failed -> DetailStage.FAILED
        status?.isBusy == true -> DetailStage.DOWNLOADING
        installed != null -> DetailStage.INSTALLED
        storeTheme != null -> DetailStage.NOT_DOWNLOADED
        else -> DetailStage.NONE
    }
    MapleCrossfade(
        state = stage,
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter,
        transform = MapleMotion.StateSwap,
    ) { shown ->
        when (shown) {
            DetailStage.NONE -> Unit
            DetailStage.NOT_DOWNLOADED -> SettingsGroupCard {
                MapleActionRow(
                    text = stringResource(R.string.theme_action_download),
                    icon = Icons.Rounded.Download,
                    primary = true,
                    onClick = { storeTheme?.let(actions.onDownload) },
                )
            }
            DetailStage.DOWNLOADING -> SettingsGroupCard {
                DownloadProgress(status)
                MapleActionRow(
                    text = stringResource(R.string.theme_action_cancel_download),
                    icon = Icons.Rounded.Close,
                    enabled = status is StoreThemeStatus.Queued || status is StoreThemeStatus.Downloading,
                    onClick = { storeTheme?.let(actions.onCancelDownload) },
                )
            }
            DetailStage.FAILED -> SettingsGroupCard {
                val failure = (status as? StoreThemeStatus.Failed)?.failure
                MapleErrorState(
                    title = stringResource(R.string.theme_state_failed),
                    message = failure?.let { themeFailureText(it) }.orEmpty(),
                    onAction = { storeTheme?.let(actions.onRetryDownload) },
                )
            }
            DetailStage.INSTALLED -> SettingsGroupCard {
                MapleActionRow(
                    text = stringResource(R.string.theme_action_apply),
                    icon = Icons.Rounded.Palette,
                    primary = true,
                    onClick = { installed?.let(actions.onApply) },
                )
                MapleActionRow(
                    text = stringResource(R.string.theme_action_delete),
                    icon = Icons.Rounded.Delete,
                    destructive = true,
                    onClick = { installed?.let(actions.onDelete) },
                )
            }
        }
    }
}

private enum class DetailStage { NONE, NOT_DOWNLOADED, DOWNLOADING, FAILED, INSTALLED }

@Composable
private fun DownloadProgress(status: StoreThemeStatus?) {
    val fraction = (status as? StoreThemeStatus.Downloading)?.fraction
    val label = when (status) {
        is StoreThemeStatus.Downloading -> downloadingText(status.percent)
        else -> status?.label()?.first.orEmpty()
    }
    val progress by animateMapleProgress(fraction ?: 0f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.CardContentPadding)
            .padding(top = MapleDimens.CardContentPadding, bottom = MapleDimens.IconEndPadding),
        verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
    ) {
        StatusText(text = label, tone = MapleTone.Accent)
        // 总大小未知、校验与安装阶段没有可量化的进度，用不定进度条。
        if (fraction != null) {
            LinearProgressIndicator(progress = progress, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(progress = null, modifier = Modifier.fillMaxWidth())
        }
    }
}
