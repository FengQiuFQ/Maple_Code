package io.github.mangi.eta.ui.screens.providers

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.AsrProvider
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.model.WebToolBackend
import io.github.mangi.eta.data.provider.ProviderSourceRegistry
import io.github.mangi.eta.data.repository.SpeechSettingsRepository
import io.github.mangi.eta.data.repository.WebToolsSettingsRepository
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.preference.CheckboxPreference

/** 保存 DeepSeek Key 后还没用上 DeepSeek 的配套服务。 */
internal data class DeepSeekCompanionOffer(
    val search: Boolean,
    val speech: Boolean,
) {
    val isEmpty: Boolean get() = !search && !speech
}

/**
 * DeepSeek 的 API Key 同时能用于联网搜索 / 网页读取与语音识别。两处在未单独填写 Key 时都会
 * 回落到模型服务商里的 DeepSeek Key，所以这里只切换服务选择，不复制 Key。
 */
internal object DeepSeekCompanionSetup {
    /** [before] 是保存前的服务商；只有这次保存让 DeepSeek Key 从无到有或换了新 Key 时才询问。 */
    suspend fun offerFor(before: ProviderSetting?, saved: ProviderSetting): DeepSeekCompanionOffer? {
        if (ProviderSourceRegistry.resolve(saved) != ProviderSourceTypes.DEEPSEEK) return null
        if (saved.authMode != ProviderAuthModes.API_KEY || saved.apiKey.isBlank()) return null
        if (before != null && before.apiKey.trim() == saved.apiKey.trim()) return null
        val web = runCatching { WebToolsSettingsRepository.settings() }.getOrNull()
        val speech = runCatching { SpeechSettingsRepository.settings() }.getOrNull()
        val offer = DeepSeekCompanionOffer(
            search = web != null &&
                (web.searchBackend != WebToolBackend.DEEPSEEK || web.fetchBackend != WebToolBackend.DEEPSEEK),
            speech = speech != null && (speech.asr != AsrProvider.DEEPSEEK || !speech.recognitionEnabled),
        )
        return offer.takeUnless { it.isEmpty }
    }

    suspend fun apply(search: Boolean, speech: Boolean) {
        if (search) {
            val web = WebToolsSettingsRepository.settings()
            WebToolsSettingsRepository.save(
                web.copy(searchBackend = WebToolBackend.DEEPSEEK, fetchBackend = WebToolBackend.DEEPSEEK),
            )
        }
        if (speech) {
            val current = SpeechSettingsRepository.settings()
            SpeechSettingsRepository.save(current.copy(asr = AsrProvider.DEEPSEEK, recognitionEnabled = true))
        }
    }
}

/**
 * 询问是否一并改用 DeepSeek：列出还没用 DeepSeek 的服务，默认全选，可逐项取消。
 * [onConfirm] 收到最终勾选结果；“暂不”与点弹窗外都不改任何设置。
 */
@Composable
internal fun DeepSeekCompanionDialog(
    offer: DeepSeekCompanionOffer?,
    working: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (search: Boolean, speech: Boolean) -> Unit,
) {
    var search by remember { mutableStateOf(true) }
    var speech by remember { mutableStateOf(true) }
    LaunchedEffect(offer) {
        if (offer != null) {
            search = offer.search
            speech = offer.speech
        }
    }
    GlassDialog(
        show = offer != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_deepseek_companion_title),
        summary = stringResource(R.string.maple_deepseek_companion_message),
        onDismissRequest = { if (!working) onDismiss() },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (offer?.search == true) {
                CheckboxPreference(
                    title = stringResource(R.string.maple_deepseek_companion_search),
                    summary = stringResource(R.string.maple_deepseek_companion_search_summary),
                    checked = search,
                    onCheckedChange = { search = it },
                    enabled = !working,
                )
            }
            if (offer?.speech == true) {
                CheckboxPreference(
                    title = stringResource(R.string.maple_deepseek_companion_speech),
                    summary = stringResource(R.string.maple_deepseek_companion_speech_summary),
                    checked = speech,
                    onCheckedChange = { speech = it },
                    enabled = !working,
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            DialogActions(
                confirmText = stringResource(R.string.maple_deepseek_companion_confirm),
                cancelText = stringResource(R.string.maple_deepseek_companion_skip),
                cancelEnabled = !working,
                confirmEnabled = !working && ((offer?.search == true && search) || (offer?.speech == true && speech)),
                onCancel = onDismiss,
                onConfirm = {
                    onConfirm(offer?.search == true && search, offer?.speech == true && speech)
                },
            )
        }
    }
}
