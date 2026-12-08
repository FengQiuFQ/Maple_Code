package io.github.mangi.eta.ui.screens.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.AsrProvider
import io.github.mangi.eta.data.model.TtsProvider
import io.github.mangi.eta.ui.components.StatusError
import io.github.mangi.eta.ui.components.StatusSuccess
import io.github.mangi.eta.ui.components.rememberUnsavedChangesBack
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AsrProvider.label(): String = stringResource(
    when (this) {
        AsrProvider.QWEN_REALTIME -> R.string.speech_asr_qwen_realtime
        AsrProvider.QWEN_FLASH -> R.string.speech_asr_qwen_flash
        AsrProvider.QWEN_FILE -> R.string.speech_asr_qwen_file
        AsrProvider.DOUBAO -> R.string.speech_asr_doubao
        AsrProvider.MIMO -> R.string.speech_asr_mimo
        AsrProvider.DEEPSEEK -> R.string.speech_asr_deepseek
    },
)

@Composable
internal fun TtsProvider.label(): String = stringResource(
    when (this) {
        TtsProvider.NONE -> R.string.speech_tts_none
        TtsProvider.QWEN -> R.string.speech_tts_qwen
        TtsProvider.DOUBAO -> R.string.speech_tts_doubao
        TtsProvider.GEMINI -> R.string.speech_tts_gemini
        TtsProvider.MINIMAX -> R.string.speech_tts_minimax
        TtsProvider.MIMO -> R.string.speech_tts_mimo
        TtsProvider.DEEPSEEK -> R.string.speech_tts_deepseek
    },
)

@Composable
internal fun SpeechGroupCard(
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (title != null) {
        SmallTitle(title)
    }
    SettingsGroupCard {
        content()
    }
}

@Composable
internal fun SpeechNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = modifier.padding(horizontal = 28.dp).padding(bottom = 12.dp),
    )
}

@Composable
internal fun SpeechLoadingState(failure: String?) {
    MapleCrossfade(state = failure, transform = MapleMotion.StateSwap) { reason ->
        if (reason != null) {
            MapleErrorState(message = reason)
        } else {
            MapleLoadingState(
                text = stringResource(R.string.maple_state_loading),
                modifier = Modifier.padding(vertical = 28.dp),
            )
        }
    }
}

@Composable
internal fun SpeechFieldColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.padding(MapleDimens.CardContentPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/**
 * 保存、试听与识别测试的结果都写进 [SpeechSettingsStore.message]；消息出现时按成败给一次触感。
 * 放在页面层调用而不是 Lazy 条目里，条目滚出再滚回不会重复触发。
 */
@Composable
internal fun SpeechResultHaptics(store: SpeechSettingsStore) {
    val haptics = rememberMapleHaptics()
    val message = store.message
    val isError = store.messageIsError
    LaunchedEffect(message, isError) {
        if (message == null) return@LaunchedEffect
        if (isError) haptics.reject() else haptics.confirm()
    }
}

/** 语音子页共用的返回拦截：有未保存修改时先问，“保存并返回”走与保存按钮相同的校验。 */
@Composable
internal fun rememberSpeechGuardedBack(
    store: SpeechSettingsStore,
    onBack: () -> Unit,
    validate: () -> Unit,
): () -> Unit = rememberUnsavedChangesBack(
    dirty = store.dirty,
    onBack = onBack,
    onSave = { onSaved -> store.save(validate, onSaved) },
    saving = store.saving,
)

@Composable
internal fun SpeechSaveBlock(store: SpeechSettingsStore, validate: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.PageHorizontal)
            .padding(top = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val text = stringResource(if (store.saving) R.string.speech_saving else R.string.speech_save)
        MaplePrimaryButton(
            text = text,
            enabled = store.loaded && !store.saving,
            modifier = Modifier.fillMaxWidth(),
            onClick = { store.save(validate) },
        )
        MapleCrossfade(
            state = store.message to store.messageIsError,
            contentAlignment = Alignment.Center,
        ) { (message, isError) ->
            if (message != null) {
                Text(
                    text = message,
                    style = MiuixTheme.textStyles.footnote2,
                    color = if (isError) StatusError else StatusSuccess,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}
