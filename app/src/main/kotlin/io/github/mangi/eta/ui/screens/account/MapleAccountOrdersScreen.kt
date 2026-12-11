package io.github.mangi.eta.ui.screens.account

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.account.MapleQuotaFormat
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleServiceStatus
import io.github.mangi.eta.data.account.MapleTopUpOrder
import io.github.mangi.eta.data.account.MapleTopUpStatus
import io.github.mangi.eta.ui.components.FooterHint
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.TopBarActionButton
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Refresh

/** 首屏的读取结果；翻页有自己的进行中与失败状态，不影响已显示的订单。 */
internal sealed interface MapleOrdersLoad {
    data object Loading : MapleOrdersLoad

    data class Failed(val message: String) : MapleOrdersLoad

    data object Loaded : MapleOrdersLoad
}

/**
 * 充值订单的分页状态，与用量明细同一套规则：同一时间只有一个请求，按 id 去重，
 * 刷新失败保留已加载的订单并单独给出原因。
 */
@Stable
internal class MapleAccountOrdersStore(private val scope: CoroutineScope) {
    private val events = MutableSharedFlow<MapleFeedback>(extraBufferCapacity = FEEDBACK_BUFFER)
    val feedback: SharedFlow<MapleFeedback> = events.asSharedFlow()

    var load by mutableStateOf<MapleOrdersLoad>(MapleOrdersLoad.Loading)
        private set
    var items by mutableStateOf<List<MapleTopUpOrder>>(emptyList())
        private set
    var total by mutableIntStateOf(0)
        private set
    var hasMore by mutableStateOf(false)
        private set
    var reloading by mutableStateOf(false)
        private set
    var reloadError by mutableStateOf<String?>(null)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var loadMoreError by mutableStateOf<String?>(null)
        private set

    val canAutoLoad: Boolean
        get() = load == MapleOrdersLoad.Loaded && hasMore && !loadingMore && !reloading && loadMoreError == null

    private var nextPage = FIRST_PAGE
    private var job: Job? = null
    private var started = false

    fun start() {
        if (started) return
        started = true
        reload(fromUser = false)
    }

    fun reload(fromUser: Boolean = true) {
        if (reloading) return
        job?.cancel()
        loadingMore = false
        reloading = true
        reloadError = null
        if (items.isEmpty()) load = MapleOrdersLoad.Loading
        job = scope.launch {
            try {
                when (val result = withContext(Dispatchers.IO) {
                    MapleAccountRepository.topUpOrders(page = FIRST_PAGE, pageSize = PAGE_SIZE)
                }) {
                    is MapleResult.Success -> {
                        val page = result.value
                        items = withContext(Dispatchers.Default) { page.items.distinctBy { it.id } }
                        total = page.total
                        hasMore = page.hasMore && page.items.isNotEmpty()
                        nextPage = page.page + 1
                        loadMoreError = null
                        load = MapleOrdersLoad.Loaded
                    }
                    is MapleResult.Failure -> {
                        if (items.isEmpty()) load = MapleOrdersLoad.Failed(result.message) else reloadError = result.message
                        if (fromUser) emit(MapleFeedback.Reject)
                    }
                }
            } finally {
                reloading = false
            }
        }
    }

    fun loadMore(fromUser: Boolean = false) {
        if (load != MapleOrdersLoad.Loaded || !hasMore || loadingMore || reloading) return
        loadingMore = true
        loadMoreError = null
        val page = nextPage
        job = scope.launch {
            try {
                when (val result = withContext(Dispatchers.IO) {
                    MapleAccountRepository.topUpOrders(page = page, pageSize = PAGE_SIZE)
                }) {
                    is MapleResult.Success -> {
                        val value = result.value
                        val previous = items
                        items = withContext(Dispatchers.Default) {
                            val known = previous.mapTo(HashSet()) { it.id }
                            previous + value.items.filter { known.add(it.id) }
                        }
                        total = value.total
                        hasMore = value.hasMore && value.items.isNotEmpty()
                        nextPage = value.page + 1
                    }
                    is MapleResult.Failure -> {
                        loadMoreError = result.message
                        if (fromUser) emit(MapleFeedback.Reject)
                    }
                }
            } finally {
                loadingMore = false
            }
        }
    }

