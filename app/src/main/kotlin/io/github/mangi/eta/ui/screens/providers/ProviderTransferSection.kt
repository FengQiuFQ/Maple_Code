package io.github.mangi.eta.ui.screens.providers

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.repository.ProviderConfigTransfer
import io.github.mangi.eta.data.repository.ProviderImportAction
import io.github.mangi.eta.data.repository.ProviderImportItem
import io.github.mangi.eta.data.repository.ProviderKeyRingRepository
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 服务商列表页的“导入与导出”分组：JSON 文件，密钥需要勾选才写入。 */
@Composable
internal fun ProviderTransferSection() {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    var showExport by remember { mutableStateOf(false) }
    var includeKeys by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, MapleTone>?>(null) }
    var preview by remember { mutableStateOf<List<ProviderImportItem>?>(null) }
    var retainedPreview by remember { mutableStateOf<List<ProviderImportItem>?>(null) }
    if (preview != null) retainedPreview = preview

    fun fail(reason: String?) {
        haptics.reject()
        message = resources.getString(R.string.provider_error, reason ?: resources.getString(R.string.maple_state_failed)) to MapleTone.Danger
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ProviderConfigTransfer.MIME_TYPE)) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val withKeys = includeKeys
        scope.launch {
            working = true
            try {
                val providers = ProviderRepository.allProviders()
                val count = withContext(Dispatchers.IO) {
                    val text = ProviderConfigTransfer.export(
                        providers = providers,
                        backupKeys = { id -> ProviderKeyRingRepository.extraKeys(id).map { it.key } },
                        includeKeys = withKeys,
                    )
                    val stream = context.contentResolver.openOutputStream(uri, "wt")
                        ?: error(resources.getString(R.string.data_transfer_open_failed))
                    stream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    ProviderConfigTransfer.parse(text).getOrThrow().providers.size
                }
                haptics.confirm()
                message = resources.getString(
                    if (withKeys) R.string.data_provider_export_done_keys else R.string.data_provider_export_done,
                    count,
                ) to MapleTone.Positive
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                fail(throwable.message ?: throwable.javaClass.simpleName)
            } finally {
                working = false
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            working = true
            try {
                val text = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: error(resources.getString(R.string.data_transfer_open_failed))
                    stream.use { it.readBytes().toString(Charsets.UTF_8) }
                }
                val file = withContext(Dispatchers.Default) { ProviderConfigTransfer.parse(text) }.getOrElse {
                    fail(resources.getString(R.string.data_provider_import_invalid, it.message ?: it.javaClass.simpleName))
                    return@launch
                }
                val providers = ProviderRepository.allProviders()
                val plan = withContext(Dispatchers.Default) { ProviderConfigTransfer.plan(providers, file) }
                if (plan.isEmpty()) {
                    fail(resources.getString(R.string.data_provider_import_empty))
                } else {
                    message = null
                    preview = plan
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                fail(throwable.message ?: throwable.javaClass.simpleName)
            } finally {
                working = false
            }
        }
    }

    ProviderSection(title = stringResource(R.string.data_provider_transfer_title)) {
        ArrowPreference(
            title = stringResource(R.string.data_provider_export),
            summary = stringResource(R.string.data_provider_export_summary),
            enabled = !working,
            onClick = {
                haptics.click()
                showExport = true
            },
        )
        ArrowPreference(
            title = stringResource(R.string.data_provider_import),
            summary = stringResource(R.string.data_provider_import_summary),
            enabled = !working,
            onClick = {
                haptics.click()
                importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            },
        )
        MapleCrossfade(state = message, modifier = Modifier.fillMaxWidth()) { shown ->
            if (shown != null) {
                Text(
                    text = shown.first,
                    style = MiuixTheme.textStyles.footnote2,
                    color = shown.second.color(),
                    modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding, vertical = 10.dp),
                )
            }
        }
    }

    GlassDialog(
        show = showExport,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.data_provider_export),
        summary = stringResource(R.string.data_provider_export_dialog_summary),
        onDismissRequest = { showExport = false },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CheckboxPreference(
                title = stringResource(R.string.data_provider_export_include_keys),
                summary = stringResource(R.string.data_provider_export_include_keys_summary),
                checked = includeKeys,
                onCheckedChange = { includeKeys = it },
            )
            DialogActions(
                confirmText = stringResource(R.string.data_provider_export_action),
                onCancel = { showExport = false },
                onConfirm = {
                    showExport = false
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                    exportLauncher.launch("MapleCode-providers-$stamp.json")
                },
            )
        }
    }

    val shownPreview = preview ?: retainedPreview.orEmpty()
    GlassDialog(
        show = preview != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.data_provider_import_preview_title),
        summary = stringResource(
            R.string.data_provider_import_preview_summary,
            shownPreview.count { it.action == ProviderImportAction.Add },
            shownPreview.count { it.action is ProviderImportAction.Merge },
            shownPreview.count { it.action is ProviderImportAction.SkipDuplicate || it.action == ProviderImportAction.SkipManaged },
        ),
        onDismissRequest = { if (!working) preview = null },
        onDismissFinished = { if (preview == null) retainedPreview = null },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                shownPreview.forEach { item -> ImportPreviewRow(item) }
            }
            val applicable = shownPreview.any { it.action == ProviderImportAction.Add || it.action is ProviderImportAction.Merge }
            DialogActions(
                confirmText = stringResource(R.string.data_provider_import_action),
                confirmEnabled = applicable && !working,
                cancelEnabled = !working,
                onCancel = { preview = null },
                onConfirm = {
                    val items = preview ?: return@DialogActions
                    scope.launch {
                        working = true
                        try {
                            val result = withContext(Dispatchers.IO) {
                                ProviderConfigTransfer.apply(items).also {
                                    RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
                                }
                            }
                            haptics.confirm()
                            message = resources.getString(
                                R.string.data_provider_import_done,
                                result.added,
                                result.merged,
                                result.skipped,
                            ) to MapleTone.Positive
                            preview = null
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (throwable: Throwable) {
                            preview = null
                            fail(throwable.message ?: throwable.javaClass.simpleName)
                        } finally {
                            working = false
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun ImportPreviewRow(item: ProviderImportItem) {
    val (label, tone) = when (val action = item.action) {
        ProviderImportAction.Add -> stringResource(
            R.string.data_provider_import_add,
            item.entry.provider.models.size,
        ) to MapleTone.Positive
        is ProviderImportAction.Merge -> buildList {
            if (action.newModels > 0) add(stringResource(R.string.data_provider_import_merge_models, action.newModels))
            if (action.fillsApiKey) add(stringResource(R.string.data_provider_import_merge_key))
            if (action.newBackupKeys > 0) add(stringResource(R.string.data_provider_import_merge_backup_keys, action.newBackupKeys))
        }.joinToString(" · ") to MapleTone.Accent
        is ProviderImportAction.SkipDuplicate -> stringResource(R.string.data_provider_import_skip_duplicate) to MapleTone.Neutral
        ProviderImportAction.SkipManaged -> stringResource(R.string.data_provider_import_skip_managed) to MapleTone.Neutral
    }
    Column {
        Text(
            text = item.entry.provider.name,
            style = MiuixTheme.textStyles.body1,
            color = MiuixTheme.colorScheme.onSurface,
        )
        Text(text = label, style = MiuixTheme.textStyles.footnote1, color = tone.color())
    }
}
