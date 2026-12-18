package io.github.mangi.eta.data.account

import android.content.Context
import android.os.Build
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.share.MapleAppApi
import io.github.mangi.eta.data.share.MapleAppTransport
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import io.github.mangi.eta.data.repository.MapleToolDefaults

/**
 * Maple_AI 账户的唯一入口。界面订阅 [state]，所有动作都是挂起函数并返回真实结果；
 * 成功的动作会同步更新 [state]，界面不需要自己拼装状态。
 *
 * 公开签名是界面与数据层之间的契约：可以新增，不要改名或改参数。
 * 实际逻辑在 [MapleAccountController]；这里只负责在应用启动时装配它。
 */
object MapleAccountRepository {
    private val mutableState = MutableStateFlow<MapleAccountState>(MapleAccountState.Restoring)

    val state: StateFlow<MapleAccountState> = mutableState.asStateFlow()

    private val mutableSessionIdentity = MutableStateFlow<MapleSessionIdentity?>(null)
    val sessionIdentity: StateFlow<MapleSessionIdentity?> = mutableSessionIdentity.asStateFlow()

    @Volatile
    private var controller: MapleAccountController? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // 独立的无账户 Cookie 客户端；证明请求不携带已有会话。
    private val deviceAttestation by lazy { MapleDeviceAttestation(MapleAccountApi()) }
    private val deviceAuth by lazy {
        MapleDeviceAuthController(scope = scope, complete = { credentials, cookies ->
            controller?.completeDeviceSignIn(credentials, cookies)
                ?: MapleSignInResult.Failure(MapleFailureKind.Server, MapleAccountMessages.notInitialized())
        })
    }

    val deviceLoginState: StateFlow<MapleDeviceLoginState> get() = deviceAuth.state
    fun startDeviceLogin(provider: MapleDeviceLoginProvider? = null) = deviceAuth.start(Build.MODEL.orEmpty(), provider)
    fun takeDeviceLoginBrowserUrl(): String? = deviceAuth.takeBrowserUrl()
    fun cancelDeviceLogin() = deviceAuth.cancel()

    /** 应用启动时调用一次：读取本机会话并在后台恢复登录态，不阻塞调用线程。 */
    fun init(context: Context) {
        val created = synchronized(this) {
            if (controller != null) return
            val appContext = context.applicationContext
            val prefs = appContext.getSharedPreferences("maple_account_device", Context.MODE_PRIVATE)
            val deviceId = prefs.getString("id", null) ?: UUID.randomUUID().toString().also {
                prefs.edit().putString("id", it).apply()
            }
            MapleAccountController(
                state = mutableState,
                api = MapleAccountApi(),
                sessions = KeystoreMapleSessionStore(appContext),
                provider = RepositoryMapleProviderLink(appContext),
                scope = scope,
                logger = AndroidAgentLogger,
                // 推理密钥按设备命名，用户在控制台能认出是哪台设备。
                deviceName = { Build.MODEL.orEmpty() },
                identity = mutableSessionIdentity,
                deviceId = { deviceId },
                imageConnection = RepositoryMapleImageConnection(appContext),
            ).also { controller = it }
        }
        MapleAppApi.transport = MapleAppTransport { method, path, body, expected -> created.appRequest(method, path, body, expected) }
        created.start()
        // Login and restored sessions share this hook. It is independent of chat model selection;
        // logout/re-login cancels an older attempt before it can store a connection for the new user.
        scope.launch {
            combine(state, sessionIdentity) { account, identity ->
                val signedIn = account as? MapleAccountState.SignedIn
                identity?.takeIf { signedIn != null && signedIn.user.id == it.accountId &&
                    !signedIn.refreshing && signedIn.inferenceVerification == null &&
                    signedIn.groups.any { group -> MapleToolDefaults.isImageGroup(group.name, group.label) } }
            }.distinctUntilChanged().collectLatest { identity ->
                if (identity != null) MapleToolDefaults.prepareImageGeneration(context.applicationContext, identity)
            }
        }
    }

    /** 服务端公开配置；[forceRefresh] 为 false 时优先用内存缓存。 */
    suspend fun serviceStatus(forceRefresh: Boolean = false): MapleResult<MapleServiceStatus> =
        controller?.serviceStatus(forceRefresh) ?: notInitialized()

    suspend fun verifyDevice(scope: MapleHumanVerificationScope): MapleHumanVerificationTokens? =
        deviceAttestation.verify(scope)

    /**
     * 当前对话模型是否可用：已选中一个启用的模型，且它的服务商不需要密钥或已填好密钥。
     * 首次引导据此判断老用户是否已经配好，可以跳过引导。
     */
    suspend fun hasUsableModelSelection(): Boolean = controller?.hasUsableModelSelection() ?: false

