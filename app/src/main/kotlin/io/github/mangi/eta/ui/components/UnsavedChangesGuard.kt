package io.github.mangi.eta.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.mangi.eta.R
import top.yukonga.miuix.kmp.glass.GlassDialog

/**
 * 有未保存修改时拦截返回（顶栏返回键与系统返回手势），先问“保存并返回 / 不保存”。
 *
 * - [dirty] 为 false 时返回不受影响。
 * - “保存并返回”调用 [onSave]，保存成功后由调用方执行传入的回调才离开；保存失败留在原页，
 *   页面照常显示失败原因。
 * - 点弹窗外或系统返回只关闭弹窗，留在当前页继续编辑。
 *
 * @return 交给顶栏返回键的返回动作
 */
@Composable
internal fun rememberUnsavedChangesBack(
    dirty: Boolean,
    onBack: () -> Unit,
    onSave: (onSaved: () -> Unit) -> Unit,
    saving: Boolean = false,
): () -> Unit {
    var prompting by remember { mutableStateOf(false) }
    val currentDirty by rememberUpdatedState(dirty)
    val currentOnBack by rememberUpdatedState(onBack)
    val currentOnSave by rememberUpdatedState(onSave)
    LaunchedEffect(dirty) {
        if (!dirty) prompting = false
    }
    val backState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = backState,
        isBackEnabled = dirty && !prompting,
        onBackCompleted = { prompting = true },
    )
    UnsavedChangesDialog(
        show = prompting,
        saving = saving,
        onStay = { prompting = false },
        onDiscard = {
            prompting = false
            currentOnBack()
        },
        onSave = {
            currentOnSave {
                prompting = false
                currentOnBack()
            }
        },
    )
    return remember {
        { if (currentDirty) prompting = true else currentOnBack() }
    }
}

/** 单独的确认弹窗，供弹窗内编辑器（例如子代理编辑）在关闭前询问。 */
@Composable
internal fun UnsavedChangesDialog(
    show: Boolean,
    onStay: () -> Unit,
    onDiscard: () -> Unit,
    onSave: () -> Unit,
    saving: Boolean = false,
) {
    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_unsaved_title),
        summary = stringResource(R.string.maple_unsaved_message),
        onDismissRequest = { if (!saving) onStay() },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.maple_unsaved_save),
            cancelText = stringResource(R.string.maple_unsaved_discard),
            cancelEnabled = !saving,
            confirmEnabled = !saving,
            onCancel = onDiscard,
            onConfirm = onSave,
        )
    }
}
