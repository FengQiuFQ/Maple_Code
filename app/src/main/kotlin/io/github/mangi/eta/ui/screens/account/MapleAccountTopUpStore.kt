package io.github.mangi.eta.ui.screens.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.mangi.eta.data.account.MapleAccountMessages
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleTopUpInfo
import io.github.mangi.eta.data.account.MapleTopUpMethod
import io.github.mangi.eta.data.account.MapleTopUpOrder
import io.github.mangi.eta.data.account.MapleTopUpPayment
import io.github.mangi.eta.data.account.MapleTopUpProduct
import io.github.mangi.eta.data.account.MapleTopUpStatus
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.ui.state.MapleBalanceRecovery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/** 充值配置的读取结果。 */
internal sealed interface MapleTopUpLoad {
    data object Loading : MapleTopUpLoad

    data class Failed(val message: String) : MapleTopUpLoad

    data class Ready(val info: MapleTopUpInfo) : MapleTopUpLoad
}

/** 应付金额：随数量与方式变化重新询价，结果只对应发起询价时的那组输入。 */
internal sealed interface MapleTopUpQuote {
    data object Idle : MapleTopUpQuote

    data object Loading : MapleTopUpQuote

    data class Ready(val amount: Long, val methodKey: String, val money: String) : MapleTopUpQuote

    data class Failed(val message: String) : MapleTopUpQuote
}

/** 支付页打开之后、回到应用时核对的结果：最近一笔订单的真实状态。 */
internal sealed interface MapleTopUpCheck {
    data object Checking : MapleTopUpCheck

    data class Latest(val order: MapleTopUpOrder?) : MapleTopUpCheck

    data class Failed(val message: String) : MapleTopUpCheck
}

/**
 * 账户页的充值状态：配置、选择的方式、询价、下单与回来后的核对。随账户页创建，充值面板与核对卡片共用。
 *
 * - 询价随输入去抖，过期的询价结果（输入已变）直接丢弃，不会显示别的数量的价格；
 * - 下单进行中再次点击直接忽略，不会重复下单；
 * - 支付在网关页面完成，应用无法得知何时付完：回到应用时刷新余额并读取最近一笔订单，状态以服务端为准。
 */
