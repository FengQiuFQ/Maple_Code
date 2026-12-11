package io.github.mangi.eta.ui.components.maple

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.data.t3.T3Repository
import io.github.mangi.eta.data.update.AppLatestRelease
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.screens.account.rememberRetained
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun T3StartupDialogs(repository: T3Repository, suppressNotice: Boolean) {
    val access by repository.access.collectAsStateWithLifecycle()
    val notice by repository.notice.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    val message = access.blockedMessage
    T3BrandDialog(
        show = message != null,
        title = stringResource(R.string.maple_t3_account_disabled),
        onDismissRequest = {},
        confirmText = stringResource(R.string.maple_t3_exit),
        onConfirm = { activity?.finishAndRemoveTask() },
    ) {
        DialogBody(message.orEmpty())
    }
    val retainedNotice = io.github.mangi.eta.ui.screens.account.rememberRetained(notice)
    T3BrandDialog(
        show = message == null && !suppressNotice && notice != null,
        title = stringResource(R.string.maple_t3_notice_title, stringResource(R.string.maple_brand_app_name)),
        onDismissRequest = { notice?.let(repository::consumeNotice) },
        confirmText = stringResource(R.string.action_confirm),
        onConfirm = { notice?.let(repository::consumeNotice) },
    ) {
        DialogBody(retainedNotice.orEmpty())
    }
}

@Composable
internal fun T3UpdateDialog(
    show: Boolean,
    release: AppLatestRelease,
    currentVersion: String,
    onPostpone: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val resources = LocalResources.current
    var error by remember(release.url) { mutableStateOf<String?>(null) }
    // 强制更新（远程变量 StrongUpdate 为 1，或没有取到）：只有“立即更新”，返回键与点空白处都关不掉。
    // 不强制（0 或其他值）：下方多一个“下次再说”，返回键与点空白处同样算下次再说。
    val optional = !release.mandatory
    T3BrandDialog(
        show = show,
        title = stringResource(R.string.maple_t3_update_title, stringResource(R.string.maple_brand_app_name)),
        onDismissRequest = if (optional) onPostpone else ({}),
        secondaryText = if (optional) stringResource(R.string.maple_t3_update_later) else null,
        onSecondary = onPostpone,
        confirmText = stringResource(R.string.maple_t3_update_now),
        onConfirm = {
            runCatching { uriHandler.openUri(release.url) }
                .onFailure { error = resources.getString(R.string.maple_update_open_failed, it.message.orEmpty()) }
        },
    ) {
        Card(modifier = Modifier.fillMaxWidth().testTag("t3-version-card")) {
            Row(modifier = Modifier.padding(MapleDimens.CardContentPadding), verticalAlignment = Alignment.CenterVertically) {
                VersionCell(stringResource(R.string.maple_t3_current_label), currentVersion, Modifier.weight(1f))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = MapleDimens.IconEndPadding).size(MapleDimens.ButtonIconSize),
                )
                VersionCell(stringResource(R.string.maple_t3_latest_label), release.version, Modifier.weight(1f), latest = true)
            }
        }
        if (release.notes.isNotBlank()) DialogBody(release.notes)
        MapleInlineError(message = error)
    }
}

@Composable
private fun DialogBody(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun T3BrandDialog(
    show: Boolean,
    title: String,
    onDismissRequest: () -> Unit,
    confirmText: String,
    onConfirm: () -> Unit,
    secondaryText: String? = null,
    onSecondary: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    // 公告、停用与更新这类通知居中弹出（缩放淡入），不贴底。
    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        modifier = Modifier.mapleDialogFadeIn(show),
        largeScreen = true,
        onDismissRequest = onDismissRequest,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing),
            ) {
                MapleBanner(wordmark = MapleWordmark.MapleCode)
                Text(text = title, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                content()
            }
            FullWidthDialogAction(confirmText, onConfirm)
            // 与 Maple 检测一致：次要操作（如“下次再说”）整行放在主按钮下方；收起时保留文字直到动画结束。
            val shownSecondary = rememberRetained(secondaryText)
            MapleExpand(visible = secondaryText != null) {
                FullWidthDialogAction(shownSecondary.orEmpty(), onSecondary, role = GlassDialogButtonRole.Normal)
            }
        }
    }
}

@Composable
private fun VersionCell(label: String, value: String, modifier: Modifier, latest: Boolean = false) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = label, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Text(
            text = value,
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            color = if (latest) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun FullWidthDialogAction(
    text: String,
    onClick: () -> Unit,
    role: GlassDialogButtonRole = GlassDialogButtonRole.Primary,
) {
    val haptics = rememberMapleHaptics()
    GlassDialogButton(
        onClick = { haptics.click(); onClick() },
        role = role,
        modifier = Modifier.fillMaxWidth().padding(top = MapleDimens.GroupSpacing).heightIn(min = MapleDimens.ButtonHeight),
    ) { Text(text = text, style = MiuixTheme.textStyles.button) }
}
