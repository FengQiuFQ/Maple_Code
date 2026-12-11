package io.github.mangi.eta.ui.screens.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.ProviderKeyFingerprint
import io.github.mangi.eta.data.model.ProviderKeyHealth
import io.github.mangi.eta.data.model.ProviderKeyStatus
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.withApiKey
import io.github.mangi.eta.data.repository.ProviderKeyRingRepository
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.SecureTextField
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class ProviderKeyRow(
    val title: String,
    val key: String,
    /** 备用密钥的指纹；主密钥为 null（主密钥在上方的连接配置里编辑）。 */
    val entryId: String?,
)

/**
 * 服务商的 API Key 列表：主密钥 + 备用密钥，每把密钥显示最近一次真实请求的状态。
 * 请求层的轮换见 [io.github.mangi.eta.agent.model.provider.KeyRotationPolicy]。
 */
@Composable
internal fun ProviderApiKeysSection(
    provider: ProviderSetting,
    enabled: Boolean,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val ring by ProviderKeyRingRepository.state.collectAsStateWithLifecycle()
    val extras = ring.keys[provider.id].orEmpty()
    var showAdd by remember { mutableStateOf(false) }
    var inspecting by remember { mutableStateOf<ProviderKeyRow?>(null) }
    var retainedInspecting by remember { mutableStateOf<ProviderKeyRow?>(null) }
    if (inspecting != null) retainedInspecting = inspecting
    var message by remember(provider.id) { mutableStateOf<Pair<String, MapleTone>?>(null) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val errorPrefix = stringResource(R.string.provider_error, "")

    val primaryTitle = stringResource(R.string.data_provider_key_primary)
    val rows = buildList {
        if (provider.apiKey.isNotBlank()) add(ProviderKeyRow(primaryTitle, provider.apiKey.trim(), null))
        extras.forEachIndexed { index, entry ->
            val base = stringResource(R.string.data_provider_key_backup, index + 1)
            add(ProviderKeyRow(if (entry.label.isBlank()) base else "$base · ${entry.label}", entry.key, entry.id))
        }
    }

    ProviderSection(title = stringResource(R.string.data_provider_keys_title)) {
        Text(
            text = stringResource(R.string.data_provider_keys_summary),
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding, vertical = 10.dp),
        )
        if (provider.apiKey.isBlank()) {
            BasicComponent(
                title = primaryTitle,
                summary = stringResource(R.string.data_provider_key_primary_missing),
                enabled = false,
            )
        }
        rows.forEach { row ->
            val health = ring.health[ProviderKeyFingerprint.of(row.key)]
            val (statusLabel, tone) = keyStatus(health)
            BasicComponent(
                title = row.title,
                summary = listOfNotNull(
                    ProviderKeyFingerprint.masked(row.key),
                    health?.reason?.takeIf { health.status != ProviderKeyStatus.OK && it.isNotBlank() },
                ).joinToString(" · "),
                enabled = enabled,
                endActions = { StatusText(text = statusLabel, tone = tone) },
                onClick = {
                    haptics.click()
                    testResult = null
                    inspecting = row
                },
            )
        }
        ArrowPreference(
            title = stringResource(R.string.data_provider_key_add),
            summary = stringResource(R.string.data_provider_key_add_summary),
            enabled = enabled,
            onClick = {
                haptics.click()
                showAdd = true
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

    val keyState = rememberTextFieldState()
    val labelState = rememberTextFieldState()
    var addError by remember { mutableStateOf<String?>(null) }
    GlassDialog(
        show = showAdd,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.data_provider_key_add),
        summary = stringResource(R.string.data_provider_key_add_summary),
        onDismissRequest = { showAdd = false },
        onDismissFinished = {
            keyState.clearText()
            labelState.clearText()
            addError = null
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SecureTextField(state = keyState, label = stringResource(R.string.data_provider_key_field))
            GlassTextField(
                state = labelState,
                label = stringResource(R.string.data_provider_key_label_field),
                useLabelAsPlaceholder = true,
                lineLimits = TextFieldLineLimits.SingleLine,
            )
            addError?.let { error ->
                Text(text = error, style = MiuixTheme.textStyles.body2, color = MapleTone.Danger.color())
            }
            DialogActions(
                confirmText = stringResource(R.string.data_action_add),
                onCancel = { showAdd = false },
                onConfirm = {
                    scope.launch {
                        when (
                            ProviderKeyRingRepository.addKey(
                                providerId = provider.id,
                                primaryKey = provider.apiKey,
                                key = keyState.text.toString(),
                                label = labelState.text.toString(),
                            )
                        ) {
                            ProviderKeyRingRepository.AddResult.Added -> {
                                haptics.confirm()
                                message = resources.getString(R.string.data_provider_key_added) to MapleTone.Positive
                                showAdd = false
                            }
                            ProviderKeyRingRepository.AddResult.Duplicate -> {
                                haptics.reject()
                                addError = resources.getString(R.string.data_provider_key_duplicate)
                            }
                            ProviderKeyRingRepository.AddResult.Blank -> {
                                haptics.reject()
                                addError = resources.getString(R.string.data_provider_key_blank)
                            }
                        }
                    }
                },
            )
        }
    }

    val active = inspecting ?: retainedInspecting
    val activeHealth = active?.let { ring.health[ProviderKeyFingerprint.of(it.key)] }
    GlassDialog(
        show = inspecting != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = active?.title,
        summary = active?.let { row ->
            listOfNotNull(
                ProviderKeyFingerprint.masked(row.key),
                activeHealth?.reason?.takeIf { activeHealth.status != ProviderKeyStatus.OK && it.isNotBlank() },
            ).joinToString("\n")
        },
        onDismissRequest = { if (!testing) inspecting = null },
        onDismissFinished = { if (inspecting == null) retainedInspecting = null },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MapleCrossfade(state = testResult, modifier = Modifier.fillMaxWidth()) { shown ->
                if (shown != null) {
                    Text(
                        text = shown,
                        style = MiuixTheme.textStyles.body2,
                        color = if (shown.startsWith(errorPrefix)) MapleTone.Danger.color() else MapleTone.Positive.color(),
                    )
                }
            }
            MapleSecondaryButton(
                text = stringResource(if (testing) R.string.page_testing_f43705 else R.string.data_provider_key_test),
                enabled = !testing && active != null,
                onClick = {
                    val row = active ?: return@MapleSecondaryButton
                    scope.launch {
                        testing = true
                        try {
                            val result = testConnection(context, provider.withApiKey(row.key))
                            testResult = result
                            if (result.startsWith(errorPrefix)) {
                                haptics.reject()
                            } else {
                                ProviderKeyRingRepository.resetHealth(row.key)
                                haptics.confirm()
                            }
                        } finally {
                            testing = false
                        }
                    }
                },
            )
            if (activeHealth != null && activeHealth.status != ProviderKeyStatus.OK) {
                MapleSecondaryButton(
                    text = stringResource(R.string.data_provider_key_reset),
                    enabled = !testing,
                    onClick = {
                        val row = active ?: return@MapleSecondaryButton
                        scope.launch { ProviderKeyRingRepository.resetHealth(row.key) }
                    },
                )
            }
            if (active?.entryId != null) {
                DialogActions(
                    confirmText = stringResource(R.string.data_provider_key_remove),
                    destructive = true,
                    cancelEnabled = !testing,
                    confirmEnabled = !testing,
                    onCancel = { inspecting = null },
                    onConfirm = {
                        val id = active.entryId ?: return@DialogActions
                        scope.launch {
                            ProviderKeyRingRepository.removeKey(provider.id, id)
                            message = resources.getString(R.string.data_provider_key_removed) to MapleTone.Neutral
                            inspecting = null
                        }
                    },
                )
            } else {
                MapleSecondaryButton(
                    text = stringResource(R.string.maple_action_close),
                    enabled = !testing,
                    onClick = { inspecting = null },
                )
            }
        }
    }
}

@Composable
private fun keyStatus(health: ProviderKeyHealth?): Pair<String, MapleTone> = when {
    health == null -> stringResource(R.string.data_provider_key_status_unused) to MapleTone.Neutral
    health.status == ProviderKeyStatus.OK -> stringResource(R.string.data_provider_key_status_ok) to MapleTone.Positive
    health.status == ProviderKeyStatus.FAILING -> stringResource(R.string.data_provider_key_status_failing) to MapleTone.Danger
    else -> stringResource(R.string.data_provider_key_status_exhausted) to MapleTone.Warning
}
