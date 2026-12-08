package io.github.mangi.eta.ui.screens.account

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleAccountGroup
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 登录后的分组选择：账户层登录后自动按默认分组取推理密钥并同步模型，不需要用户操作；
 * 只有账户可用分组多于一个时，才在刚登录（从未登录变为已登录）这一刻弹出一次，让用户确认或换一个。
 * 换分组走账户层 selectGroup，按新分组重新取密钥并同步模型；恢复已保存的会话时不弹。
 * 挂在应用根部，无论从账户页、引导页还是设置里登录都会出现。
 */
@Composable
internal fun MapleGroupChoicePrompt() {
    val account by MapleAccountRepository.state.collectAsStateWithLifecycle()
    var promptUserId by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) {
        var before: MapleAccountState? = null
        // 登录时分组没读到（账户层允许，之后刷新再补齐）：等这次会话的分组到了再判断要不要弹。
        var awaitingGroupsFor: Long? = null
        MapleAccountRepository.state.collect { current ->
            when {
                before is MapleAccountState.SignedOut && current is MapleAccountState.SignedIn -> {
                    if (current.groups.size > 1) promptUserId = current.user.id
                    awaitingGroupsFor = current.user.id.takeIf { current.groups.isEmpty() }
                }
                current is MapleAccountState.SignedIn && current.user.id == awaitingGroupsFor && current.groups.isNotEmpty() -> {
                    if (current.groups.size > 1) promptUserId = current.user.id
                    awaitingGroupsFor = null
                }
            }
            if (current !is MapleAccountState.SignedIn) {
                promptUserId = null
                awaitingGroupsFor = null
            }
            before = current
        }
    }
    val signedIn = account as? MapleAccountState.SignedIn
    val show = signedIn != null && signedIn.user.id == promptUserId && signedIn.groups.size > 1
    // 收起动画期间保留最后一份账户数据，面板内容不会先变空再消失。
    val shown = rememberRetained(signedIn)
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    var switching by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }

    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = false,
        title = stringResource(R.string.maple_group_choice_title),
        allowDismiss = switching == null,
        onDismissRequest = { if (switching == null) promptUserId = null },
        insideMargin = DpSize(0.dp, 0.dp),
    ) { _ ->
        val state = shown ?: return@GlassBottomSheet
        val selected = switching ?: state.selectedGroup
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = MapleDimens.CardContentPadding)) {
            MapleCrossfade(state = Triple(selected, state.connection != null, switching != null)) { (group, connected, busy) ->
                Text(
                    text = when {
                        busy -> stringResource(R.string.maple_account_group_switching, group)
                        connected -> stringResource(R.string.maple_group_choice_connected, group)
                        else -> stringResource(R.string.maple_group_choice_connecting, group)
                    },
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MapleDimens.PageHorizontal + MapleDimens.CardContentPadding)
                        .padding(bottom = MapleDimens.GroupSpacing),
                )
            }
            SettingsGroupCard {
                state.groups.forEach { group ->
                    GroupChoiceRow(
                        group = group,
                        selected = group.name == selected,
                        busy = group.name == switching,
                        enabled = switching == null,
                        onClick = {
                            if (switching != null || group.name == state.selectedGroup) return@GroupChoiceRow
                            switching = group.name
                            failure = null
                            scope.launch {
                                val result = MapleAccountRepository.selectGroup(group.name)
                                switching = null
                                when (result) {
                                    is MapleResult.Success -> haptics.confirm()
                                    is MapleResult.Failure -> {
                                        failure = result.message
                                        haptics.reject()
                                    }
                                }
                            }
                        },
                    )
                }
            }
            MapleInlineError(
                message = failure ?: state.connectionError,
                modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal),
            )
            MaplePrimaryButton(
                text = stringResource(R.string.maple_group_choice_done, selected),
                onClick = { promptUserId = null },
                enabled = switching == null,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MapleDimens.PageHorizontal),
            )
        }
    }
}

@Composable
private fun GroupChoiceRow(
    group: MapleAccountGroup,
    selected: Boolean,
    busy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    BasicComponent(
        title = if (group.automatic) {
            stringResource(R.string.maple_account_group_option_auto, group.name)
        } else {
            stringResource(R.string.maple_account_group_option, group.name, formatRatio(group.ratio))
        },
        summary = group.description.takeIf { it.isNotBlank() },
        startAction = { SettingsIcon(icon = Icons.Rounded.Layers) },
        endActions = {
            MapleCrossfade(state = busy to selected) { (loading, checked) ->
                when {
                    loading -> InfiniteProgressIndicator(
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        size = 18.dp,
                    )
                    checked -> Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = MapleDimens.IconEndPadding),
                    )
                    else -> Unit
                }
            }
        },
        enabled = enabled,
        onClick = onClick,
    )
}
