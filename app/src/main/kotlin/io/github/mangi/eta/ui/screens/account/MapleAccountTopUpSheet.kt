package io.github.mangi.eta.ui.screens.account

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleQuotaFormat
import io.github.mangi.eta.data.account.MapleServiceStatus
import io.github.mangi.eta.data.account.MapleTopUpInfo
import io.github.mangi.eta.data.account.MapleTopUpMethod
import io.github.mangi.eta.data.account.MapleTopUpPayment
import io.github.mangi.eta.data.account.MapleTopUpProduct
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.ChoiceChip
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.StatusText
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 卡片内自绘内容的边距；MIUIX 行组件自带同样的边距。 */
private val CardPadding = MapleDimens.CardContentPadding

/** 面板最高占窗口的比例；内容更长时在面板内滚动。 */
private const val SHEET_MAX_HEIGHT_FRACTION = 0.82f

/**
 * 在线充值面板，从账户页“充值”一行打开：数量（预设 + 输入）、支付方式、应付金额、下单。
 * 下单成功后直接展示原生付款资料或打开浏览器收银台；回来后核对订单与余额。
 * 兑换码在余额卡片里、充值订单在账户页“更多”分组里，这里不再重复。
 */
@Composable
internal fun MapleTopUpSheet(
    show: Boolean,
    store: MapleAccountTopUpStore,
    status: MapleServiceStatus,
    amountField: TextFieldState,
    onDismiss: () -> Unit,
    onPayment: (MapleTopUpPayment) -> Unit,
    onAbandonOrder: () -> Unit = {},
) {
    // 在弹层外读取宿主高度，避免把弹层自己的测量高度再次按比例缩短。
    val maxHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } * SHEET_MAX_HEIGHT_FRACTION
    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
        title = stringResource(R.string.maple_account_top_up),
        // 下单进行中不允许收起：结果要落在面板里（失败原因）或由账户页接着打开支付页。
        allowDismiss = !store.busy,
        onDismissRequest = { if (!store.busy) onDismiss() },
        insideMargin = DpSize(0.dp, 0.dp),
    ) { contentPadding ->
        TopUpSheetContent(
            store = store,
            status = status,
            amountField = amountField,
            contentPadding = contentPadding,
            maxHeight = maxHeight,
            onPayment = onPayment,
            onDismiss = onDismiss,
            onAbandonOrder = onAbandonOrder,
        )
    }
}

