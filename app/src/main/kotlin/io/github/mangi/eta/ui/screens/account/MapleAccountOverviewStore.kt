package io.github.mangi.eta.ui.screens.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleCheckInStatus
import io.github.mangi.eta.data.account.MapleHumanVerificationTokens
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.ui.state.MapleBalanceRecovery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/** 签到状态的读取结果；只在服务端开启签到时读取。 */
internal sealed interface MapleCheckInLoad {
    data object Idle : MapleCheckInLoad

    data object Loading : MapleCheckInLoad

    data class Failed(val message: String) : MapleCheckInLoad

    data class Ready(val status: MapleCheckInStatus) : MapleCheckInLoad
}

/**
 * 已登录页的动作状态：刷新、模型同步、切换分组、签到、兑换与退出登录。
 *
 * 账户数据本身（余额、分组、接入结果、各类失败原因）全部来自 [MapleAccountRepository.state]，
 * 这里只记“哪个动作正在进行”和只属于单次动作的结果（到账额度、签到奖励），
 * 进行中再次触发直接忽略，连点不会重复请求。
 */
@Stable
internal class MapleAccountOverviewStore(
    private val scope: CoroutineScope,
    private val verifyCheckIn: suspend () -> MapleResult<MapleHumanVerificationTokens?>,
    private val checkInRequest: suspend (MapleHumanVerificationTokens?) -> MapleResult<Long> = MapleAccountRepository::checkIn,
    private val readCheckIn: suspend () -> MapleResult<MapleCheckInStatus> = MapleAccountRepository::checkInStatus,
) {
    private val events = MutableSharedFlow<MapleFeedback>(extraBufferCapacity = FEEDBACK_BUFFER)
    val feedback: SharedFlow<MapleFeedback> = events.asSharedFlow()

    /** 用户在这里发起的模型同步（重试或重新同步）。 */
    var syncing by mutableStateOf(false)
        private set

    /** 正在切换到的分组；切换会顺带按新分组重新同步模型。 */
    var switchingGroup by mutableStateOf<String?>(null)
        private set
    var groupError by mutableStateOf<String?>(null)
        private set

    var checkIn by mutableStateOf<MapleCheckInLoad>(MapleCheckInLoad.Idle)
        private set
    var checkingIn by mutableStateOf(false)
        private set
    var checkInReward by mutableStateOf<Long?>(null)
        private set
    var checkInError by mutableStateOf<String?>(null)
        private set

    var redeeming by mutableStateOf(false)
        private set
    var redeemedQuota by mutableStateOf<Long?>(null)
        private set
    var redeemError by mutableStateOf<String?>(null)
        private set

    var signingOut by mutableStateOf(false)
        private set

    private var refreshJob: Job? = null
    private var checkInJob: Job? = null
    private var checkInActionJob: Job? = null

    val modelsBusy: Boolean get() = syncing || switchingGroup != null

    /** 重新拉取用户信息、余额与分组；失败原因由账户层写入 refreshError，界面保留旧数据。 */
    fun refresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = scope.launch {
            if (MapleAccountRepository.refresh() is MapleResult.Failure) emit(MapleFeedback.Reject)
        }
    }

    /** 重试或重新同步推理接入；失败原因由账户层写入 connectionError。 */
    fun syncModels() {
        if (modelsBusy) return
        syncing = true
        scope.launch {
            try {
                when (MapleAccountRepository.syncModelConnection()) {
                    is MapleResult.Success -> emit(MapleFeedback.Confirm)
                    is MapleResult.Failure -> emit(MapleFeedback.Reject)
                }
            } finally {
                syncing = false
            }
        }
    }

    fun selectGroup(group: String, current: String) {
        if (modelsBusy || group == current) return
        switchingGroup = group
        groupError = null
        scope.launch {
            try {
                when (val result = MapleAccountRepository.selectGroup(group)) {
                    is MapleResult.Success -> emit(MapleFeedback.Confirm)
                    is MapleResult.Failure -> {
                        groupError = result.message
                        emit(MapleFeedback.Reject)
                    }
                }
            } finally {
                switchingGroup = null
            }
        }
    }

    /** 读取本月签到状态；已有结果时静默更新，不回到加载态。 */
    fun loadCheckIn() {
        if (checkInJob?.isActive == true) return
        if (checkIn !is MapleCheckInLoad.Ready) checkIn = MapleCheckInLoad.Loading
        checkInJob = scope.launch {
            val result = readCheckIn()
            checkIn = when (result) {
                is MapleResult.Success -> MapleCheckInLoad.Ready(result.value)
                is MapleResult.Failure -> {
                    val previous = checkIn
                    if (previous is MapleCheckInLoad.Ready) previous else MapleCheckInLoad.Failed(result.message)
                }
            }
        }
    }

    /** 签到；成功后账户层会自动刷新余额，这里再读一次签到状态拿到服务端的累计数据。 */
    fun performCheckIn() {
        if (checkingIn) return
        checkingIn = true
        checkInError = null
        checkInActionJob = scope.launch {
            try {
                val proof = when (val result = verifyCheckIn()) {
                    is MapleResult.Success -> result.value
                    is MapleResult.Failure -> {
                        checkInError = result.message
                        emit(MapleFeedback.Reject)
                        return@launch
                    }
                }
                currentCoroutineContext().ensureActive()
                val result = checkInRequest(proof)
                currentCoroutineContext().ensureActive()
                when (result) {
                    is MapleResult.Success -> {
                        checkInReward = result.value
                        emit(MapleFeedback.Confirm)
                        loadCheckIn()
                    }
                    is MapleResult.Failure -> {
                        checkInError = result.message
                        emit(MapleFeedback.Reject)
                    }
                }
            } finally {
                checkingIn = false
            }
        }
    }

    /** 兑换码充值；成功后账户层会自动刷新余额，[onRedeemed] 用来清空输入框。 */
    fun redeem(code: String, onRedeemed: () -> Unit) {
        if (redeeming || code.isBlank()) return
        redeeming = true
        redeemError = null
        redeemedQuota = null
        scope.launch {
            try {
                when (val result = MapleAccountRepository.redeem(code)) {
                    is MapleResult.Success -> {
                        redeemedQuota = result.value
                        onRedeemed()
                        emit(MapleFeedback.Confirm)
                        MapleBalanceRecovery.onBalanceAdded()
                    }
                    is MapleResult.Failure -> {
                        redeemError = result.message
                        emit(MapleFeedback.Reject)
                    }
                }
            } finally {
                redeeming = false
            }
        }
    }

    /** 兑换弹窗收起后清掉上一次的结果，下次打开是干净的。 */
    fun clearRedeemResult() {
        if (redeeming) return
        redeemedQuota = null
        redeemError = null
    }

    /**
     * 退出登录。账户层先把状态切到未登录再收尾（通知服务端、按需移除密钥与模型），
     * 收尾在应用级作用域里完成，离开页面也不会留下半退出的状态。
     */
    fun signOut(removeProvider: Boolean) {
        if (signingOut) return
        cancelCheckIn()
        signingOut = true
        scope.launch {
            try {
                MapleAccountRepository.signOut(removeProvider)
            } finally {
                signingOut = false
            }
        }
    }

    /** 离开已登录态时清掉只属于上一个账户的单次结果，换账户登录不会看到旧的签到或兑换结果。 */
    fun reset() {
        cancelCheckIn()
        checkInJob?.cancel()
        checkIn = MapleCheckInLoad.Idle
        checkInReward = null
        checkInError = null
        groupError = null
        if (!redeeming) {
            redeemedQuota = null
            redeemError = null
        }
    }

    fun cancelCheckIn() {
        checkInActionJob?.cancel()
        checkingIn = false
    }

    private fun emit(event: MapleFeedback) {
        events.tryEmit(event)
    }

    private companion object {
        const val FEEDBACK_BUFFER = 4
    }
}

@Composable
internal fun rememberMapleAccountOverviewStore(authStore: MapleAuthStore): MapleAccountOverviewStore {
    val scope = rememberCoroutineScope()
    return remember(scope, authStore) { MapleAccountOverviewStore(scope, authStore::verifyCheckIn) }
}
