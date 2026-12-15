package io.github.mangi.eta.ui.screens.account

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.account.MapleServiceStatus
import io.github.mangi.eta.data.account.MapleTopUpPayment
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.TopBarActionButton
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.state.MapleBalanceRecovery
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Refresh

/** 页面整体处于哪种账户状态；只按种类切换，已登录内部的数据变化不触发整页切换。 */
private enum class MapleAccountKind { Restoring, SignedOut, SignedIn }

/**
 * Maple_AI 账户页。内容完全由 [MapleAccountRepository.state] 决定：
 * 启动时读取本机会话（Restoring）→ 未登录表单或已登录总览，三者之间整体淡入淡出切换。
 *
 * 输入框状态与各 Store 放在页面顶层，切换登录 / 注册或状态时不丢已填内容；
 * 登录成功后清掉口令与一次性验证码。
 *
 * 充值也在这一页里完成：余额卡片里的“充值”打开在线充值面板，下单后打开支付页；“兑换码充值”在下方“更多”分组里。
 * 从支付页回来（页面重新进入前台）时在余额下方核对最近一笔订单并刷新余额。
 */
@Composable
internal fun MapleAccountScreen(
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = rememberMapleHaptics()
    val state by MapleAccountRepository.state.collectAsStateWithLifecycle()
    val kind = when (state) {
        MapleAccountState.Restoring -> MapleAccountKind.Restoring
        MapleAccountState.SignedOut -> MapleAccountKind.SignedOut
        is MapleAccountState.SignedIn -> MapleAccountKind.SignedIn
    }
    // 退出登录时已登录内容还要淡出一段，保留最后一份数据，动画期间不会闪空。
    val signedIn = rememberRetained(state as? MapleAccountState.SignedIn)

    val fields = rememberMapleAuthFields()
    // 兑换码只放内存，不写进保存的实例状态。
    val redeemCode = remember { TextFieldState() }
    val authStore = rememberMapleAuthStore()
    val overviewStore = rememberMapleAccountOverviewStore(authStore)
    val topUpStore = rememberMapleAccountTopUpStore()
    val topUpAmount = rememberTextFieldState()

    var linkError by remember { mutableStateOf<String?>(null) }
    var showRedeem by rememberSaveable { mutableStateOf(false) }
    var showSignOut by rememberSaveable { mutableStateOf(false) }
    var removeProvider by rememberSaveable { mutableStateOf(false) }
    var showTopUp by rememberSaveable { mutableStateOf(false) }
    // 已打开支付页、等待用户付款回来：跨越支付页的进出保存，回到这里时据此核对结果。
    var awaitingPayment by rememberSaveable { mutableStateOf(false) }

    MapleFeedbackEffect(authStore.feedback)
    MapleFeedbackEffect(overviewStore.feedback)
    MapleFeedbackEffect(topUpStore.feedback)

    LaunchedEffect(kind) {
        linkError = null
        if (kind == MapleAccountKind.SignedIn) {
            fields.clearSecrets()
            topUpStore.start()
        } else {
            // 不在已登录态时，兑换、充值与退出弹窗没有对象，随之关闭；上一个账户的单次结果一并清掉。
            showRedeem = false
            showSignOut = false
            showTopUp = false
            awaitingPayment = false
            overviewStore.reset()
            topUpStore.reset()
        }
    }
    // 从浏览器或应用内支付页回来时页面重新进入前台：核对最近一笔订单并刷新余额。
    // 只跟随真正的回到前台（以及从支付页返回时页面重新进入），刚点下“去支付”时不核对。
    val awaiting by rememberUpdatedState((awaitingPayment || topUpStore.hasUnresolvedOrder) && kind == MapleAccountKind.SignedIn)
    LifecycleResumeEffect(topUpStore) {
        if (awaiting) topUpStore.checkResult()
        onPauseOrDispose { }
    }
    // 未决订单转入既有结果卡，收起充值面板以展示真实核对状态。
    LaunchedEffect(topUpStore.check) {
        if (topUpStore.check != null && topUpStore.nativePayment == null) showTopUp = false
    }

    val openLink: (String) -> Unit = { url ->
        val error = openMapleLink(context, url)
        linkError = error
        if (error != null) haptics.reject()
    }
    val openPayment: (MapleTopUpPayment) -> Unit = { payment ->
        when (payment) {
            is MapleTopUpPayment.Native -> {
                awaitingPayment = true
                val error = payment.paymentUrl?.let { openMapleLink(context, it) }
                showTopUp = error != null || payment.paymentUrl == null || payment.qrCode != null || payment.transfer != null
                if (error != null) topUpStore.paymentOpenFailed(error) else topUpStore.paymentOpened()
            }
            is MapleTopUpPayment.OpenUrl -> {
                // 打不开浏览器时面板留在原处，原因显示在支付按钮下方。
                val error = openMapleLink(context, payment.url)
                if (error == null) {
                    showTopUp = false
                    awaitingPayment = true
                } else {
                    topUpStore.paymentOpenFailed(error)
                }
            }
            is MapleTopUpPayment.SubmitForm -> {
                showTopUp = false
                awaitingPayment = true
                onNavigate(AppRoute.MapleAccountPayment(url = payment.url, fields = payment.fields))
            }
        }
    }
    // 每次打开都刷新云端金额与支付方式；已有订单继续展示，不重复下单。
    val openTopUp: () -> Unit = {
        if (topUpStore.hasUnresolvedOrder && topUpStore.nativePayment == null) {
            topUpStore.checkResult(fromUser = true)
        }
        topUpStore.reload(fromUser = false)
        showTopUp = true
    }
    // 从余额不足的提示进来：登录后直接拉起充值面板。
    val topUpRequested by MapleBalanceRecovery.topUpRequested.collectAsStateWithLifecycle()
    LaunchedEffect(kind, topUpRequested) {
        if (kind == MapleAccountKind.SignedIn && topUpRequested && MapleBalanceRecovery.consumeTopUpRequest()) {
            openTopUp()
        }
    }

    ScaffoldPage(
        title = stringResource(R.string.maple_route_account),
        onBack = onBack,
        actions = {
            MapleCrossfade(state = kind == MapleAccountKind.SignedIn, contentAlignment = Alignment.CenterEnd) { shown ->
                if (shown) {
                    TopBarActionButton(
                        icon = MiuixIcons.Glass.Refresh,
                        contentDescription = stringResource(R.string.maple_action_refresh),
                        onClick = {
                            overviewStore.refresh()
                            topUpStore.reload(fromUser = false)
                        },
                        enabled = signedIn?.refreshing != true,
                    )
                }
            }
        },
        overlay = {
            MapleHumanVerificationDialog(authStore) {
                authStore.cancelNativeAction()
                overviewStore.cancelCheckIn()
            }
            MapleTokenVerificationDialog(
                verification = (state as? MapleAccountState.SignedIn)?.inferenceVerification?.takeIf {
                    it.purpose == io.github.mangi.eta.data.account.MapleInferencePurpose.CHAT
                },
            )
            MapleTwoFactorDialog(
                show = authStore.twoFactorVisible && kind == MapleAccountKind.SignedOut,
                store = authStore,
                code = fields.twoFactorCode,
            )
            MapleRedeemDialog(
                show = showRedeem && kind == MapleAccountKind.SignedIn,
                store = overviewStore,
                code = redeemCode,
                status = signedIn?.status ?: MapleServiceStatus.Default,
                onDismiss = { showRedeem = false },
            )
            MapleTopUpSheet(
                show = showTopUp && kind == MapleAccountKind.SignedIn,
                store = topUpStore,
                status = signedIn?.status ?: MapleServiceStatus.Default,
                amountField = topUpAmount,
                onDismiss = { showTopUp = false },
                onPayment = openPayment,
                // 放弃订单后不再等待它的结果：回到前台时不核对这笔订单，面板停在金额与方式选择。
                onAbandonOrder = { awaitingPayment = false },
            )
            MapleSignOutDialog(
                show = showSignOut && kind == MapleAccountKind.SignedIn,
                removeProvider = removeProvider,
                onRemoveProviderChange = { removeProvider = it },
                onDismiss = { showSignOut = false },
                onConfirm = {
                    showSignOut = false
                    overviewStore.signOut(removeProvider)
                },
            )
        },
    ) {
        item(key = "maple_account_content", contentType = "maple_account_content") {
            MapleCrossfade(
                state = kind,
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
                transform = MapleMotion.StateSwap,
            ) { target ->
                when (target) {
                    MapleAccountKind.Restoring -> MapleLoadingState(
                        text = stringResource(R.string.maple_account_restoring),
                    )
                    MapleAccountKind.SignedOut -> MapleAccountSignedOutContent(
                        store = authStore,
                        fields = fields,
                        linkError = linkError,
                        onOpenLink = openLink,
                        onNavigate = onNavigate,
                    )
                    MapleAccountKind.SignedIn -> signedIn?.let { account ->
                        MapleAccountSignedInContent(
                            state = account,
                            store = overviewStore,
                            linkError = linkError,
                            onNavigate = onNavigate,
                            onOpenLink = openLink,
                            onRedeem = { showRedeem = true },
                            topUpStore = topUpStore,
                            awaitingPayment = awaitingPayment || topUpStore.check != null,
                            onTopUp = openTopUp,
                            onPaymentDone = {
                                awaitingPayment = false
                                topUpStore.dismissCheck()
                            },
                            onSignOut = {
                                // 每次打开确认框都从“保留密钥与模型”开始，避免沿用上次的勾选。
                                removeProvider = false
                                showSignOut = true
                            },
                        )
                    }
                }
            }
        }
    }
}
