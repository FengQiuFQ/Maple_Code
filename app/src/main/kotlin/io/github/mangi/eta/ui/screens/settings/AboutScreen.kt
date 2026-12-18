package io.github.mangi.eta.ui.screens.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.BuildConfig
import io.github.mangi.eta.R
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.update.AppLatestRelease
import io.github.mangi.eta.data.update.AppUpdateInstaller
import io.github.mangi.eta.data.update.AppUpdateStage
import io.github.mangi.eta.data.update.AppUpdateState
import io.github.mangi.eta.data.update.AppUpdateStore
import io.github.mangi.eta.data.update.AppUpdateSource
import io.github.mangi.eta.ui.components.maple.T3UpdateDialog
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleBanner
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.MapleWordmark
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.animateMapleProgress
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.mapleDialogFadeIn
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.screens.account.rememberRetained
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 关于：品牌字标、版本、检查与安装更新、重新打开新手引导、Maple_AI 官网、联系支持、官方 Telegram 频道、开源许可与致谢。
 *
 * 更新状态只有一份，在应用级的 [AppUpdateStore]：这里的“检查更新”一行、更新弹窗与启动时的更新弹窗看到的是同一个状态，
 * 离开本页下载也不中断。未配置更新源时“检查更新”禁用并说明原因，不发起任何请求。
 */
