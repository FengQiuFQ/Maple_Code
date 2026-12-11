package io.github.mangi.eta.ui.screens.backup

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.core.safeStackTrace
import io.github.mangi.eta.data.repository.backup.EtaBackupSummary
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.FooterHint
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.glass.GlassDialog

/** 新导出的备份文件名前缀；导入按文件类型选择，旧前缀的备份文件照常可选。 */
private const val BACKUP_FILE_PREFIX = "MapleCode-backup-"

/** 备份文件后缀与内容格式保持不变，已有备份可以直接导入。 */
private const val BACKUP_FILE_SUFFIX = ".eta-backup.json"

/**
 * 数据管理：导出与导入本地数据。进行中显示真实进度，失败在页面内给出原因，成功给出导出/导入的数量。
 */
@Composable
internal fun DataBackupScreen(
    context: Context,
    onBack: () -> Unit,
    onExport: suspend (OutputStream) -> EtaBackupSummary,
    onImport: suspend (InputStream) -> EtaBackupSummary,
) {
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }
    var showImportDialog by remember { mutableStateOf(false) }

    fun showFailure(throwable: Throwable) {
        if (throwable is CancellationException) throw throwable
        AndroidAgentLogger.error("Agent backup UI failed: type=${throwable.safeLogType()}\n${throwable.safeStackTrace()}")
        haptics.reject()
        failure = throwable.message ?: context.getString(R.string.data_backup_failed)
    }

    fun showSuccess(message: String) {
        haptics.confirm()
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            failure = null
            try {
                val summary = withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri)
                        ?: error(context.getString(R.string.data_backup_file_open_failed))
                    output.use { onExport(it) }
                }
                showSuccess(
                    context.getString(
                        R.string.data_backup_exported,
                        summary.conversationCount,
                        summary.providerCount,
                    ),
                )
            } catch (throwable: Throwable) {
                showFailure(throwable)
            } finally {
                busy = false
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            pendingImportUri = uri
            showImportDialog = true
        }
    }

    val confirmImportText = if (busy) {
        stringResource(R.string.data_backup_working)
    } else {
        stringResource(R.string.action_import)
    }
    val onDismissImport: () -> Unit = {
        if (!busy) {
            showImportDialog = false
            pendingImportUri = null
        }
    }
    val onConfirmImport: () -> Unit = {
        val uri = pendingImportUri
        if (uri != null) {
            showImportDialog = false
            scope.launch {
                busy = true
                failure = null
                try {
                    val summary = withContext(Dispatchers.IO) {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: error(context.getString(R.string.data_backup_file_open_failed))
                        input.use { onImport(it) }
                    }
                    showSuccess(
                        context.getString(
                            R.string.data_backup_imported,
                            summary.conversationCount,
                            summary.providerCount,
                        ),
                    )
                } catch (throwable: Throwable) {
                    showFailure(throwable)
                } finally {
                    pendingImportUri = null
                    busy = false
                }
            }
        }
    }

    ScaffoldPage(
        title = stringResource(R.string.maple_settings_data_management),
        onBack = onBack,
        overlay = {
            GlassDialog(
                show = showImportDialog,
                backdrop = currentGlassOverlayBackdrop(),
                title = stringResource(R.string.data_backup_import_confirm_title),
                summary = stringResource(R.string.data_backup_import_confirm_summary),
                onDismissRequest = onDismissImport,
            ) {
                DialogActions(
                    confirmText = confirmImportText,
                    destructive = true,
                    cancelEnabled = !busy,
                    confirmEnabled = !busy,
                    onCancel = onDismissImport,
                    onConfirm = onConfirmImport,
                )
            }
        },
    ) {
        settingsGroup(
            key = "backup_actions",
            titleRes = R.string.data_backup_actions,
        ) {
            MapleArrowPreference(
                title = stringResource(R.string.data_backup_export),
                summary = stringResource(R.string.data_backup_export_summary),
                icon = Icons.Rounded.FileUpload,
                enabled = !busy,
                onClick = {
                    exportLauncher.launch(defaultBackupFileName())
                },
            )
            MapleArrowPreference(
                title = stringResource(R.string.data_backup_import),
                summary = stringResource(R.string.data_backup_import_summary),
                icon = Icons.Rounded.Download,
                enabled = !busy,
                onClick = {
                    importLauncher.launch(arrayOf("application/json", "text/plain"))
                },
            )
            MapleExpand(visible = busy) {
                MapleLoadingState(text = stringResource(R.string.data_backup_working))
            }
            MapleInlineError(message = failure)
        }
        item(key = "backup_contents", contentType = "settings_footer") {
            FooterHint(
                text = stringResource(R.string.maple_settings_backup_contents),
                modifier = mapleAnimateItem(),
            )
        }
    }
}

private fun defaultBackupFileName(): String =
    BACKUP_FILE_PREFIX + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + BACKUP_FILE_SUFFIX
