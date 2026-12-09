package io.github.mangi.eta.ui.screens.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Redeem
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import io.github.mangi.eta.R
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.account.MapleQuotaFormat
import io.github.mangi.eta.data.account.MapleServiceStatus
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.TrimWhitespace
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.navigation.AppRoute
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 卡片内自绘内容的边距；MIUIX 行组件自带同样的边距。 */
private val CardPadding = MapleDimens.CardContentPadding

/** 头像直径：行首图标的两倍，与身份信息两行文字等高。 */
private val AvatarSize: Dp = MapleDimens.IconSize * 2

private enum class ModelAccessPhase { Awaiting, Connected, Syncing, Failed, None }

/**
 * 已登录：身份、余额（充值、签到、支付后的核对）、模型接入、分组、相关页面（含兑换码充值）与退出登录。
 * 数据全部来自账户层状态；刷新失败时旧数据留在原处，顶部给出失败原因。
 */
@Composable
internal fun MapleAccountSignedInContent(
    state: MapleAccountState.SignedIn,
    store: MapleAccountOverviewStore,
    linkError: String?,
    onNavigate: (AppRoute) -> Unit,
    onOpenLink: (String) -> Unit,
    onRedeem: () -> Unit,
    onSignOut: () -> Unit,
    topUpStore: MapleAccountTopUpStore,
    awaitingPayment: Boolean,
    onTopUp: () -> Unit,
    onPaymentDone: () -> Unit,
) {
    val checkInEnabled = state.status.checkInEnabled
    LaunchedEffect(checkInEnabled) {
        if (checkInEnabled) store.loadCheckIn()
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        RefreshErrorCard(state = state, onRetry = store::refresh)
        IdentityCard(state = state)
        BalanceCard(state = state, store = store, onTopUp = onTopUp)
        MapleExpand(visible = awaitingPayment) {
            MaplePaymentCheckCard(
                check = topUpStore.check,
                status = state.status,
                onCheck = { topUpStore.checkResult(fromUser = true) },
                onDone = onPaymentDone,
            )
        }
        SmallTitle(text = stringResource(R.string.maple_account_models_title))
        ModelAccessCard(state = state, store = store, onNavigate = onNavigate)
        GroupSection(state = state, store = store)
        SmallTitle(text = stringResource(R.string.maple_account_more_title))
        LinksCard(
            linkError = linkError,
            onRedeem = onRedeem,
            onNavigate = onNavigate,
            onOpenLink = onOpenLink,
        )
        SignOutCard(enabled = !store.signingOut, onSignOut = onSignOut)
    }
}

/** 刷新失败：说明当前显示的是本机保存的数据，并给出服务端或系统返回的原因。 */
@Composable
private fun RefreshErrorCard(
    state: MapleAccountState.SignedIn,
    onRetry: () -> Unit,
) {
    val message = rememberRetained(state.refreshError)
    MapleExpand(visible = state.refreshError != null) {
        SettingsGroupCard {
            BasicComponent(
                title = stringResource(R.string.maple_account_refresh_failed),
                summary = message,
                endActions = {
                    MapleInlineButton(
                        text = stringResource(R.string.maple_action_retry),
                        onClick = onRetry,
                        enabled = !state.refreshing,
                        primary = true,
                    )
                },
            )
        }
    }
}

@Composable
private fun IdentityCard(state: MapleAccountState.SignedIn) {
    val user = state.user
    val name = user.displayName.ifBlank { user.username }
    val colors = MiuixTheme.colorScheme
    SettingsGroupCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CardPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AccountAvatar(name = name)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = MapleDimens.GroupSpacing),
            ) {
                Text(
                    text = name,
                    style = MiuixTheme.textStyles.title4,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (user.group.isBlank()) {
                        stringResource(R.string.maple_account_identity_handle, user.username)
                    } else {
                        stringResource(R.string.maple_account_identity_line, user.username, user.group)
                    },
                    style = MiuixTheme.textStyles.body2,
                    color = colors.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (user.email.isNotBlank()) {
                    Text(
                        text = user.email,
                        style = MiuixTheme.textStyles.body2,
                        color = colors.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // 刷新与模型同步进行中：头像行尾转圈，数据保持可读。
            MapleCrossfade(state = state.refreshing, contentAlignment = Alignment.CenterEnd) { refreshing ->
                if (refreshing) InfiniteProgressIndicator(color = colors.onSurfaceVariantSummary)
            }
        }
    }
}

@Composable
private fun AccountAvatar(name: String) {
    val colors = MiuixTheme.colorScheme
    Box(
        modifier = Modifier
            .size(AvatarSize)
            .clip(CircleShape)
            .background(colors.primary),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initialOf(name),
            style = MiuixTheme.textStyles.title3,
            fontWeight = FontWeight.SemiBold,
            color = colors.onPrimary,
        )
    }
}