@Stable
internal class MapleAccountTopUpStore(
    private val scope: CoroutineScope,
    private val createPayment: suspend (MapleTopUpMethod, Long) -> MapleResult<MapleTopUpPayment> =
        MapleAccountRepository::createTopUpPayment,
    private val findOrder: suspend (String) -> MapleResult<MapleTopUpOrder?> = MapleAccountRepository::topUpOrder,
    private val readInfo: suspend () -> MapleResult<MapleTopUpInfo> = MapleAccountRepository::topUpInfo,
    private val quoteRequest: suspend (MapleTopUpMethod, Long) -> MapleResult<String> = MapleAccountRepository::topUpQuote,
) {
    private val events = MutableSharedFlow<MapleFeedback>(extraBufferCapacity = FEEDBACK_BUFFER)
    val feedback: SharedFlow<MapleFeedback> = events.asSharedFlow()

    var load by mutableStateOf<MapleTopUpLoad>(MapleTopUpLoad.Loading)
        private set
    var reloadError by mutableStateOf<String?>(null)
        private set
    var refreshingInfo by mutableStateOf(false)
        private set
    var nativePayment by mutableStateOf<MapleTopUpPayment.Native?>(null)
        private set
    var selectedKey by mutableStateOf<String?>(null)
        private set
    var quote by mutableStateOf<MapleTopUpQuote>(MapleTopUpQuote.Idle)
        private set
    var paying by mutableStateOf(false)
        private set

    /** 正在下单的商品；同一时间只有一笔。 */
    var buyingProduct by mutableStateOf<String?>(null)
        private set
    var payError by mutableStateOf<String?>(null)
        private set
    var check by mutableStateOf<MapleTopUpCheck?>(null)
        private set
    private var pendingOrderId by mutableStateOf<String?>(null)
    val hasUnresolvedOrder: Boolean get() = pendingOrderId != null

    private var loadJob: Job? = null
    private var quoteJob: Job? = null
    private var checkJob: Job? = null
    private var paymentJob: Job? = null
    private var generation = 0L
    private var started = false

    val busy: Boolean get() = paying || buyingProduct != null

    fun start() {
        if (started) return
        started = true
        reload(fromUser = false)
    }

    /** 读取充值配置；已有配置时失败只给出原因，页面内容不清空。 */
    fun reload(fromUser: Boolean = true) {
        if (loadJob?.isActive == true) return
        reloadError = null
        refreshingInfo = true
        quoteJob?.cancel()
        quote = MapleTopUpQuote.Idle
        if (load !is MapleTopUpLoad.Ready) load = MapleTopUpLoad.Loading
        val attempt = generation
        loadJob = scope.launch {
            try {
                val result = readInfo()
                currentCoroutineContext().ensureActive()
                if (attempt != generation) return@launch
                when (result) {
                    is MapleResult.Success -> {
                        val info = result.value
                        load = MapleTopUpLoad.Ready(info)
                        // 之前选的方式服务端还在就保留，否则选第一种。
                        if (info.methods.none { it.key == selectedKey }) selectedKey = info.methods.firstOrNull()?.key
                    }
                    is MapleResult.Failure -> {
                        if (load is MapleTopUpLoad.Ready) reloadError = result.message else load = MapleTopUpLoad.Failed(result.message)
                        if (fromUser) emit(MapleFeedback.Reject)
                    }
                }
            } finally {
                if (attempt == generation) refreshingInfo = false
            }
        }
    }

    fun selectMethod(key: String) {
        if (busy) return
        selectedKey = key
        payError = null
    }

    fun selectedMethod(info: MapleTopUpInfo): MapleTopUpMethod? =
        info.methods.firstOrNull { it.key == selectedKey } ?: info.methods.firstOrNull()

    /**
     * 输入变化后询价：先等一小段时间，输入停下来才发请求；新的输入会取消上一次。
     * 数量为空或低于最低额时不询价，界面直接提示最低额。
     */
    fun requestQuote(method: MapleTopUpMethod?, amount: Long?) {
        quoteJob?.cancel()
        val info = (load as? MapleTopUpLoad.Ready)?.info
        if (refreshingInfo || reloadError != null || method == null || amount == null || amount < method.minAmount ||
            info?.allowsAmount(method, amount) == false
        ) {
            quote = MapleTopUpQuote.Idle
            return
        }
        val current = quote
        if (current is MapleTopUpQuote.Ready && current.amount == amount && current.methodKey == method.key) return
        quote = MapleTopUpQuote.Loading
        quoteJob = scope.launch {
            delay(QUOTE_DEBOUNCE_MILLIS)
            val result = quoteRequest(method, amount)
            currentCoroutineContext().ensureActive()
            quote = when (result) {
                is MapleResult.Success -> MapleTopUpQuote.Ready(amount, method.key, result.value)
                is MapleResult.Failure -> MapleTopUpQuote.Failed(result.message)
            }
        }
    }

    /** 下单；成功后由界面打开支付页（[onPayment]），并进入“等待支付结果”。 */
    fun pay(method: MapleTopUpMethod, amount: Long, onPayment: (MapleTopUpPayment) -> Unit) {
        if (busy) return
        if (hasUnresolvedOrder) {
            checkResult(fromUser = true)
            return
        }
        if (refreshingInfo || reloadError != null) return
        val info = (load as? MapleTopUpLoad.Ready)?.info
        if (info != null && (!info.allowsAmount(method, amount) || info.methods.none { it.key == method.key })) {
            payError = AppStrings.get(R.string.maple_account_topup_amount_not_supported, "请选择云端提供的金额，或输入允许范围内的自定义金额。")
            emit(MapleFeedback.Reject)
            return
        }
        paying = true
        payError = null
        val attempt = generation
        paymentJob = scope.launch {
            try {
                val result = createPayment(method, amount)
                if (attempt != generation) return@launch
                when (result) {
                    is MapleResult.Success -> {
                        check = null
                        nativePayment = result.value as? MapleTopUpPayment.Native
                        pendingOrderId = nativePayment?.orderId
                        onPayment(result.value)
                    }
                    is MapleResult.Failure -> {
                        paymentFailed(result)
                    }
                }
            } finally {
                if (attempt == generation) paying = false
            }
        }
    }

    fun buy(product: MapleTopUpProduct, onPayment: (MapleTopUpPayment) -> Unit) {
        if (busy) return
        if (hasUnresolvedOrder) {
            checkResult(fromUser = true)
            return
        }
        if (refreshingInfo || reloadError != null) return
        buyingProduct = product.productId
        payError = null
        val attempt = generation
        paymentJob = scope.launch {
            try {
                val result = MapleAccountRepository.buyTopUpProduct(product)
                if (attempt != generation) return@launch
                when (result) {
                    is MapleResult.Success -> {
                        check = null
                        onPayment(result.value)
                    }
                    is MapleResult.Failure -> {
                        paymentFailed(result)
                    }
                }
            } finally {
                if (attempt == generation) buyingProduct = null
            }
        }
    }

    /** 支付页打不开（没有浏览器等）：原因放在支付按钮下方。 */
    fun paymentOpenFailed(message: String) {
        payError = message
        emit(MapleFeedback.Reject)
    }

    fun paymentOpened() { payError = null }

    private fun paymentFailed(failure: MapleResult.Failure) {
        payError = failure.message
        failure.paymentOrderId?.let {
            pendingOrderId = it
            checkJob?.cancel()
            checkJob = null
            checkResult()
        }
        emit(MapleFeedback.Reject)
    }

    /**
     * 从支付页回来：刷新余额，读取最近一笔订单。订单到账给成功触感；
     * 仍是待支付时如实显示，用户付完后可以再核对一次。
     */
    fun checkResult(fromUser: Boolean = false) {
        if (checkJob?.isActive == true) return
        check = MapleTopUpCheck.Checking
        val targetOrderId = pendingOrderId
        val attempt = generation
        checkJob = scope.launch {
            // 余额刷新不阻塞订单读取：两者并行，余额由账户状态自己更新。
            launch { MapleAccountRepository.refresh() }
            val result = if (targetOrderId != null) {
                findOrder(targetOrderId)
            } else {
                when (val orders = MapleAccountRepository.topUpOrders(page = 1, pageSize = 1)) {
                    is MapleResult.Success -> MapleResult.Success(orders.value.items.firstOrNull())
                    is MapleResult.Failure -> orders
                }
            }
            if (attempt != generation) return@launch
            check = when (result) {
                is MapleResult.Success -> {
                    val latest = result.value
                    if (targetOrderId != null && latest == null) {
                        MapleTopUpCheck.Failed(MapleAccountMessages.paymentOrderMissing())
                    } else {
                        if (targetOrderId != null && latest?.status in TERMINAL_ORDER_STATUSES) {
                            pendingOrderId = null
                            payError = null
                        }
                        if (latest != null && latest.status == MapleTopUpStatus.Success) {
                            emit(MapleFeedback.Confirm)
                            // 余额不足时确认过充值：到账后换用 Maple_AI。
                            MapleBalanceRecovery.onTopUpSucceeded(latest.createdAtSeconds)
                        }
                        MapleTopUpCheck.Latest(latest)
                    }
                }
                is MapleResult.Failure -> {
                    if (fromUser) emit(MapleFeedback.Reject)
                    MapleTopUpCheck.Failed(result.message)
                }
            }
        }
    }

    fun dismissCheck() {
        checkJob?.cancel()
        check = null
    }

    fun newPayment() {
        if (busy || hasUnresolvedOrder) return
        nativePayment = null
        check = null
        reload(fromUser = false)
    }

    /**
     * 放弃当前这笔待支付订单，回到金额与方式选择，可以重新下单。服务端目前没有取消订单的接口：
     * 这笔订单在服务端仍是待支付，已经付过的款照常到账，订单记录里可查。
     */
    fun abandonOrder() {
        if (busy) return
        checkJob?.cancel()
        checkJob = null
        pendingOrderId = null
        nativePayment = null
        check = null
        payError = null
        reload(fromUser = false)
    }

    /** 退出登录：上一个账户的充值配置、询价与核对结果一并清掉，下次登录重新读取。 */
    fun reset() {
        generation++
        loadJob?.cancel()
        quoteJob?.cancel()
        checkJob?.cancel()
        paymentJob?.cancel()
        paying = false
        refreshingInfo = false
        nativePayment = null
        buyingProduct = null
        pendingOrderId = null
        started = false
        load = MapleTopUpLoad.Loading
        reloadError = null
        selectedKey = null
        quote = MapleTopUpQuote.Idle
        payError = null
        check = null
    }

    private fun emit(event: MapleFeedback) {
        events.tryEmit(event)
    }

    private companion object {
        const val FEEDBACK_BUFFER = 4
        const val QUOTE_DEBOUNCE_MILLIS = 400L
        val TERMINAL_ORDER_STATUSES = setOf(MapleTopUpStatus.Success, MapleTopUpStatus.Failed, MapleTopUpStatus.Expired)
    }
}

@Composable
internal fun rememberMapleAccountTopUpStore(): MapleAccountTopUpStore {
    val scope = rememberCoroutineScope()
    return remember(scope) { MapleAccountTopUpStore(scope) }
}