@Composable
internal fun AboutScreen(
    context: Context,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val haptics = rememberMapleHaptics()
    val appVersionSummary = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
    val updateStore = remember(context) { AppUpdateStore.get(context) }
    val updateConfigured = updateStore.isConfigured
    val updateState by updateStore.state.collectAsStateWithLifecycle()
    val canInstall = rememberCanRequestInstalls()
    var showUpdate by remember { mutableStateOf(false) }
    var showTelegram by remember { mutableStateOf(false) }

    // 手动检查得到新版本时直接弹出更新弹窗；检查失败给拒绝触感，原因写在行下方。
    // Store 在 check() 里同步进入“检查中”，这里等它离开“检查中”再看结果。
    var awaitingCheck by remember { mutableStateOf(false) }
    LaunchedEffect(updateState, awaitingCheck) {
        if (!awaitingCheck || updateState == AppUpdateState.Checking) return@LaunchedEffect
        awaitingCheck = false
        when (updateState) {
            is AppUpdateState.Available, is AppUpdateState.Downloaded -> {
                haptics.confirm()
                showUpdate = true
            }
            is AppUpdateState.Failed -> haptics.reject()
            else -> Unit
        }
    }
    val release = updateState.release()

    ScaffoldPage(
        title = stringResource(R.string.maple_route_about),
        onBack = onBack,
        overlay = {
            AppUpdateDialog(
                show = showUpdate,
                store = updateStore,
                onDismiss = { showUpdate = false },
            )
            TelegramChannelDialog(
                show = showTelegram,
                onDismiss = { showTelegram = false },
            )
        },
    ) {
        item(key = "about_banner", contentType = "about_banner") {
            Box(
                modifier = mapleAnimateItem(
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = MapleDimens.PageHorizontal,
                            vertical = MapleDimens.CardContentPadding,
                        ),
                ),
                contentAlignment = Alignment.Center,
            ) {
                // 进入页面后揭幕，之后循环扫光。
                MapleBanner(wordmark = MapleWordmark.MapleCode, sweep = true)
            }
        }

        settingsGroup(
            key = "about_app",
            titleRes = R.string.maple_settings_about_group_app,
        ) {
            BasicComponent(
                title = stringResource(R.string.ui_about_version_title),
                summary = appVersionSummary,
                startAction = { SettingsIcon(Icons.Rounded.Info) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.ui_about_update_title),
                summary = when {
                    !updateConfigured -> stringResource(R.string.maple_settings_update_source_missing)
                    updateState is AppUpdateState.Downloading -> progressText(context, updateState as AppUpdateState.Downloading)
                    else -> null
                },
                icon = Icons.Rounded.SystemUpdate,
                enabled = updateConfigured && updateState != AppUpdateState.Checking,
                endActions = { UpdateStatusText(state = updateState) },
                onClick = {
                    // 有新版本（含下载中、待安装、失败可重试）时打开更新弹窗，否则重新检查。
                    if (release != null) {
                        showUpdate = true
                    } else {
                        awaitingCheck = true
                        updateStore.check()
                    }
                },
            )
            MapleInlineError(message = updateFailureText(updateState))
            // 安装包已下载但系统还不允许本应用安装：如实显示这一状态，点按打开系统开关页。
            MapleExpand(visible = updateState.needsInstall() && canInstall == false) {
                InstallPermissionRow()
            }
            MapleArrowPreference(
                title = stringResource(R.string.maple_onboarding_reopen),
                summary = stringResource(R.string.maple_onboarding_reopen_summary),
                icon = Icons.Rounded.Explore,
                onClick = { onNavigate(AppRoute.Onboarding) },
            )
        }

        settingsGroup(
            key = "about_links",
            titleRes = R.string.maple_settings_about_group_links,
        ) {
            MapleArrowPreference(
                title = stringResource(R.string.maple_settings_service_website),
                summary = MapleBrand.ACCOUNT_BASE_URL.removePrefix("https://"),
                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                onClick = { openUrl(context, MapleBrand.ACCOUNT_BASE_URL) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_settings_contact_support),
                icon = Icons.Rounded.Feedback,
                onClick = { openUrl(context, MapleBrand.SUPPORT_URL) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_settings_telegram_channel),
                summary = "@${MapleBrand.TELEGRAM_CHANNEL}",
                icon = Icons.AutoMirrored.Rounded.Send,
                onClick = { showTelegram = true },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_settings_view_source),
                summary = MapleBrand.SOURCE_URL.removePrefix("https://github.com/"),
                icon = Icons.Rounded.Code,
                onClick = { openUrl(context, MapleBrand.SOURCE_URL) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_route_licenses),
                icon = Icons.AutoMirrored.Rounded.Article,
                onClick = { onNavigate(AppRoute.OpenSourceLicenses) },
            )
        }

        settingsGroup(
            key = "about_acknowledgements",
            titleRes = R.string.maple_settings_about_group_acknowledgements,
        ) {
            MapleArrowPreference(
                title = stringResource(R.string.maple_settings_about_credit_eta),
                summary = stringResource(R.string.maple_settings_view_source),
                icon = Icons.Rounded.Code,
                onClick = { openUrl(context, MapleBrand.ETA_SOURCE_URL) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_settings_about_credit_dsh_go),
                summary = stringResource(R.string.maple_settings_view_source),
                icon = Icons.Rounded.Code,
                onClick = { openUrl(context, MapleBrand.DSH_GO_SOURCE_URL) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_virtual_credit),
                summary = stringResource(R.string.maple_virtual_credit_summary),
                icon = Icons.Rounded.Code,
                onClick = { openUrl(context, MapleBrand.WIRELESS_DEBUGGING_SOURCE_URL) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_artseek_credit),
                summary = stringResource(R.string.maple_artseek_license),
                icon = Icons.Rounded.Code,
                onClick = { openUrl(context, io.github.mangi.eta.agent.artseek.ArtseekRuntime.SOURCE_URL) },
            )
        }
    }
}

/** 当前状态对应的新版本；没有新版本（未检查、检查中、已是最新、检查失败）时为 null。 */
private fun AppUpdateState.release(): AppLatestRelease? = when (this) {
    is AppUpdateState.Available -> release
    is AppUpdateState.Downloading -> release
    is AppUpdateState.Downloaded -> release
    is AppUpdateState.Installing -> release
    is AppUpdateState.AwaitingConfirmation -> release
    is AppUpdateState.Failed -> release
    AppUpdateState.Idle, AppUpdateState.Checking, AppUpdateState.Latest -> null
}

/** 已有安装包、下一步是安装（含安装失败可重试）。 */
private fun AppUpdateState.needsInstall(): Boolean =
    this is AppUpdateState.Downloaded ||
        (this is AppUpdateState.Failed && stage == AppUpdateStage.Install && file != null)

private var cachedInstallPermission: Boolean? = null

/** “安装未知应用”是否已允许；首次与回到前台时都在 IO 查询 PackageManager。 */
@Composable
private fun rememberCanRequestInstalls(): Boolean? {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var allowed by remember { mutableStateOf(cachedInstallPermission) }
    LifecycleResumeEffect(context) {
        val query = scope.launch {
            val current = withContext(Dispatchers.IO) { AppUpdateInstaller.canRequestInstalls(context) }
            allowed = current
            cachedInstallPermission = current
        }
        onPauseOrDispose { query.cancel() }
    }
    return allowed
}