/** 名字的第一个字符（按码点取，中文与表情不会被截半）。 */
private fun initialOf(name: String): String {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return "?"
    return String(Character.toChars(trimmed.codePointAt(0))).uppercase()
}

@Composable
private fun BalanceCard(
    state: MapleAccountState.SignedIn,
    store: MapleAccountOverviewStore,
    onTopUp: () -> Unit,
) {
    val serviceStatus = state.status
    val user = state.user
    val colors = MiuixTheme.colorScheme
    val balance = MapleQuotaFormat.format(user.quota, serviceStatus)
    SettingsGroupCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CardPadding),
        ) {
            Text(
                text = stringResource(R.string.maple_account_balance),
                style = MiuixTheme.textStyles.body2,
                color = colors.onSurfaceVariantSummary,
            )
            // 余额变化（兑换、签到、刷新）时旧值淡出、新值淡入，宽度变化走弹簧，不突跳。
            MapleCrossfade(state = balance) { value ->
                Text(
                    text = value,
                    style = MiuixTheme.textStyles.title1,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface,
                    maxLines = 1,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = MapleDimens.IconEndPadding),
            ) {
                BalanceStat(
                    label = stringResource(R.string.maple_account_used),
                    value = MapleQuotaFormat.format(user.usedQuota, serviceStatus),
                    modifier = Modifier.weight(1f),
                )
                BalanceStat(
                    label = stringResource(R.string.maple_account_requests),
                    value = formatCount(user.requestCount),
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = CardPadding),
                horizontalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing),
            ) {
                // 充值：打开充值面板；在线支付是否开启、读取中或失败都由面板如实显示。兑换码在下方“更多”里。
                MapleSecondaryButton(
                    text = stringResource(R.string.maple_account_top_up),
                    onClick = onTopUp,
                    modifier = Modifier.weight(1f),
                )
                if (serviceStatus.checkInEnabled) {
                    CheckInButton(store = store, modifier = Modifier.weight(1f))
                }
            }
            if (serviceStatus.checkInEnabled) {
                CheckInMessages(store = store, serviceStatus = serviceStatus)
            }
        }
    }
}

