package io.github.mangi.eta.ui.state

import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch

/**
 * 模型服务余额或额度用尽时的提示：[mapleAi] 为 true 表示失败的就是 Maple_AI（提示充值），
 * 否则提示换用 Maple_AI。[conversationId] 是失败运行所在的会话。
 */
internal data class BalancePromptUi(val conversationId: String?, val mapleAi: Boolean)

/**
 * 余额不足之后的充值与换用。对话页确认后记下目标会话并请求打开充值面板；
 * 账户页核对到这之后的充值到账（或兑换成功）时，准备好 Maple_AI 的默认模型并发出 [Outcome.Switch]，
 * 由对话页的状态把它绑定到那段会话。对话页和账户页不共享界面状态，所以放在进程内。
 */
internal object MapleBalanceRecovery {
    private data class Pending(val conversationId: String?, val switchModel: Boolean, val armedAtMillis: Long)

    sealed interface Outcome {
        /** 换用 Maple_AI：把 [modelId] 绑定到 [conversationId]（为 null 时绑定到当前会话）。 */
        data class Switch(val conversationId: String?, val modelId: String) : Outcome

        /** 充值已到账，但换用没有完成；[message] 是账户层给出的原因。 */
        data class Failed(val message: String) : Outcome

        /** 充值已到账，原本就在用 Maple_AI，不需要换模型。 */
        data object Recharged : Outcome
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pending = MutableStateFlow<Pending?>(null)
    private val topUpRequest = MutableStateFlow(false)
    private val outcomes = MutableSharedFlow<Outcome>(extraBufferCapacity = OUTCOME_BUFFER)

    /** 账户页打开时据此直接拉起充值面板；未登录时等登录完成再拉起。 */
    val topUpRequested: StateFlow<Boolean> = topUpRequest.asStateFlow()
    val outcome: SharedFlow<Outcome> = outcomes.asSharedFlow()

    /** 确认充值（[switchModel] 为 true 时到账后换用 Maple_AI）。 */
    fun requestTopUp(conversationId: String?, switchModel: Boolean, nowMillis: Long = System.currentTimeMillis()) {
        pending.value = Pending(conversationId, switchModel, nowMillis)
        topUpRequest.value = true
    }

    /** 账户页已经拉起充值面板；返回之前是否有待处理的请求。 */
    fun consumeTopUpRequest(): Boolean = topUpRequest.compareAndSet(expect = true, update = false)

    /**
     * 核对到一笔充值到账。只认确认充值之后创建的订单（留一段时钟误差），
     * 账户里更早的成功订单不会触发换用。
     */
    fun onTopUpSucceeded(orderCreatedAtSeconds: Long) {
        val armed = pending.value ?: return
        if (!orderCountsForPrompt(orderCreatedAtSeconds, armed.armedAtMillis)) return
        settle()
    }

    /** 订单是否在确认充值之后创建；服务端没给时间（0）时按新订单算。 */
    internal fun orderCountsForPrompt(orderCreatedAtSeconds: Long, armedAtMillis: Long): Boolean =
        orderCreatedAtSeconds <= 0 || orderCreatedAtSeconds * 1_000 >= armedAtMillis - CLOCK_SLACK_MS

    /** 兑换码兑换成功：余额立即到账。 */
    fun onBalanceAdded() = settle()

    private fun settle() {
        val target = pending.getAndUpdate { null } ?: return
        scope.launch {
            if (!target.switchModel) {
                outcomes.emit(Outcome.Recharged)
                return@launch
            }
            outcomes.emit(
                when (val result = MapleAccountRepository.mapleModelForSwitch()) {
                    is MapleResult.Success -> Outcome.Switch(target.conversationId, result.value)
                    is MapleResult.Failure -> Outcome.Failed(result.message)
                },
            )
        }
    }

    private const val OUTCOME_BUFFER = 4

    /** 订单时间来自服务端，与本机时钟可能有出入。 */
    private const val CLOCK_SLACK_MS = 10 * 60_000L
}