/** 打开本应用的“安装未知应用”开关页；打不开时返回系统给出的原因。 */
private fun openInstallPermission(context: Context): String? = try {
    context.startActivity(AppUpdateInstaller.unknownSourcesSettingsIntent(context))
    null
} catch (failure: ActivityNotFoundException) {
    failure.message?.takeIf { it.isNotBlank() } ?: failure.javaClass.simpleName
} catch (failure: SecurityException) {
    failure.message?.takeIf { it.isNotBlank() } ?: failure.javaClass.simpleName
}

@Composable
private fun InstallPermissionRow() {
    val context = LocalContext.current
    val resources = LocalResources.current
    val haptics = rememberMapleHaptics()
    var error by remember { mutableStateOf<String?>(null) }
    Column(modifier = Modifier.fillMaxWidth()) {
        MapleArrowPreference(
            title = stringResource(R.string.maple_update_permission_title),
            summary = stringResource(R.string.maple_update_permission_summary),
            icon = Icons.Rounded.InstallMobile,
            endActions = {
                StatusText(text = stringResource(R.string.maple_update_permission_off), tone = MapleTone.Warning)
            },
            onClick = {
                error = openInstallPermission(context)?.let {
                    resources.getString(R.string.maple_update_open_failed, it)
                }
                if (error != null) haptics.reject()
            },
        )
        MapleInlineError(message = error)
    }
}