@Composable
private fun BalanceStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        MapleCrossfade(state = value) { shown ->
            Text(
                text = shown,
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 签到按钮：今日已签到时换成不可点的状态按钮；签到状态读取中按钮转圈。 */
@Composable
private fun CheckInButton(
    store: MapleAccountOverviewStore,
    modifier: Modifier = Modifier,
) {
    val load = store.checkIn
    val checkedIn = store.checkInReward != null ||
        (load as? MapleCheckInLoad.Ready)?.status?.checkedInToday == true
    MapleCrossfade(state = checkedIn, modifier = modifier) { done ->
        if (done) {
            MapleSecondaryButton(
                text = stringResource(R.string.maple_account_checked_in),
                onClick = {},
                enabled = false,
            )
        } else {
            MaplePrimaryButton(
                text = stringResource(R.string.maple_account_check_in),
                onClick = store::performCheckIn,
                loading = store.checkingIn || load is MapleCheckInLoad.Loading,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun CheckInMessages(
    store: MapleAccountOverviewStore,
    serviceStatus: MapleServiceStatus,
) {
    val load = store.checkIn
    val month = (load as? MapleCheckInLoad.Ready)?.status?.let { checkIn ->
        pluralStringResource(
            R.plurals.maple_account_check_in_month,
            checkIn.totalDays,
            checkIn.totalDays,
            MapleQuotaFormat.format(checkIn.totalQuota, serviceStatus),
        )
    }
    AccountMessage(text = month, tone = MapleTone.Neutral)
    AccountMessage(
        text = store.checkInReward?.let {
            stringResource(R.string.maple_account_check_in_reward, MapleQuotaFormat.format(it, serviceStatus))
        },
        tone = MapleTone.Positive,
    )
    AccountMessage(
        text = store.checkInError ?: (load as? MapleCheckInLoad.Failed)?.message,
        tone = MapleTone.Danger,
    )
}

/**
 * 模型接入：已接入（模型数、分组、脱敏密钥、同步时间）、接入中、失败（原因 + 重试）、未接入。
 * 账户层的 refreshing 同时代表刷新与接入，只有还没有接入结果时才把它算作“正在接入”
 * （登录后的自动接入）；用户在这里发起的同步与切换分组由 Store 自己记着。
 */
@Composable
private fun ModelAccessCard(
    state: MapleAccountState.SignedIn,
    store: MapleAccountOverviewStore,
    onNavigate: (AppRoute) -> Unit,
) {
    val context = LocalContext.current
    val connection = state.connection
    val shownConnection = rememberRetained(connection)
    val group = store.switchingGroup ?: state.selectedGroup.ifBlank { connection?.group.orEmpty() }
    val syncing = store.modelsBusy ||
        (state.refreshing && connection == null && state.connectionError == null)
    val phase = when {
        state.awaitingChoice -> ModelAccessPhase.Awaiting
        syncing -> ModelAccessPhase.Syncing
        state.connectionError != null -> ModelAccessPhase.Failed
        connection != null -> ModelAccessPhase.Connected
        else -> ModelAccessPhase.None
    }
    val statusLabel = when (phase) {
        ModelAccessPhase.Awaiting -> stringResource(R.string.maple_model_access_state_awaiting)
        ModelAccessPhase.Connected -> stringResource(R.string.maple_account_models_state_connected)
        ModelAccessPhase.Syncing -> stringResource(R.string.maple_account_models_state_syncing)
        ModelAccessPhase.Failed -> stringResource(R.string.maple_state_failed)
        ModelAccessPhase.None -> stringResource(R.string.maple_account_models_state_none)
    }
    val tone = when (phase) {
        ModelAccessPhase.Awaiting -> MapleTone.Accent
        ModelAccessPhase.Connected -> MapleTone.Positive
        ModelAccessPhase.Syncing -> MapleTone.Accent
        ModelAccessPhase.Failed -> MapleTone.Danger
        ModelAccessPhase.None -> MapleTone.Neutral
    }
    val summary = when (phase) {
        ModelAccessPhase.Awaiting -> stringResource(R.string.maple_model_access_card_summary)
        ModelAccessPhase.Syncing -> stringResource(
            if (connection == null) R.string.maple_account_models_connecting else R.string.maple_account_models_resyncing,
            group,
        )
        ModelAccessPhase.Failed -> stringResource(
            if (connection != null) R.string.maple_account_models_failed_kept else R.string.maple_account_models_failed,
        )
        ModelAccessPhase.Connected -> connection?.let {
            pluralStringResource(R.plurals.maple_account_models_connected, it.modelCount, it.modelCount, it.group)
        }.orEmpty()
        ModelAccessPhase.None -> stringResource(R.string.maple_account_models_none)
    }
    val resync = phase == ModelAccessPhase.Connected || (phase == ModelAccessPhase.Syncing && connection != null)
    val actionModifier = Modifier
        .padding(horizontal = CardPadding)
        .padding(vertical = MapleDimens.IconEndPadding)
        .fillMaxWidth()

    SettingsGroupCard {
        BasicComponent(
            title = stringResource(R.string.maple_account_models_row),
            summary = summary,
            startAction = { SettingsIcon(icon = Icons.Rounded.Hub) },
            endActions = { StatusText(text = statusLabel, tone = tone) },
        )
        MapleExpand(visible = connection != null) {
            shownConnection?.let { current ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    BasicComponent(
                        title = stringResource(R.string.maple_account_models_count_title),
                        endActions = {
                            StatusText(
                                text = pluralStringResource(
                                    R.plurals.maple_account_models_count,
                                    current.modelCount,
                                    current.modelCount,
                                ),
                            )
                        },
                    )
                    BasicComponent(
                        title = stringResource(R.string.maple_account_models_key),
                        summary = current.tokenName.takeIf { it.isNotBlank() },
                        endActions = { StatusText(text = current.maskedKey) },
                    )
                    BasicComponent(
                        title = stringResource(R.string.maple_account_models_synced_at),
                        endActions = { StatusText(text = formatDateTime(context, current.syncedAtMillis)) },
                    )
                }
            }
        }
        MapleInlineError(message = state.connectionError)
        MapleCrossfade(state = (phase == ModelAccessPhase.Awaiting) to resync, modifier = Modifier.fillMaxWidth()) { (awaiting, secondary) ->
            when {
                // 还没选择模型与分组：打开选择面板，确认后才创建密钥。
                awaiting -> MaplePrimaryButton(
                    text = stringResource(R.string.maple_model_access_open),
                    onClick = MapleModelAccessPrompt::open,
                    modifier = actionModifier,
                )
                secondary -> MapleSecondaryButton(
                    text = stringResource(R.string.maple_account_models_sync),
                    onClick = store::syncModels,
                    enabled = !syncing,
                    modifier = actionModifier,
                )
                else -> MaplePrimaryButton(
                    text = stringResource(
                        if (phase == ModelAccessPhase.Failed) R.string.maple_action_retry else R.string.maple_account_models_connect,
                    ),
                    onClick = store::syncModels,
                    loading = syncing,
                    modifier = actionModifier,
                )
            }
        }
        MapleArrowPreference(
            title = stringResource(R.string.maple_account_providers),
            summary = stringResource(R.string.maple_account_providers_summary),
            icon = Icons.Rounded.Tune,
            onClick = { onNavigate(AppRoute.ModelProviders) },
        )
    }
}

/**
 * 分组：账户可用分组多于一个、且已经选过时出现。点按打开“选择模型与分组”面板，
 * 与登录后的选择是同一个面板；确认后账户层按新分组重新同步模型。
 */
@Composable
private fun GroupSection(
    state: MapleAccountState.SignedIn,
    store: MapleAccountOverviewStore,
) {
    MapleExpand(visible = state.groups.size > 1 && !state.awaitingChoice) {
        Column(modifier = Modifier.fillMaxWidth()) {
            SmallTitle(text = stringResource(R.string.maple_account_group_title))
            SettingsGroupCard {
                GroupRow(state = state, store = store)
                // 接入失败的原因已在模型接入卡片里，这里不重复同一句。
                MapleInlineError(message = store.groupError?.takeIf { it != state.connectionError })
            }
        }
    }
}

@Composable
private fun GroupRow(
    state: MapleAccountState.SignedIn,
    store: MapleAccountOverviewStore,
) {
    val selected = store.switchingGroup ?: state.selectedGroup
    val group = state.groups.firstOrNull { it.name == selected }
    val label = when {
        group == null -> selected
        group.automatic -> stringResource(R.string.maple_account_group_option_auto, group.name)
        else -> stringResource(R.string.maple_account_group_option, group.name, formatRatio(group.ratio))
    }
    val switching = store.switchingGroup
    val summary = when {
        switching != null -> stringResource(R.string.maple_account_group_switching, switching)
        group != null && group.description.isNotBlank() -> group.description
        else -> stringResource(R.string.maple_account_group_summary)
    }
    MapleArrowPreference(
        title = stringResource(R.string.maple_account_group_row),
        summary = summary,
        icon = Icons.Rounded.Layers,
        enabled = !store.modelsBusy,
        endActions = { StatusText(text = label) },
        onClick = MapleModelAccessPrompt::open,
    )
}

@Composable
private fun LinksCard(
    linkError: String?,
    onRedeem: () -> Unit,
    onNavigate: (AppRoute) -> Unit,
    onOpenLink: (String) -> Unit,
) {
    SettingsGroupCard {
        MapleArrowPreference(
            title = stringResource(R.string.maple_route_account_usage),
            summary = stringResource(R.string.maple_account_usage_summary),
            icon = Icons.Rounded.Insights,
            onClick = { onNavigate(AppRoute.MapleAccountUsage) },
        )
        // 兑换码充值：打开兑换弹窗；在线充值在上方余额卡片里。
        MapleArrowPreference(
            title = stringResource(R.string.maple_account_redeem),
            summary = stringResource(R.string.maple_account_redeem_summary),
            icon = Icons.Rounded.Redeem,
            onClick = onRedeem,
        )
        MapleArrowPreference(
            title = stringResource(R.string.maple_route_account_orders),
            summary = stringResource(R.string.maple_account_topup_orders_summary),
            icon = Icons.AutoMirrored.Rounded.ReceiptLong,
            onClick = { onNavigate(AppRoute.MapleAccountOrders) },
        )
        MapleArrowPreference(
            title = stringResource(R.string.maple_account_pricing),
            summary = stringResource(R.string.maple_account_pricing_summary),
            icon = Icons.Rounded.ShoppingBag,
            onClick = { onOpenLink(MapleBrand.PRICING_URL) },
        )
        MapleArrowPreference(
            title = stringResource(R.string.maple_account_console),
            summary = stringResource(R.string.maple_account_console_summary),
            icon = Icons.Rounded.Dashboard,
            onClick = { onOpenLink(MapleBrand.CONSOLE_URL) },
        )
        MapleArrowPreference(
            title = stringResource(R.string.maple_account_support),
            summary = stringResource(R.string.maple_account_support_summary),
            icon = Icons.Rounded.SupportAgent,
            onClick = { onOpenLink(MapleBrand.SUPPORT_URL) },
        )
        MapleInlineError(message = linkError)
    }
}

@Composable
private fun SignOutCard(
    enabled: Boolean,
    onSignOut: () -> Unit,
) {
    SettingsGroupCard {
        BasicComponent(
            title = stringResource(R.string.maple_action_sign_out),
            titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.error),
            onClick = rememberHapticClick(onSignOut),
            enabled = enabled,
        )
    }
}

/** 兑换码充值：成功显示到账额度并清空输入框，失败原样显示服务端原因，弹窗留在原处。 */
@Composable
internal fun MapleRedeemDialog(
    show: Boolean,
    store: MapleAccountOverviewStore,
    code: TextFieldState,
    status: MapleServiceStatus,
    onDismiss: () -> Unit,
) {
    val canSubmit = !store.redeeming && code.text.isNotBlank()
    val submit: () -> Unit = {
        if (canSubmit) store.redeem(code.text.toString()) { code.clearText() }
    }
    val redeemed = store.redeemedQuota?.let {
        stringResource(R.string.maple_account_redeemed, MapleQuotaFormat.format(it, status))
    }
    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_account_redeem_title),
        summary = stringResource(R.string.maple_account_redeem_summary),
        onDismissRequest = { if (!store.redeeming) onDismiss() },
        onDismissFinished = {
            code.clearText()
            store.clearRedeemResult()
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            GlassTextField(
                state = code,
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(R.string.maple_account_redeem_field),
                enabled = !store.redeeming,
                inputTransformation = TrimWhitespace,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                onKeyboardAction = { submit() },
                lineLimits = TextFieldLineLimits.SingleLine,
            )
            AccountMessage(text = redeemed, tone = MapleTone.Positive)
            AccountMessage(text = store.redeemError, tone = MapleTone.Danger)
            DialogActions(
                confirmText = stringResource(
                    if (store.redeeming) R.string.maple_account_redeeming else R.string.maple_account_redeem_submit,
                ),
                onCancel = onDismiss,
                onConfirm = submit,
                modifier = Modifier.padding(top = MapleDimens.GroupSpacing),
                cancelText = stringResource(R.string.maple_action_close),
                cancelEnabled = !store.redeeming,
                confirmEnabled = canSubmit,
            )
        }
    }
}

/**
 * 退出登录确认。勾选项对应账户层的 removeProvider：不勾时 Maple_AI 服务商保留密钥与模型，
 * 对话照常可用；勾选则一并从本机移除。
 */
@Composable
internal fun MapleSignOutDialog(
    show: Boolean,
    removeProvider: Boolean,
    onRemoveProviderChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val haptics = rememberMapleHaptics()
    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_account_sign_out_title),
        summary = stringResource(R.string.maple_account_sign_out_summary),
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 整行可点：勾选框只负责显示，触感在行点击时按开关语义给出，不会与勾选框自带的叠加。
            BasicComponent(
                title = stringResource(R.string.maple_account_sign_out_remove),
                startAction = {
                    Checkbox(
                        state = ToggleableState(removeProvider),
                        onClick = null,
                        modifier = Modifier.padding(end = MapleDimens.IconEndPadding),
                    )
                },
                insideMargin = PaddingValues(vertical = MapleDimens.IconEndPadding),
                onClick = {
                    haptics.toggle(!removeProvider)
                    onRemoveProviderChange(!removeProvider)
                },
                role = Role.Checkbox,
            )
            DialogActions(
                confirmText = stringResource(R.string.maple_action_sign_out),
                onCancel = onDismiss,
                onConfirm = onConfirm,
                modifier = Modifier.padding(top = MapleDimens.GroupSpacing),
                destructive = true,
            )
        }
    }
}
