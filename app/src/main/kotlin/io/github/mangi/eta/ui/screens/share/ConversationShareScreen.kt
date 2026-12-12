package io.github.mangi.eta.ui.screens.share

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.share.ConversationShareCodec
import io.github.mangi.eta.data.share.MapleAppResult
import io.github.mangi.eta.data.share.MapleShareLink
import io.github.mangi.eta.data.share.MapleShareLinkClient
import io.github.mangi.eta.data.share.SharedChatDocument
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.glass.GlassDialog

private sealed interface LinkListState {
    data object Loading : LinkListState
    data object SignedOut : LinkListState
    data class Unavailable(val reason: String?) : LinkListState
    data class Failed(val message: String) : LinkListState
    data class Loaded(val links: List<MapleShareLink>) : LinkListState
}

/** 会话分享：导入别人分享的会话文件；管理在 Maple_AI 上发布的分享链接。 */
@Composable
internal fun ConversationShareScreen(
    onBack: () -> Unit,
    onImport: (SharedChatDocument) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var importError by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<SharedChatDocument?>(null) }
    var retainedImport by remember { mutableStateOf<SharedChatDocument?>(null) }
    if (pendingImport != null) retainedImport = pendingImport
    var linkState by remember { mutableStateOf<LinkListState>(LinkListState.Loading) }
    var reload by remember { mutableIntStateOf(0) }
    var revokeTarget by remember { mutableStateOf<MapleShareLink?>(null) }
    var retainedRevoke by remember { mutableStateOf<MapleShareLink?>(null) }
    if (revokeTarget != null) retainedRevoke = revokeTarget
    var revokeError by remember { mutableStateOf<String?>(null) }
    var revoking by remember { mutableStateOf(false) }

    LaunchedEffect(reload) {
        linkState = LinkListState.Loading
        linkState = when (val result = withContext(Dispatchers.IO) { MapleShareLinkClient.list() }) {
            is MapleAppResult.Success -> LinkListState.Loaded(result.value)
            MapleAppResult.SignedOut -> LinkListState.SignedOut
            is MapleAppResult.Unavailable -> LinkListState.Unavailable(result.reason)
            is MapleAppResult.Failure -> LinkListState.Failed(result.message)
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            importError = null
            try {
                val text = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: error(resources.getString(R.string.data_transfer_open_failed))
                    stream.use { it.readBytes().toString(Charsets.UTF_8) }
                }
                withContext(Dispatchers.Default) { ConversationShareCodec.parse(text) }
                    .onSuccess { pendingImport = it }
                    .onFailure {
                        haptics.reject()
                        importError = resources.getString(R.string.data_share_import_invalid, it.message ?: it.javaClass.simpleName)
                    }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                haptics.reject()
                importError = failure.message ?: failure.javaClass.simpleName
            }
        }
    }

    ScaffoldPage(title = stringResource(R.string.data_share_route_title), onBack = onBack) {
        settingsGroup(key = "share_import", titleRes = R.string.data_share_import_group) {
            MapleArrowPreference(
                title = stringResource(R.string.data_share_import),
                summary = stringResource(R.string.data_share_import_summary),
                icon = Icons.Rounded.FileOpen,
                onClick = { picker.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) },
            )
            MapleInlineError(message = importError)
        }
        settingsGroup(key = "share_links", titleRes = R.string.data_share_links_group) {
            when (val state = linkState) {
                LinkListState.Loading -> MapleLoadingState(text = stringResource(R.string.maple_state_loading))
                LinkListState.SignedOut -> ListEmptyState(
                    title = stringResource(R.string.data_share_link_signed_out),
                    icon = Icons.Rounded.Link,
                )
                is LinkListState.Unavailable -> ListEmptyState(
                    title = stringResource(R.string.data_share_link_unavailable),
                    summary = state.reason,
                    icon = Icons.Rounded.Link,
                )
                is LinkListState.Failed -> MapleErrorState(
                    message = state.message,
                    actionText = stringResource(R.string.maple_action_retry),
                    onAction = { reload += 1 },
                )
                is LinkListState.Loaded -> if (state.links.isEmpty()) {
                    ListEmptyState(title = stringResource(R.string.data_share_links_empty), icon = Icons.Rounded.Link)
                } else {
                    state.links.forEach { link ->
                        val expires = if (link.expiresAt <= 0L) {
                            stringResource(R.string.data_share_expiry_never)
                        } else {
                            stringResource(
                                R.string.data_share_link_expires,
                                DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(link.expiresAt * 1000)),
                            )
                        }
                        BasicComponent(
                            title = link.title.ifBlank { link.url },
                            summary = listOf(link.url, expires, stringResource(R.string.data_share_link_views, link.views))
                                .joinToString(" · "),
                            onClick = {
                                haptics.click()
                                revokeError = null
                                revokeTarget = link
                            },
                        )
                    }
                }
            }
        }
    }

    val importDoc = pendingImport ?: retainedImport
    GlassDialog(
        show = pendingImport != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.data_share_import_confirm_title),
        summary = importDoc?.let {
            stringResource(
                R.string.data_share_import_confirm_summary,
                it.title.ifBlank { stringResource(R.string.data_share_import_default_title) },
                it.messages.size,
            )
        },
        onDismissRequest = { pendingImport = null },
        onDismissFinished = { if (pendingImport == null) retainedImport = null },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.data_share_import_confirm),
            onCancel = { pendingImport = null },
            onConfirm = {
                val document = pendingImport ?: return@DialogActions
                pendingImport = null
                haptics.confirm()
                onImport(document)
            },
        )
    }

    val activeRevoke = revokeTarget ?: retainedRevoke
    GlassDialog(
        show = revokeTarget != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = activeRevoke?.title?.ifBlank { activeRevoke.url },
        summary = activeRevoke?.url,
        onDismissRequest = { if (!revoking) revokeTarget = null },
        onDismissFinished = { if (revokeTarget == null) retainedRevoke = null },
    ) {
        androidx.compose.foundation.layout.Column(
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
        ) {
        MapleInlineError(message = revokeError)
        io.github.mangi.eta.ui.components.maple.MapleSecondaryButton(
            text = stringResource(R.string.maple_action_copy),
            onClick = {
                activeRevoke?.let {
                    @Suppress("DEPRECATION")
                    clipboard.setText(AnnotatedString(it.url))
                }
                revokeTarget = null
            },
        )
        DialogActions(
            confirmText = stringResource(R.string.data_share_link_revoke),
            destructive = true,
            confirmEnabled = !revoking,
            cancelEnabled = !revoking,
            onCancel = { revokeTarget = null },
            onConfirm = {
                val target = revokeTarget ?: return@DialogActions
                scope.launch {
                    revoking = true
                    when (val result = withContext(Dispatchers.IO) { MapleShareLinkClient.revoke(target.id) }) {
                        is MapleAppResult.Success -> {
                            revokeTarget = null
                            reload += 1
                        }
                        is MapleAppResult.Failure -> revokeError = result.message
                        MapleAppResult.SignedOut -> revokeError = resources.getString(R.string.data_share_link_signed_out)
                        is MapleAppResult.Unavailable -> revokeError = result.reason ?: resources.getString(R.string.data_share_link_unavailable)
                    }
                    revoking = false
                }
            },
        )
        }
    }
}