private fun formatBytes(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

/** 下载进度：已下载 / 总大小；服务端没给长度时只写已下载的量。 */
private fun progressText(context: Context, state: AppUpdateState.Downloading): String =
    if (state.totalBytes > 0L) {
        context.getString(
            R.string.maple_update_progress,
            formatBytes(context, state.downloadedBytes),
            formatBytes(context, state.totalBytes),
        )
    } else {
        context.getString(R.string.maple_update_progress_unknown, formatBytes(context, state.downloadedBytes))
    }

/** 失败原因按失败的步骤说明；没有失败时为 null。 */
@Composable
private fun updateFailureText(state: AppUpdateState): String? {
    val failed = state as? AppUpdateState.Failed ?: return null
    return stringResource(
        when (failed.stage) {
            AppUpdateStage.Check -> R.string.maple_update_failed_check
            AppUpdateStage.Download -> R.string.maple_update_failed_download
            AppUpdateStage.Install -> R.string.maple_update_failed_install
        },
        failed.reason,
    )
}

@Composable
private fun UpdateStatusText(state: AppUpdateState) {
    val (text, tone) = when (state) {
        AppUpdateState.Idle -> "" to MapleTone.Neutral
        AppUpdateState.Checking -> stringResource(R.string.ui_about_update_checking) to MapleTone.Neutral
        AppUpdateState.Latest -> stringResource(R.string.ui_update_already_latest) to MapleTone.Positive
        is AppUpdateState.Available ->
            stringResource(R.string.maple_settings_update_new_version, state.release.version) to MapleTone.Accent
        is AppUpdateState.Downloading -> {
            val fraction = state.fraction
            if (fraction != null) {
                stringResource(R.string.maple_update_status_downloading, (fraction * PERCENT).toInt()) to MapleTone.Accent
            } else {
                stringResource(R.string.maple_update_status_downloading_unknown) to MapleTone.Accent
            }
        }
        is AppUpdateState.Downloaded -> stringResource(R.string.maple_update_status_ready) to MapleTone.Accent
        is AppUpdateState.Installing -> stringResource(R.string.maple_update_status_installing) to MapleTone.Accent
        is AppUpdateState.AwaitingConfirmation -> stringResource(R.string.maple_update_status_confirm) to MapleTone.Warning
        is AppUpdateState.Failed -> stringResource(
            when (state.stage) {
                AppUpdateStage.Check -> R.string.maple_settings_update_check_failed
                AppUpdateStage.Download -> R.string.maple_update_status_download_failed
                AppUpdateStage.Install -> R.string.maple_update_status_install_failed
            },
        ) to MapleTone.Danger
    }
    StatusText(text = text, tone = tone)
}

/** 更新弹窗里正文下方显示哪一块；同类状态之间不整体切换。 */
private enum class UpdatePanel { None, Progress, Permission, Installing, Confirm, Failure }

/**
 * 更新弹窗：关于页与启动时共用，状态都来自 [AppUpdateStore]。
 * 版本与大小、更新说明；下载中显示真实字节进度并可取消或转到后台；下载完成后安装，
 * 系统未允许安装时给出打开设置的入口；失败时写明原因并可重试。安装完成后系统会结束旧进程。
 */
@Composable
internal fun AppUpdateDialog(
    show: Boolean,
    store: AppUpdateStore,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val state by store.state.collectAsStateWithLifecycle()
    val t3Release = state.release()?.takeIf { it.source == AppUpdateSource.T3 }
    if (t3Release != null) {
        T3UpdateDialog(show = show, release = t3Release, currentVersion = store.currentVersion, onPostpone = onDismiss)
        return
    }
    val canInstall = rememberCanRequestInstalls()
    var openError by remember { mutableStateOf<String?>(null) }
    // 关闭动画期间保留最后一个版本，文字不会在淡出时消失。
    val release = rememberRetained(state.release())
    val visible = show && release != null && state.release() != null
    val currentDismiss by rememberUpdatedState(onDismiss)
    // 新版本不复存在（例如已是最新）时弹窗随之关闭。
    LaunchedEffect(show, state.release() == null) {
        if (show && state.release() == null) currentDismiss()
    }

    val panel = when {
        state is AppUpdateState.Downloading -> UpdatePanel.Progress
        state.needsInstall() && canInstall == false -> UpdatePanel.Permission
        state is AppUpdateState.Installing -> UpdatePanel.Installing
        state is AppUpdateState.AwaitingConfirmation -> UpdatePanel.Confirm
        state is AppUpdateState.Failed -> UpdatePanel.Failure
        else -> UpdatePanel.None
    }
    val summary = release?.let {
        val versions = stringResource(R.string.ui_update_available_message, it.version, store.currentVersion)
        val size = it.size?.let { bytes -> stringResource(R.string.maple_update_size, formatBytes(context, bytes)) }
        listOfNotNull(versions, size).joinToString("\n")
    }

    GlassDialog(
        show = visible,
        backdrop = currentGlassOverlayBackdrop(),
        // 与 T3 更新、公告一致：居中弹出并淡入。
        modifier = Modifier.mapleDialogFadeIn(visible),
        largeScreen = true,
        title = stringResource(R.string.ui_update_available_title),
        summary = summary,
        onDismissRequest = onDismiss,
        onDismissFinished = { openError = null },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val notes = release?.notes.orEmpty()
            if (notes.isNotBlank()) {
                Text(
                    text = stringResource(R.string.maple_update_whats_new),
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                // 更新说明原样展示；较长时在弹窗内滚动，按钮始终可见。
                Text(
                    text = notes,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = NOTES_MAX_HEIGHT)
                        .verticalScroll(rememberScrollState())
                        .padding(top = 4.dp),
                )
            }
            MapleCrossfade(
                state = panel,
                modifier = Modifier.fillMaxWidth(),
                transform = MapleMotion.StateSwap,
            ) { shown ->
                Column(modifier = Modifier.fillMaxWidth().padding(top = if (shown == UpdatePanel.None) 0.dp else 12.dp)) {
                    when (shown) {
                        UpdatePanel.None -> Unit
                        UpdatePanel.Progress -> DownloadProgress(state = state as? AppUpdateState.Downloading)
                        UpdatePanel.Permission -> DialogNotice(
                            text = stringResource(R.string.maple_update_permission_summary),
                            tone = MapleTone.Warning,
                            actionText = stringResource(R.string.maple_update_permission_action),
                            onAction = {
                                openError = openInstallPermission(context)?.let {
                                    resources.getString(R.string.maple_update_open_failed, it)
                                }
                            },
                        )
                        UpdatePanel.Installing -> MapleLoadingState(text = stringResource(R.string.maple_update_installing_summary))
                        UpdatePanel.Confirm -> DialogNotice(
                            text = stringResource(R.string.maple_update_confirm_summary),
                            tone = MapleTone.Neutral,
                        )
                        UpdatePanel.Failure -> DialogNotice(
                            text = updateFailureText(state).orEmpty(),
                            tone = MapleTone.Danger,
                        )
                    }
                }
            }
            MapleInlineError(message = openError)
            UpdateDialogActions(
                state = state,
                canInstall = canInstall == true,
                store = store,
                onDismiss = onDismiss,
                onOpenError = { openError = it },
                modifier = Modifier.padding(top = MapleDimens.GroupSpacing),
            )
        }
    }
}