    private fun emit(event: MapleFeedback) {
        events.tryEmit(event)
    }

    private companion object {
        const val FEEDBACK_BUFFER = 4
        const val FIRST_PAGE = 1
        const val PAGE_SIZE = 20
    }
}

@Composable
internal fun rememberMapleAccountOrdersStore(): MapleAccountOrdersStore {
    val scope = rememberCoroutineScope()
    return remember(scope) { MapleAccountOrdersStore(scope) }
}

private sealed interface OrdersBlock {
    data object Loading : OrdersBlock

    data class Failed(val message: String) : OrdersBlock

    data object Empty : OrdersBlock
}

private sealed interface OrdersFooter {
    data object Idle : OrdersFooter

    data object LoadingMore : OrdersFooter

    data class Failed(val message: String) : OrdersFooter

    data class End(val total: Int) : OrdersFooter
}

/** 充值订单：时间、方式、数量与实付金额，行尾是服务端的订单状态（待支付、已到账、已过期、失败）。 */
@Composable
internal fun MapleAccountOrdersScreen(onBack: () -> Unit) {
    val store = rememberMapleAccountOrdersStore()
    val accountState by MapleAccountRepository.state.collectAsStateWithLifecycle()
    val status = (accountState as? MapleAccountState.SignedIn)?.status ?: MapleServiceStatus.Default
    val listState = rememberLazyListState()

    MapleFeedbackEffect(store.feedback)
    LaunchedEffect(store) { store.start() }
    LaunchedEffect(store, listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            store.canAutoLoad && lastVisible >= info.totalItemsCount - LOAD_AHEAD
        }
            .distinctUntilChanged()
            .filter { it }
            .collect { store.loadMore() }
    }

    val load = store.load
    val block: OrdersBlock? = when (load) {
        MapleOrdersLoad.Loading -> OrdersBlock.Loading
        is MapleOrdersLoad.Failed -> OrdersBlock.Failed(load.message)
        MapleOrdersLoad.Loaded -> if (store.items.isEmpty()) OrdersBlock.Empty else null
    }
    val footer: OrdersFooter = when {
        store.loadingMore -> OrdersFooter.LoadingMore
        store.loadMoreError != null -> OrdersFooter.Failed(store.loadMoreError.orEmpty())
        store.hasMore -> OrdersFooter.Idle
        else -> OrdersFooter.End(store.total)
    }

    ScaffoldPage(
        title = stringResource(R.string.maple_route_account_orders),
        onBack = onBack,
        listState = listState,
        actions = {
            TopBarActionButton(
                icon = MiuixIcons.Glass.Refresh,
                contentDescription = stringResource(R.string.maple_action_refresh),
                onClick = { store.reload() },
                enabled = !store.reloading,
            )
        },
    ) {
        item(key = "orders_reload_error", contentType = "orders_reload_error") {
            MapleInlineError(
                message = store.reloadError?.let { stringResource(R.string.maple_account_orders_reload_failed, it) },
                modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal),
            )
        }
        if (block != null) {
            item(key = "orders_block", contentType = "orders_block") {
                Box(modifier = mapleAnimateItem(Modifier.fillMaxWidth())) {
                    MapleCrossfade(
                        state = block,
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.TopCenter,
                        transform = MapleMotion.StateSwap,
                    ) { shown ->
                        when (shown) {
                            OrdersBlock.Loading -> SettingsGroupCard {
                                MapleLoadingState(text = stringResource(R.string.maple_account_orders_loading))
                            }
                            is OrdersBlock.Failed -> SettingsGroupCard {
                                MapleErrorState(
                                    message = shown.message,
                                    title = stringResource(R.string.maple_account_orders_failed),
                                    onAction = { store.reload() },
                                )
                            }
                            OrdersBlock.Empty -> ListEmptyState(
                                title = stringResource(R.string.maple_account_orders_empty),
                                summary = stringResource(R.string.maple_account_orders_empty_summary),
                                icon = Icons.AutoMirrored.Rounded.ReceiptLong,
                            )
                        }
                    }
                }
            }
        }
        if (load == MapleOrdersLoad.Loaded) {
            val orders = store.items
            itemsIndexed(
                items = orders,
                key = { _, order -> "order_${order.id}" },
                contentType = { _, _ -> "order_row" },
            ) { index, order ->
                PreferenceGroupItem(
                    isFirst = index == 0,
                    isLast = index == orders.lastIndex,
                    modifier = mapleAnimateItem(),
                ) {
                    OrderRow(order = order, status = status)
                }
            }
            item(key = "orders_footer", contentType = "orders_footer") {
                MapleCrossfade(
                    state = footer,
                    modifier = mapleAnimateItem(Modifier.fillMaxWidth()),
                    contentAlignment = Alignment.TopCenter,
                ) { shown ->
                    when (shown) {
                        OrdersFooter.Idle -> Unit
                        OrdersFooter.LoadingMore -> MapleLoadingState(
                            text = stringResource(R.string.maple_account_orders_loading_more),
                        )
                        is OrdersFooter.Failed -> SettingsGroupCard {
                            BasicComponent(
                                title = stringResource(R.string.maple_account_orders_more_failed),
                                summary = shown.message,
                                endActions = {
                                    MapleInlineButton(
                                        text = stringResource(R.string.maple_action_retry),
                                        onClick = { store.loadMore(fromUser = true) },
                                        primary = true,
                                    )
                                },
                            )
                        }
                        is OrdersFooter.End -> if (store.items.isNotEmpty()) {
                            FooterHint(
                                text = pluralStringResource(
                                    R.plurals.maple_account_orders_all_loaded,
                                    shown.total,
                                    formatCount(shown.total.toLong()),
                                ),
                                modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OrderRow(
    order: MapleTopUpOrder,
    status: MapleServiceStatus,
) {
    val context = LocalContext.current
    val (label, tone) = orderStatusLabel(order)
    BasicComponent(
        title = order.paymentMethod.ifBlank { order.tradeNo },
        summary = orderSummary(context, order, status),
        endActions = { StatusText(text = label, tone = tone) },
    )
}

/**
 * 订单摘要：创建时间、到账额度、实付金额与订单号。订单数量与充值页输入同一单位：
 * 按货币展示时一个单位是 quota_per_unit 额度，按原始额度展示时就是额度本身。
 */
internal fun orderSummary(
    context: Context,
    order: MapleTopUpOrder,
    status: MapleServiceStatus,
): String {
    val credited = if (status.displayInCurrency) (order.amount * status.quotaPerUnit).toLong() else order.amount
    val parts = buildList {
        add(formatDateTime(context, order.createdAtSeconds * MILLIS_PER_SECOND))
        add(context.getString(R.string.maple_account_orders_amount, MapleQuotaFormat.format(credited, status)))
        if (order.money > 0.0) add(context.getString(R.string.maple_account_orders_paid, formatRatio(order.money)))
        if (order.tradeNo.isNotBlank()) add(order.tradeNo)
    }
    return parts.joinToString(SUMMARY_SEPARATOR)
}

/** 订单状态与色调；无法识别的状态显示服务端原文。 */
@Composable
internal fun orderStatusLabel(order: MapleTopUpOrder): Pair<String, MapleTone> = when (order.status) {
    MapleTopUpStatus.Pending -> stringResource(R.string.maple_account_orders_status_pending) to MapleTone.Warning
    MapleTopUpStatus.Success -> stringResource(R.string.maple_account_orders_status_success) to MapleTone.Positive
    MapleTopUpStatus.Failed -> stringResource(R.string.maple_account_orders_status_failed) to MapleTone.Danger
    MapleTopUpStatus.Expired -> stringResource(R.string.maple_account_orders_status_expired) to MapleTone.Neutral
    MapleTopUpStatus.Unknown -> order.rawStatus.ifBlank { stringResource(R.string.maple_account_orders_status_unknown) } to
        MapleTone.Neutral
}

private const val LOAD_AHEAD = 5
private const val MILLIS_PER_SECOND = 1_000L
private const val SUMMARY_SEPARATOR = " · "
