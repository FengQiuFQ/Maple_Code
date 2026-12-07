package io.github.mangi.eta.data.account

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Maple_AI 账户的唯一入口。界面订阅 [state]，所有动作都是挂起函数并返回真实结果；
 * 成功的动作会同步更新 [state]，界面不需要自己拼装状态。
 *
 * 公开签名是界面与数据层之间的契约：可以新增，不要改名或改参数。
 */
object MapleAccountRepository {
    private val mutableState = MutableStateFlow<MapleAccountState>(MapleAccountState.Restoring)

    val state: StateFlow<MapleAccountState> = mutableState.asStateFlow()

    /** 应用启动时调用一次：读取本机会话并在后台恢复登录态。 */
    fun init(context: Context) {
        mutableState.value = MapleAccountState.SignedOut
    }

    /** 服务端公开配置；[forceRefresh] 为 false 时优先用内存缓存。 */
    suspend fun serviceStatus(forceRefresh: Boolean = false): MapleResult<MapleServiceStatus> =
        notImplemented()

    /** 密码登录。成功后自动拉取用户信息并完成推理接入。 */
    suspend fun signIn(username: String, password: String): MapleSignInResult =
        MapleSignInResult.Failure(MapleFailureKind.Server, NOT_IMPLEMENTED)

    /** 提交两步验证码，接在 [MapleSignInResult.TwoFactorRequired] 之后。 */
    suspend fun submitTwoFactorCode(code: String): MapleSignInResult =
        MapleSignInResult.Failure(MapleFailureKind.Server, NOT_IMPLEMENTED)

    /** 向邮箱发送注册验证码。 */
    suspend fun sendVerificationCode(email: String): MapleResult<Unit> = notImplemented()

    /** 注册。成功后不自动登录，由界面带着用户名回到登录。 */
    suspend fun register(request: MapleRegisterRequest): MapleResult<Unit> = notImplemented()

    /** 重新拉取用户信息、余额与分组。 */
    suspend fun refresh(): MapleResult<Unit> = notImplemented()

    /** 切换渠道分组，并按新分组重新同步模型。 */
    suspend fun selectGroup(group: String): MapleResult<MapleModelConnection> = notImplemented()

    /**
     * 推理接入：查找或创建推理密钥、拉取当前分组的模型目录、写入模型服务商。
     * 登录成功后会自动执行一次；失败原因保留在 [MapleAccountState.SignedIn.connectionError]，可由界面重试。
     */
    suspend fun syncModelConnection(): MapleResult<MapleModelConnection> = notImplemented()

    /** 兑换码充值，返回到账额度。 */
    suspend fun redeem(code: String): MapleResult<Long> = notImplemented()

    suspend fun checkInStatus(): MapleResult<MapleCheckInStatus> = notImplemented()

    /** 签到，返回本次获得的额度。 */
    suspend fun checkIn(): MapleResult<Long> = notImplemented()

    /** 用量与账务记录，[page] 从 1 开始。 */
    suspend fun usageLogs(page: Int, pageSize: Int = 20): MapleResult<MapleUsagePage> = notImplemented()

    /**
     * 退出登录并清除本机会话。[removeProvider] 为 true 时同时移除自动接入的模型服务商，
     * 否则保留服务商与密钥，推理可继续使用。
     */
    suspend fun signOut(removeProvider: Boolean = false) {
        mutableState.value = MapleAccountState.SignedOut
    }

    private const val NOT_IMPLEMENTED = "Maple_AI account layer is not wired yet"

    private fun notImplemented(): MapleResult<Nothing> =
        MapleResult.Failure(MapleFailureKind.Server, NOT_IMPLEMENTED)
}