@Composable
private fun DownloadProgress(state: AppUpdateState.Downloading?) {
    val context = LocalContext.current
    val fraction = state?.fraction
    val shown by animateMapleProgress(fraction ?: 0f)
    Column(modifier = Modifier.fillMaxWidth()) {
        // 总大小未知时用不确定进度条，不画假的百分比。
        if (fraction != null) {
            LinearProgressIndicator(progress = { shown }, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), progress = null)
        }
        Text(
            text = state?.let { progressText(context, it) }.orEmpty(),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun DialogNotice(
    text: String,
    tone: MapleTone,
    actionText: String? = null,
    onAction: () -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.body2,
            color = if (tone == MapleTone.Neutral) MiuixTheme.colorScheme.onSurfaceVariantSummary else tone.color(),
        )
        if (actionText != null) {
            MapleInlineButton(
                text = actionText,
                onClick = onAction,
                primary = true,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/** 弹窗底部两个按钮：左边是“稍后 / 取消下载”，右边是当前状态下唯一的下一步。 */
@Composable
private fun UpdateDialogActions(
    state: AppUpdateState,
    canInstall: Boolean,
    store: AppUpdateStore,
    onDismiss: () -> Unit,
    onOpenError: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val later = stringResource(R.string.maple_update_later)
    val install = stringResource(R.string.maple_update_install)
    when (state) {
        is AppUpdateState.Downloading -> DialogActions(
            confirmText = stringResource(R.string.maple_update_background),
            cancelText = stringResource(R.string.maple_update_cancel_download),
            onCancel = store::cancelDownload,
            onConfirm = onDismiss,
            modifier = modifier,
        )
        is AppUpdateState.Downloaded -> DialogActions(
            confirmText = install,
            cancelText = later,
            confirmEnabled = canInstall,
            onCancel = onDismiss,
            onConfirm = store::install,
            modifier = modifier,
        )
        is AppUpdateState.Installing -> DialogActions(
            confirmText = install,
            cancelText = later,
            confirmEnabled = false,
            onCancel = onDismiss,
            onConfirm = {},
            modifier = modifier,
        )
        is AppUpdateState.AwaitingConfirmation -> DialogActions(
            confirmText = stringResource(R.string.maple_update_open_confirmation),
            cancelText = later,
            onCancel = onDismiss,
            onConfirm = {
                onOpenError(
                    store.openConfirmation(context)?.let { resources.getString(R.string.maple_update_open_failed, it) },
                )
            },
            modifier = modifier,
        )
        is AppUpdateState.Failed -> when (state.stage) {
            AppUpdateStage.Install -> DialogActions(
                confirmText = stringResource(R.string.maple_update_retry_install),
                cancelText = later,
                confirmEnabled = canInstall,
                onCancel = onDismiss,
                onConfirm = store::install,
                modifier = modifier,
            )
            AppUpdateStage.Download -> DialogActions(
                confirmText = stringResource(R.string.maple_update_retry_download),
                cancelText = later,
                onCancel = onDismiss,
                onConfirm = store::download,
                modifier = modifier,
            )
            AppUpdateStage.Check -> DialogActions(
                confirmText = stringResource(R.string.maple_action_retry),
                cancelText = later,
                onCancel = onDismiss,
                onConfirm = store::check,
                modifier = modifier,
            )
        }
        else -> DialogActions(
            confirmText = stringResource(R.string.ui_update_go_download),
            cancelText = later,
            confirmEnabled = state is AppUpdateState.Available,
            onCancel = onDismiss,
            onConfirm = store::download,
            modifier = modifier,
        )
    }
}

private const val PERCENT = 100
private val NOTES_MAX_HEIGHT = 200.dp