    /** 密码登录。成功后读取用户信息与分组；推理密钥等用户选好模型与分组后再创建（见 [confirmModelChoice]）。 */
    suspend fun signIn(username: String, password: String, humanVerification: MapleHumanVerificationTokens? = null): MapleSignInResult {
        cancelDeviceLogin()
        return controller?.signIn(username, password, humanVerification)
            ?: MapleSignInResult.Failure(MapleFailureKind.Server, MapleAccountMessages.notInitialized())
    }

    /** 提交两步验证码，接在 [MapleSignInResult.TwoFactorRequired] 之后。 */
    suspend fun submitTwoFactorCode(code: String): MapleSignInResult =
        controller?.submitTwoFactorCode(code)
            ?: MapleSignInResult.Failure(MapleFailureKind.Server, MapleAccountMessages.notInitialized())

    /** 向邮箱发送注册验证码。 */
    suspend fun sendVerificationCode(email: String, humanVerification: MapleHumanVerificationTokens? = null): MapleResult<Unit> =
        controller?.sendVerificationCode(email, humanVerification) ?: notInitialized()

    /** 注册。成功后不自动登录，由界面带着用户名回到登录。 */
    suspend fun register(request: MapleRegisterRequest, humanVerification: MapleHumanVerificationTokens? = null): MapleResult<Unit> =
        controller?.register(request, humanVerification) ?: notInitialized()

    /**
     * 第三方登录第一步：取 state 并给出授权页地址。[providerId] 取自
     * [MapleServiceStatus.oauthProviders]；服务端已关闭该提供方时返回失败。
     */
    suspend fun startOAuthSignIn(providerId: String, humanVerification: MapleHumanVerificationTokens? = null): MapleResult<MapleOAuthRequest> {
        cancelDeviceLogin()
        return controller?.startOAuthSignIn(providerId, humanVerification) ?: notInitialized()
    }

    /**
     * 第三方登录最后一步：[callbackUrl] 是网页被拦下的回调地址。成功后与密码登录一样保存会话，
     * 等用户选好模型与分组再创建推理密钥；账户开启两步验证时返回 [MapleSignInResult.TwoFactorRequired]，
     * 接着调用 [submitTwoFactorCode]。
     */
    suspend fun completeOAuthSignIn(request: MapleOAuthRequest, callbackUrl: String): MapleSignInResult {
        cancelDeviceLogin()
        return controller?.completeOAuthSignIn(request, callbackUrl)
            ?: MapleSignInResult.Failure(MapleFailureKind.Server, MapleAccountMessages.notInitialized())
    }

    /** 第三方登录网页里的主框架导航怎么处理；纯判断，不发请求，可在主线程调用。 */
    fun oauthNavigation(request: MapleOAuthRequest, url: String): MapleOAuthNavigation =
        MapleOAuthFlow.classify(request, url)

    /** 在线充值配置：可用的支付方式、最低数量、预设数量与折扣、充值商品。 */
    suspend fun topUpInfo(): MapleResult<MapleTopUpInfo> = controller?.topUpInfo() ?: notInitialized()

    /** 应付金额（服务端原文，两位小数）。 */
    suspend fun topUpQuote(method: MapleTopUpMethod, amount: Long): MapleResult<String> =
        controller?.topUpQuote(method, amount) ?: notInitialized()

    /** 下单并取得支付页；支付完成与否以 [topUpOrders] 与余额为准。 */
    suspend fun createTopUpPayment(method: MapleTopUpMethod, amount: Long): MapleResult<MapleTopUpPayment> =
        controller?.createTopUpPayment(method, amount) ?: notInitialized()

    /** 按固定价格的商品下单。 */
    suspend fun buyTopUpProduct(product: MapleTopUpProduct): MapleResult<MapleTopUpPayment> =
        controller?.buyTopUpProduct(product) ?: notInitialized()

    /** 充值订单，[page] 从 1 开始。 */
    suspend fun topUpOrders(page: Int, pageSize: Int = 20): MapleResult<MapleTopUpOrderPage> =
        controller?.topUpOrders(page, pageSize) ?: notInitialized()

    /** 按真实交易号认证核对已创建的充值订单。 */
    suspend fun topUpOrder(tradeNo: String): MapleResult<MapleTopUpOrder?> =
        controller?.topUpOrder(tradeNo) ?: notInitialized()

    /** 重新拉取用户信息、余额与分组。 */
    suspend fun refresh(): MapleResult<Unit> = controller?.refresh() ?: notInitialized()

    /** 只更新分组；等待期间保留当前数据，不改变账户加载态。 */
    suspend fun refreshGroups(): MapleResult<Unit> = controller?.refreshGroups() ?: notInitialized()

    /** 切换分组，并按新分组重新同步模型。 */
    suspend fun selectGroup(group: String): MapleResult<MapleModelConnection> =
        controller?.selectGroup(group) ?: notInitialized()

    /** 某个分组可用的模型 ID（只读，不创建密钥）；选择模型与分组时据此把分组归入模型家族。 */
    suspend fun groupModels(group: String): MapleResult<List<String>> =
        controller?.groupModels(group) ?: notInitialized()