@Composable
internal fun TopUpSheetContent(
    store: MapleAccountTopUpStore,
    status: MapleServiceStatus,
    amountField: TextFieldState,
    contentPadding: PaddingValues,
    maxHeight: Dp,
    onPayment: (MapleTopUpPayment) -> Unit,
    onDismiss: () -> Unit,
    onAbandonOrder: () -> Unit = {},
) {
    val ready = (store.load as? MapleTopUpLoad.Ready)?.info
    val method = ready?.let { store.selectedMethod(it) }
    val currentMethod by rememberUpdatedState(method)
    // 数量或方式变化时询价（Store 内部去抖）；面板关闭时停止跟随。
    LaunchedEffect(store, amountField) {
        snapshotFlow { Triple(amountField.text.toString().trim().toLongOrNull(), currentMethod, store.load to store.refreshingInfo) }
            .distinctUntilChanged()
            .collect { (amount, selected, _) -> store.requestQuote(selected, amount) }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .navigationBarsPadding()
            .padding(top = MapleDimens.IconEndPadding),
    ) {
        MapleCrossfade(state = store.nativePayment, modifier = Modifier.fillMaxWidth(), transform = MapleMotion.StateSwap) { payment ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
                if (payment != null) {
                    MapleNativePaymentContent(payment, store, status, onPayment, onDismiss, onAbandonOrder)
                } else {
                    store.reloadError?.let { message ->
                        SettingsGroupCard {
                            MapleErrorState(
                                message = message,
                                title = stringResource(R.string.maple_account_topup_failed),
                                onAction = { store.reload() },
                            )
                        }
                    }
                    if (store.refreshingInfo && store.load is MapleTopUpLoad.Ready) {
                        MapleLoadingState(text = stringResource(R.string.maple_account_topup_loading))
                    }
                    MapleCrossfade(
                        state = store.load,
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.TopCenter,
                        transform = MapleMotion.StateSwap,
                    ) { load ->
                        when (load) {
                            MapleTopUpLoad.Loading -> SettingsGroupCard {
                                MapleLoadingState(text = stringResource(R.string.maple_account_topup_loading))
                            }
                            is MapleTopUpLoad.Failed -> SettingsGroupCard {
                                MapleErrorState(
                                    message = load.message,
                                    title = stringResource(R.string.maple_account_topup_failed),
                                    onAction = { store.reload() },
                                )
                            }
                            is MapleTopUpLoad.Ready -> if (load.info.onlineAvailable) {
                                OnlineTopUp(
                                    info = load.info,
                                    status = status,
                                    store = store,
                                    amountField = amountField,
                                    onPayment = onPayment,
                                )
                            } else {
                                // 线上未开启时如实展示，不自动打开网站。
                                SettingsGroupCard {
                                    BasicComponent(
                                        title = stringResource(R.string.maple_account_topup_unavailable),
                                        summary = stringResource(R.string.maple_account_topup_unavailable_summary),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 到账额度：按货币计数时一个单位等于 quota_per_unit 额度；按原始额度计数时就是数量本身。 */
private fun creditedQuota(amount: Long, info: MapleTopUpInfo, status: MapleServiceStatus): Long =
    if (info.amountInTokens) amount else (amount * status.quotaPerUnit).toLong()

/** 数量的显示：与到账额度用同一套格式（货币或原始额度）。 */
private fun amountLabel(amount: Long, info: MapleTopUpInfo, status: MapleServiceStatus): String =
    MapleQuotaFormat.format(creditedQuota(amount, info, status), status)

@Composable
private fun OnlineTopUp(
    info: MapleTopUpInfo,
    status: MapleServiceStatus,
    store: MapleAccountTopUpStore,
    amountField: TextFieldState,
    onPayment: (MapleTopUpPayment) -> Unit,
) {
    val method = store.selectedMethod(info)
    val amount = amountField.text.toString().trim().toLongOrNull()
    val belowMinimum = method != null && amount != null && amount < method.minAmount
    val unsupportedAmount = method != null && amount != null && !belowMinimum && !info.allowsAmount(method, amount)
    val quote = store.quote as? MapleTopUpQuote.Ready
    val canPay = !store.busy && !store.refreshingInfo && store.reloadError == null &&
        (store.hasUnresolvedOrder || method != null && amount != null && !belowMinimum && !unsupportedAmount &&
            quote != null && quote.amount == amount && quote.methodKey == method.key)
    val submit: () -> Unit = {
        if (store.hasUnresolvedOrder) store.checkResult(fromUser = true)
        else if (canPay && method != null && amount != null) store.pay(method, amount, onPayment)
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        if (info.methods.isNotEmpty()) {
            SmallTitle(text = stringResource(R.string.maple_account_topup_amount_title))
            SettingsGroupCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = CardPadding),
                ) {
                    PresetRow(
                        info = info,
                        status = status,
                        selected = amount,
                        enabled = !store.busy && !store.refreshingInfo,
                        onSelect = { preset -> amountField.setTextAndPlaceCursorAtEnd(preset.toString()) },
                    )
                    // 与兑换码弹窗同一种浮层输入框。
                    GlassTextField(
                        state = amountField,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = if (info.presets.isEmpty()) 0.dp else MapleDimens.GroupSpacing)
                            .padding(horizontal = CardPadding),
                        label = stringResource(
                            if (info.amountInTokens) {
                                R.string.maple_account_topup_amount_tokens
                            } else {
                                R.string.maple_account_topup_amount_units
                            },
                        ),
                        enabled = !store.busy && !store.refreshingInfo,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        onKeyboardAction = { submit() },
                        lineLimits = TextFieldLineLimits.SingleLine,
                    )
                    if (info.customAmountMax != null) {
                        Text(
                            text = stringResource(R.string.maple_account_topup_custom_range, amountLabel(info.customAmountMax, info, status)),
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(horizontal = CardPadding, vertical = MapleDimens.IconEndPadding),
                        )
                    }
                    MapleInlineError(message = if (unsupportedAmount) stringResource(R.string.maple_account_topup_amount_not_supported) else null)
                    QuoteLines(
                        info = info,
                        status = status,
                        amount = amount,
                        method = method,
                        quote = store.quote,
                        onRetry = { store.requestQuote(method, amount) },
                    )
                }
            }
            SmallTitle(text = stringResource(R.string.maple_account_topup_method_title))
            SettingsGroupCard {
                info.methods.forEach { option ->
                    RadioButtonPreference(
                        title = option.name,
                        summary = stringResource(
                            R.string.maple_account_topup_method_minimum,
                            amountLabel(option.minAmount, info, status),
                        ),
                        selected = option.key == method?.key,
                        onClick = { store.selectMethod(option.key) },
                        enabled = !store.busy && !store.refreshingInfo,
                    )
                }
                MapleInlineError(message = store.payError?.takeIf { store.buyingProduct == null })
                MaplePrimaryButton(
                    text = stringResource(
                        if (store.hasUnresolvedOrder) R.string.maple_account_topup_check_again else R.string.maple_account_topup_pay,
                    ),
                    onClick = submit,
                    enabled = canPay,
                    loading = store.paying || store.hasUnresolvedOrder && store.check == MapleTopUpCheck.Checking,
                    modifier = Modifier
                        .padding(CardPadding)
                        .fillMaxWidth(),
                )
            }
        }
        if (info.products.isNotEmpty()) {
            SmallTitle(text = stringResource(R.string.maple_account_topup_products_title))
            SettingsGroupCard {
                info.products.forEach { product ->
                    ProductRow(
                        product = product,
                        status = status,
                        buying = store.buyingProduct == product.productId,
                        enabled = !store.busy && !store.hasUnresolvedOrder && !store.refreshingInfo && store.reloadError == null,
                        onBuy = { store.buy(product, onPayment) },
                    )
                }
                if (info.methods.isEmpty()) MapleInlineError(message = store.payError)
            }
        }
    }
}

/** 预设数量：横向滚动的胶囊，带折扣的标出优惠；选中与输入框里的数量一致。 */
@Composable
private fun PresetRow(
    info: MapleTopUpInfo,
    status: MapleServiceStatus,
    selected: Long?,
    enabled: Boolean,
    onSelect: (Long) -> Unit,
) {
    if (info.presets.isEmpty()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = CardPadding),
        horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        info.presets.forEach { preset ->
            val label = amountLabel(preset.amount, info, status)
            val percentOff = ((1.0 - preset.discount) * PERCENT).roundToInt()
            ChoiceChip(
                text = if (percentOff in 1 until PERCENT) {
                    stringResource(R.string.maple_account_topup_preset_discount, label, percentOff)
                } else {
                    label
                },
                selected = selected == preset.amount,
                onClick = { onSelect(preset.amount) },
                enabled = enabled,
            )
        }
    }
}

/** 到账额度、最低额提示与应付金额。应付金额只采用服务端给出的数字，不在本机估算。 */
@Composable
private fun QuoteLines(
    info: MapleTopUpInfo,
    status: MapleServiceStatus,
    amount: Long?,
    method: MapleTopUpMethod?,
    quote: MapleTopUpQuote,
    onRetry: () -> Unit,
) {
    val credited = amount?.takeIf { it > 0L }?.let {
        stringResource(R.string.maple_account_topup_credited, amountLabel(it, info, status))
    }
    val minimum = if (method != null && amount != null && amount < method.minAmount) {
        stringResource(
            R.string.maple_account_topup_below_minimum,
            method.name,
            amountLabel(method.minAmount, info, status),
        )
    } else {
        null
    }
    val quoteText = when (quote) {
        MapleTopUpQuote.Idle -> null
        MapleTopUpQuote.Loading -> stringResource(R.string.maple_account_topup_quoting)
        is MapleTopUpQuote.Ready -> stringResource(R.string.maple_account_topup_quote, quote.money)
        is MapleTopUpQuote.Failed -> null
    }
    val padding = Modifier.padding(horizontal = CardPadding)
    AccountMessage(text = credited, tone = MapleTone.Neutral, modifier = padding)
    AccountMessage(text = minimum, tone = MapleTone.Warning, modifier = padding)
    AccountMessage(text = quoteText, tone = MapleTone.Accent, modifier = padding)
    AccountMessage(
        text = (quote as? MapleTopUpQuote.Failed)?.message?.let {
            stringResource(R.string.maple_account_topup_quote_failed, it)
        },
        tone = MapleTone.Danger,
        modifier = padding,
    )
    if (quote is MapleTopUpQuote.Failed) {
        MapleSecondaryButton(
            text = stringResource(R.string.maple_action_retry),
            onClick = onRetry,
            modifier = Modifier.padding(horizontal = CardPadding).fillMaxWidth(),
        )
    }
}

@Composable
private fun ProductRow(
    product: MapleTopUpProduct,
    status: MapleServiceStatus,
    buying: Boolean,
    enabled: Boolean,
    onBuy: () -> Unit,
) {
    BasicComponent(
        title = product.name,
        summary = stringResource(
            R.string.maple_account_topup_product_summary,
            MapleQuotaFormat.format(product.quota, status),
            listOf(product.currency, formatRatio(product.price)).filter { it.isNotBlank() }.joinToString(" "),
        ),
        endActions = {
            MapleInlineButton(
                text = stringResource(
                    if (buying) R.string.maple_account_topup_buying else R.string.maple_account_topup_buy,
                ),
                onClick = onBuy,
                enabled = enabled,
                primary = true,
            )
        },
    )
}

/**
 * 支付页打开后的核对卡片（账户页余额下方）：说明在支付页完成付款、回来后自动核对；
 * 展示最近一笔订单的真实状态，可再次核对或收起。
 */
@Composable
internal fun MaplePaymentCheckCard(
    check: MapleTopUpCheck?,
    status: MapleServiceStatus,
    onCheck: () -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    SettingsGroupCard {
        BasicComponent(
            title = stringResource(R.string.maple_account_topup_waiting),
            summary = stringResource(R.string.maple_account_topup_waiting_summary),
        )
        MapleCrossfade(state = check, modifier = Modifier.fillMaxWidth(), transform = MapleMotion.StateSwap) { shown ->
            when (shown) {
                null -> Unit
                MapleTopUpCheck.Checking -> MapleLoadingState(text = stringResource(R.string.maple_account_topup_checking))
                is MapleTopUpCheck.Failed -> MapleInlineError(
                    message = stringResource(R.string.maple_account_topup_check_failed, shown.message),
                )
                is MapleTopUpCheck.Latest -> {
                    val order = shown.order
                    if (order == null) {
                        BasicComponent(title = stringResource(R.string.maple_account_topup_no_order))
                    } else {
                        BasicComponent(
                            title = stringResource(R.string.maple_account_topup_latest_order),
                            summary = orderSummary(context, order, status),
                            endActions = {
                                val (label, tone) = orderStatusLabel(order)
                                StatusText(text = label, tone = tone)
                            },
                        )
                    }
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(CardPadding),
            verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing),
        ) {
            MapleSecondaryButton(
                text = stringResource(R.string.maple_account_topup_done),
                onClick = onDone,
                modifier = Modifier.fillMaxWidth(),
            )
            MaplePrimaryButton(
                text = stringResource(R.string.maple_account_topup_check_again),
                onClick = onCheck,
                loading = check == MapleTopUpCheck.Checking,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private const val PERCENT = 100
