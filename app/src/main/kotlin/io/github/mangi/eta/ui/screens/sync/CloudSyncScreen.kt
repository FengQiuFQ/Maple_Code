package io.github.mangi.eta.ui.screens.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Key
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.data.sync.CloudSyncRepository
import io.github.mangi.eta.data.sync.CloudSyncState
import io.github.mangi.eta.data.sync.ConversationSyncAccess
import io.github.mangi.eta.data.sync.effectiveQuotaBytes
import io.github.mangi.eta.data.sync.SyncKinds
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.SecureTextField
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 云同步：服务端未提供时如实显示；可用时设置或输入同步口令、立即同步、清空云端。 */
@Composable
internal fun CloudSyncScreen(access: ConversationSyncAccess, onBack: () -> Unit, onOpenAccount: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val state by CloudSyncRepository.state.collectAsStateWithLifecycle()
    var includeKeys by remember { mutableStateOf(false) }
    var includeKeysRevision by remember { mutableIntStateOf(0) }
    val preferenceWrites = remember { Mutex() }
    var showUnlock by remember { mutableStateOf(false) }
    var unlockError by remember { mutableStateOf<String?>(null) }
    var unlocking by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    val passphrase = rememberTextFieldState()
    val confirm = rememberTextFieldState()

    LaunchedEffect(Unit) {
        val revision = includeKeysRevision
        val savedIncludeKeys = preferenceWrites.withLock {
            withContext(Dispatchers.IO) {
                CloudSyncRepository.init(context)
                CloudSyncRepository.includeApiKeys()
            }
        }
        if (revision == includeKeysRevision) includeKeys = savedIncludeKeys
        withContext(Dispatchers.IO) { CloudSyncRepository.refresh() }
    }

    ScaffoldPage(title = stringResource(R.string.data_sync_title), onBack = onBack) {
        when (val current = state) {
            CloudSyncState.Checking -> item(key = "sync_loading") {
                MapleLoadingState(text = stringResource(R.string.data_sync_checking))
            }
            CloudSyncState.SignedOut -> item(key = "sync_signed_out") {
                ListEmptyState(
                    title = stringResource(R.string.data_sync_signed_out),
                    icon = Icons.Rounded.CloudSync,
                    action = {
                        io.github.mangi.eta.ui.components.maple.MapleInlineButton(
                            text = stringResource(R.string.maple_action_sign_in),
                            onClick = onOpenAccount,
                            primary = true,
                        )
                    },
                )
            }
            is CloudSyncState.Unavailable -> item(key = "sync_unavailable") {
                ListEmptyState(
                    title = stringResource(R.string.data_sync_unavailable),
                    summary = current.reason ?: stringResource(R.string.data_sync_unavailable_summary),
                    icon = Icons.Rounded.CloudSync,
                    action = {
                        io.github.mangi.eta.ui.components.maple.MapleInlineButton(
                            text = stringResource(R.string.maple_action_retry),
                            onClick = { scope.launch(Dispatchers.IO) { CloudSyncRepository.refresh() } },
                        )
                    },
                )
            }
            is CloudSyncState.Failed -> item(key = "sync_failed") {
                MapleErrorState(
                    message = current.message,
                    title = stringResource(R.string.data_sync_failed),
                    actionText = stringResource(R.string.maple_action_retry),
                    onAction = { scope.launch(Dispatchers.IO) { CloudSyncRepository.refresh() } },
                )
            }
            is CloudSyncState.Ready -> {
                settingsGroup(key = "sync_status") {
                    val (label, tone) = when {
                        current.syncing -> stringResource(R.string.data_sync_status_syncing) to MapleTone.Accent
                        current.lastError != null -> stringResource(R.string.data_sync_status_failed) to MapleTone.Danger
                        !current.unlocked -> stringResource(R.string.data_sync_status_locked) to MapleTone.Warning
                        else -> stringResource(R.string.data_sync_status_ready) to MapleTone.Positive
                    }
                    BasicComponent(
                        title = stringResource(R.string.data_sync_status),
                        summary = listOfNotNull(
                            stringResource(
                                R.string.data_sync_usage,
                                android.text.format.Formatter.formatShortFileSize(context, current.server.usedBytes),
                                android.text.format.Formatter.formatShortFileSize(context, current.server.effectiveQuotaBytes),
                            ),
                            if (current.lastSyncAt > 0) {
                                stringResource(
                                    R.string.data_sync_last,
                                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(current.lastSyncAt)),
                                )
                            } else null,
                            current.progress?.let { stringResource(R.string.data_sync_progress, kindLabel(it)) },
                            current.lastResult?.let { result ->
                                stringResource(R.string.data_sync_result, result.pushed, result.pulled, result.conflicts)
                            },
                            current.lastResult?.let { result ->
                                stringResource(R.string.data_sync_conversation_result, result.conversationsAdded,
                                    result.conversationsUpdated, result.conversationsDeleted)
                            },
                        ).joinToString("\n"),
                        startAction = { SettingsIcon(Icons.Rounded.CloudSync) },
                        endActions = { StatusText(text = label, tone = tone) },
                    )
                    MapleInlineError(message = current.lastError)
                    if (current.unlocked) {
                        BasicComponent(
                            title = stringResource(R.string.data_sync_now),
                            summary = stringResource(
                                R.string.data_sync_now_summary,
                                CloudSyncRepository.syncedKinds.map { kindLabel(it) }.joinToString(stringResource(R.string.data_list_separator)),
                            ),
                            enabled = !current.syncing,
                            onClick = {
                                haptics.click()
                                scope.launch {
                                    if (CloudSyncRepository.syncNow(access) != null) haptics.confirm() else haptics.reject()
                                }
                            },
                        )
                    } else {
                        BasicComponent(
                            title = stringResource(
                                if (current.firstSetup) R.string.data_sync_setup else R.string.data_sync_unlock,
                            ),
                            summary = stringResource(
                                if (current.firstSetup) R.string.data_sync_setup_summary else R.string.data_sync_unlock_summary,
                            ),
                            startAction = { SettingsIcon(Icons.Rounded.Key) },
                            onClick = {
                                haptics.click()
                                unlockError = null
                                showUnlock = true
                            },
                        )
                    }
                }
                settingsGroup(key = "sync_options", titleRes = R.string.data_sync_options_group) {
                    SwitchPreference(
                        title = stringResource(R.string.data_sync_include_keys),
                        summary = stringResource(R.string.data_sync_include_keys_summary),
                        checked = includeKeys,
                        onCheckedChange = {
                            includeKeys = it
                            includeKeysRevision++
                            val selected = it
                            scope.launch {
                                preferenceWrites.withLock {
                                    withContext(Dispatchers.IO) { CloudSyncRepository.setIncludeApiKeys(selected) }
                                }
                            }
                        },
                    )
                    Text(
                        text = stringResource(R.string.data_sync_encryption_note),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(16.dp),
                    )
                    if (current.unlocked) {
                        BasicComponent(
                            title = stringResource(R.string.data_sync_lock),
                            summary = stringResource(R.string.data_sync_lock_summary),
                            onClick = { CloudSyncRepository.lock() },
                        )
                    }
                    BasicComponent(
                        title = stringResource(R.string.data_sync_delete),
                        summary = stringResource(R.string.data_sync_delete_summary),
                        enabled = !current.syncing,
                        onClick = {
                            deleteError = null
                            showDelete = true
                        },
                    )
                }
            }
        }
    }

    val firstSetup = (state as? CloudSyncState.Ready)?.firstSetup == true
    GlassDialog(
        show = showUnlock,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(if (firstSetup) R.string.data_sync_setup else R.string.data_sync_unlock),
        summary = stringResource(if (firstSetup) R.string.data_sync_setup_summary else R.string.data_sync_unlock_summary),
        onDismissRequest = { if (!unlocking) showUnlock = false },
        onDismissFinished = {
            passphrase.clearText()
            confirm.clearText()
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SecureTextField(state = passphrase, label = stringResource(R.string.data_sync_passphrase))
            if (firstSetup) SecureTextField(state = confirm, label = stringResource(R.string.data_sync_passphrase_confirm))
            MapleInlineError(message = unlockError)
            DialogActions(
                confirmText = stringResource(if (unlocking) R.string.data_sync_deriving else R.string.data_sync_unlock_action),
                confirmEnabled = !unlocking,
                cancelEnabled = !unlocking,
                onCancel = { showUnlock = false },
                onConfirm = {
                    val text = passphrase.text.toString()
                    when {
                        text.length < 8 -> unlockError = resources.getString(R.string.data_sync_passphrase_short)
                        firstSetup && text != confirm.text.toString() ->
                            unlockError = resources.getString(R.string.data_sync_passphrase_mismatch)
                        else -> scope.launch {
                            unlocking = true
                            val error = try {
                                withContext(Dispatchers.IO) { CloudSyncRepository.unlock(text.toCharArray()) }
                            } finally {
                                unlocking = false
                            }
                            if (error == null) {
                                haptics.confirm()
                                showUnlock = false
                            } else {
                                haptics.reject()
                                unlockError = when (error) {
                                    "wrong_passphrase" -> resources.getString(R.string.data_sync_passphrase_wrong)
                                    else -> resources.getString(R.string.data_sync_error, error)
                                }
                            }
                        }
                    }
                },
            )
        }
    }

    GlassDialog(
        show = showDelete,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.data_sync_delete),
        summary = stringResource(R.string.data_sync_delete_confirm),
        onDismissRequest = { showDelete = false },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MapleInlineError(message = deleteError)
            DialogActions(
                confirmText = stringResource(R.string.data_sync_delete_action),
                destructive = true,
                onCancel = { showDelete = false },
                onConfirm = {
                    scope.launch {
                        val error = withContext(Dispatchers.IO) { CloudSyncRepository.deleteCloudData() }
                        if (error == null) {
                            showDelete = false
                            withContext(Dispatchers.IO) { CloudSyncRepository.refresh() }
                        } else {
                            deleteError = resources.getString(R.string.data_sync_error, error)
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun kindLabel(kind: String): String = stringResource(
    when (kind) {
        SyncKinds.PROVIDER -> R.string.data_sync_kind_provider
        SyncKinds.MEMORY -> R.string.data_sync_kind_memory
        SyncKinds.CHARACTER -> R.string.data_sync_kind_character
        SyncKinds.CONVERSATION -> R.string.data_sync_kind_conversation
        SyncKinds.SCHEDULED_TASK -> R.string.data_sync_kind_scheduled_task
        else -> R.string.data_sync_kind_settings
    },
)