    /** 当前分组可用于生图的真实模型目录，只读、不创建密钥。 */
    suspend fun groupImageModels(group: String): MapleResult<List<Model>> =
        controller?.groupImageModels(group) ?: notInitialized()

    /** 为选定分组和模型配置生图，保留当前聊天密钥与模型选择。 */
    suspend fun connectImageGeneration(group: String, modelId: String): MapleResult<MapleModelConnection> =
        controller?.connectImageGeneration(group, modelId) ?: notInitialized()

    internal suspend fun connectImageGenerationIfUnset(
        expectedIdentity: MapleSessionIdentity,
        group: String,
        modelId: String,
    ): MapleResult<MapleModelConnection> =
        if (sessionIdentity.value != expectedIdentity) notInitialized()
        else controller?.connectImageGeneration(group, modelId, onlyIfUnset = true, expectedIdentity = expectedIdentity) ?: notInitialized()

    /**
     * 用户确认想用的模型家族与分组：这时才创建这台设备的推理密钥并同步模型，
     * 并优先选中 [family] 家族的模型。需要验证时进度见 [MapleAccountState.SignedIn.inferenceVerification]。
     */
    suspend fun confirmModelChoice(group: String, family: MapleModelFamily?): MapleResult<MapleModelConnection> =
        controller?.confirmModelChoice(group, family) ?: notInitialized()

    /**
     * 推理接入：取得本机绑定的推理密钥、拉取当前分组的模型目录、写入模型服务商。
     * 用户确认模型与分组后才可用（之前返回失败，见 [MapleAccountState.SignedIn.awaitingChoice]）；
     * 失败原因保留在 [MapleAccountState.SignedIn.connectionError]，可由界面重试。
     */
    suspend fun syncModelConnection(): MapleResult<MapleModelConnection> =
        controller?.syncModelConnection() ?: notInitialized()

    suspend fun submitInferenceVerification(method: String, value: String): MapleResult<MapleModelConnection> =
        controller?.submitInferenceVerification(method, value) ?: notInitialized()

    fun cancelInferenceVerification() { controller?.cancelInferenceVerification() }

    fun startBrowserInferenceVerification() { controller?.startBrowserInferenceVerification() }
    fun takeInferenceVerificationBrowserUrl(): String? = controller?.takeInferenceVerificationBrowserUrl()

    /** 兑换码充值，返回到账额度。 */
    suspend fun redeem(code: String): MapleResult<Long> = controller?.redeem(code) ?: notInitialized()

    suspend fun checkInStatus(): MapleResult<MapleCheckInStatus> = controller?.checkInStatus() ?: notInitialized()

    /** 签到，返回本次获得的额度。 */
    suspend fun checkIn(humanVerification: MapleHumanVerificationTokens? = null): MapleResult<Long> =
        controller?.checkIn(humanVerification) ?: notInitialized()

    /** 用量与账务记录，[page] 从 1 开始。 */
    suspend fun usageLogs(page: Int, pageSize: Int = 20): MapleResult<MapleUsagePage> =
        controller?.usageLogs(page, pageSize) ?: notInitialized()

    /**
     * 换用 Maple_AI：推理接入还不可用（没有密钥或没有启用的模型）时先同步一次，
     * 再按默认规则挑出应选中的 Maple_AI 模型，返回它在模型表里的 id。
     * 还没选择模型与分组、或同步失败时返回同步给出的原因。
     */
    suspend fun mapleModelForSwitch(): MapleResult<String> {
        if (usableMapleModelId() == null) {
            val synced = syncModelConnection()
            if (synced is MapleResult.Failure) return synced
        }
        val modelId = usableMapleModelId()
            ?: return MapleResult.Failure(MapleFailureKind.Rejected, MapleAccountMessages.providerMissing())
        return MapleResult.Success(modelId)
    }

    private suspend fun usableMapleModelId(): String? {
        val provider = ProviderRepository.providerById(MapleBrand.PROVIDER_ID) ?: return null
        if (!provider.isEnabled) return null
        if (provider.authMode == ProviderAuthModes.API_KEY && provider.apiKey.isBlank()) return null
        return MapleModelCatalog.pickDefault(provider.models)?.id
    }

    /**
     * 退出登录并清除本机会话。[removeProvider] 为 true 时同时清除自动接入写入的密钥与模型
     * （内置的 Maple_AI 服务商本身保留），否则保留服务商与密钥，推理可继续使用。
     */
    suspend fun signOut(removeProvider: Boolean = false) {
        cancelDeviceLogin()
        val current = controller
        if (current == null) {
            mutableState.value = MapleAccountState.SignedOut
            return
        }
        current.signOut(removeProvider)
    }

    private fun notInitialized(): MapleResult.Failure =
        MapleResult.Failure(MapleFailureKind.Server, MapleAccountMessages.notInitialized())
}
