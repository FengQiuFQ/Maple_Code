package io.github.mangi.eta.data.account

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AgentLogger
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.repository.catalog.ImageGenModelCatalog
import io.github.mangi.eta.data.share.MapleAppHttpResponse
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 账户层的实际实现。[MapleAccountRepository] 持有应用里唯一的实例；测试直接构造它，注入本地接口与内存存储。
 *
 * 并发约定：
 * - 会改动会话或 [state] 的操作（恢复、登录、两步验证、刷新、切换分组、推理接入、退出）都在 [mutex] 内串行执行，
 *   并运行在 [scope] 里：调用方离开页面不会打断它们，退出登录时统一取消。
 * - 只读操作（用量、签到、兑换）不占锁，直接用当前会话请求；遇到会话失效时才进锁续期。
 * - [session] 只在锁内替换，读取不加锁；[state] 是界面唯一的数据来源。
 */
internal class MapleAccountController(
    private val state: MutableStateFlow<MapleAccountState>,
    private val api: MapleAccountApi,
    private val sessions: MapleSessionStore,
    private val provider: MapleProviderLink,
    private val scope: CoroutineScope,
    private val logger: AgentLogger,
    private val deviceName: () -> String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val identity: MutableStateFlow<MapleSessionIdentity?> = MutableStateFlow(null),
    private val deviceId: () -> String = { DEFAULT_DEVICE_NAME },
    /**
     * 登录后先等用户选择想用的模型与分组，确认后才创建推理密钥（产品行为）。
     * 为 false 时登录后立即按默认分组接入；覆盖接入流程本身的测试用它直接走到接入。
     */
    private val awaitChoiceAfterSignIn: Boolean = true,
    private val imageConnection: MapleImageConnection? = null,
) {
    private val mutex = Mutex()
    private val running = mutableSetOf<Deferred<*>>()
    private var generation = 0L
    private val tokenClient = MapleAppTokenClient(api)
    private class PendingVerification(
        val identity: MapleSessionIdentity,
        val challenge: MapleTokenChallenge,
        val group: String,
        val purpose: MapleInferencePurpose,
        val imageModelId: String?,
    ) {
        @Volatile var cancelled = false
        var completed = false
    }
    private class ImageConnectionIntent(
        val identity: MapleSessionIdentity,
        val onlyIfUnset: Boolean = false,
        val automaticCaller: Job? = null,
    ) {
        @Volatile var cancelled = false
    }
    @Volatile private var pendingTokenVerification: PendingVerification? = null
    private val proofFlow by lazy {
        MapleTokenProofFlow(
            scope = scope,
            accountUrl = api.accountUrl,
            request = { expected, path, body -> appRequest("POST", path, body, expected) },
            update = { pending, browser, error ->
                mutex.withLock {
                    if (matchesPendingVerification(pending)) {
                        signedInState()?.let { current ->
                            current.inferenceVerification?.let { verification ->
                                state.value = current.copy(inferenceVerification = verification.copy(browser = browser, error = error))
                            }
                        }
                    }
                }
            },
            complete = { pending, proof ->
                mutex.withLock {
                    currentCoroutineContext().ensureActive()
                    if (matchesPendingVerification(pending)) {
                        val verified = finishInferenceVerification(pending.identity, pending.challenge, proof)
                        continueConnectionLocked(verified)
                    }
                }
            },
            clock = clock,
        )
    }

    @Volatile
    private var session: MapleStoredSession? = null
    @Volatile
    private var sessionCookieEpoch = 0L

    /** 待完成的两步验证，只在内存里：进程结束即作废，用户重新登录即可。 */
    private var challenge: MapleTwoFactorChallenge? = null

    @Volatile
    private var cachedStatus: MapleServiceStatus? = null

    private val statusRequestLock = Any()
    private var statusRequest: Deferred<MapleServiceStatus>? = null
    private val groupsRequestLock = Any()
    private var groupsRequest: Pair<MapleSessionIdentity, Deferred<MapleResult<Unit>>>? = null

    @Volatile
    private var savedCookieRevision: Long = -1L

    /** 登录后自动发起的推理接入（只在不等待用户选择时）；测试据此等待它结束。 */
    @Volatile
    internal var connectJob: Job? = null
        private set

    /**
     * 用户确认选择时挑的模型家族，只在内存里，锁内读写。接入成功后按它选中模型；
     * 需要先完成密钥验证时保留到验证后的那次接入。
     */
    private var preferredFamily: MapleModelFamily? = null

    /** 保留接入目标和选择意图。验证结果仅供本次接入消费，重试时重新核实设备绑定。 */
    @Volatile private var connectProgress: ConnectProgress? = null

    /** 读取本机会话：有会话时先用本机快照进入已登录，再到服务端核对；没有会话直接进入未登录。 */
    fun start(): Job = scope.launch {
        val restored = mutex.withLock {
            try {
                provider.ensureRegistered()
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                logger.warn("Maple_AI provider registration failed: ${failure.safeLogType()}")
            }
            val stored = try {
                sessions.read()
            } catch (failure: Exception) {
                logger.warn("Maple_AI session read failed: ${failure.safeLogType()}")
                null
            }
            if (stored == null) {
                state.value = MapleAccountState.SignedOut
                return@withLock null
            }
            api.cookieJar.restore(api.accountUrl, stored.cookies)
            savedCookieRevision = api.cookieJar.revision
            stored.status?.let { cachedStatus = it.toModel() }
            session = stored
            sessionCookieEpoch = api.cookieJar.epoch
            beginSession(stored.userId)
            // 旧版本切组失败可能只保存了新选择，恢复时以实际接入的密钥分组为准。
            val connectedGroup = stored.connection?.group
            val resumed = if (!stored.awaitingChoice && !connectedGroup.isNullOrBlank() && stored.selectedGroup != connectedGroup) {
                commit(stored.copy(selectedGroup = connectedGroup))
            } else {
                stored
            }
            publish(resumed, refreshing = true, refreshError = null, connectionError = null)
            resumed
        } ?: return@launch
        // 离线时保留本机快照并给出刷新失败的原因；会话失效时续期，续期失败退回未登录并保留模型服务商。
        val refreshed = refresh()
        // 还在等用户选择模型与分组的会话不自动接入：密钥只在用户确认后创建。
        val pending = session
        if (refreshed is MapleResult.Success && pending != null && pending.connection == null && !pending.awaitingChoice) {
            syncModelConnection(interactive = false)
        }
    }

    suspend fun serviceStatus(forceRefresh: Boolean): MapleResult<MapleServiceStatus> {
        if (!forceRefresh) cachedStatus?.let { return MapleResult.Success(it) }
        return attempt("status") { fetchStatus() }
    }

    /** 本机读取失败时按“没有可用模型”处理：宁可多显示一次引导，也不让新用户落到无法对话的首页。 */
    suspend fun hasUsableModelSelection(): Boolean = try {
        provider.hasUsableSelection()
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: Exception) {
        logger.warn("Maple_AI model selection check failed: ${failure.safeLogType()}")
        false
    }

    suspend fun signIn(username: String, password: String, humanVerification: MapleHumanVerificationTokens? = null): MapleSignInResult =
        exclusive(onCancelled = ::signInCancelled) {
            challenge = null
            signInAttempt("sign-in") {
                // 每次登录都取最新配置：是否需要加密口令以服务端当下的设置为准。
                val status = fetchStatus()
                val previous = session
                // 新的登录从干净的 Cookie 开始，旧会话的 Cookie 不能混进新账户。
                api.cookieJar.clear()
                try {
                    loginResult(api.login(username.trim(), password, status.passwordLoginEncryptionEnabled, humanVerification), status)
                } catch (failure: MapleApiException) {
                    if (previous != null && session === previous) {
                        api.cookieJar.restore(api.accountUrl, previous.cookies)
                        sessionCookieEpoch = api.cookieJar.epoch
                    }
                    throw failure
                }
            }
        }

    suspend fun submitTwoFactorCode(code: String): MapleSignInResult =
        exclusive(onCancelled = ::signInCancelled) {
            val pending = challenge
            val nowSeconds = clock() / MILLIS_PER_SECOND
            if (pending == null || (pending.expiresAt in 1..nowSeconds)) {
                challenge = null
                // 验证流程已失效，只能回到登录表单重新开始，与会话失效同类。
                return@exclusive MapleSignInResult.Failure(
                    MapleFailureKind.Unauthorized,
                    MapleAccountMessages.twoFactorExpired(),
                )
            }
            signInAttempt("two-factor") {
                val status = cachedStatus ?: fetchStatus()
                try {
                    loginResult(api.verifyTwoFactor(pending, code.trim()), status)
                } catch (failure: MapleApiException) {
                    // 验证码错误时保留本次验证，用户可以直接重输；验证流程本身失效时要求重新登录。
                    if (failure.kind == MapleFailureKind.Unauthorized) challenge = null
                    throw failure
                }
            }
        }

    suspend fun sendVerificationCode(email: String, humanVerification: MapleHumanVerificationTokens? = null): MapleResult<Unit> =
        attempt("verification code") { api.sendVerificationCode(email.trim(), humanVerification) }

    /**
     * 第三方登录第一步：按最新的服务状态找到提供方，取 state 并拼出授权页地址。
     * 不改动会话，不占锁；状态取最新的，服务端刚关掉的提供方不会再被打开。
     */
    suspend fun startOAuthSignIn(providerId: String, humanVerification: MapleHumanVerificationTokens? = null): MapleResult<MapleOAuthRequest> =
        attempt("oauth start") {
            val status = fetchStatus()
            val provider = status.oauthProviders.firstOrNull { it.id == providerId }
                ?: throw MapleApiException(MapleFailureKind.Rejected, MapleAccountMessages.oauthUnavailable(providerId))
            val (state, expiresAt) = api.oauthState(provider.id, humanVerification)
            MapleOAuthFlow.request(provider, status, state, expiresAt)
        }

    /**
     * 第三方登录最后一步：核对回调里的 state，把授权码交给服务端换会话。
     * 与密码登录走同一条落地路径：清空旧 Cookie、两步验证、保存会话、后台推理接入都一样。
     */
    suspend fun completeOAuthSignIn(request: MapleOAuthRequest, callbackUrl: String): MapleSignInResult =
        exclusive(onCancelled = ::signInCancelled) {
            challenge = null
            signInAttempt("oauth sign-in") {
                val nowSeconds = clock() / MILLIS_PER_SECOND
                if (request.expiresAtSeconds in 1..nowSeconds) {
                    throw MapleApiException(MapleFailureKind.Unauthorized, MapleAccountMessages.oauthExpired())
                }
                val parameters = MapleOAuthFlow.callbackParameters(request, callbackUrl)
                val status = cachedStatus ?: fetchStatus()
                val previous = session
                api.cookieJar.clear()
                try {
                    loginResult(api.oauthLogin(request.providerId, parameters), status)
                } catch (failure: MapleApiException) {
                    if (previous != null && session === previous) {
                        api.cookieJar.restore(api.accountUrl, previous.cookies)
                        sessionCookieEpoch = api.cookieJar.epoch
                    }
                    throw failure
                }
            }
        }

    /**
     * 充值配置。服务端按原始额度（TOKENS）展示时，充值数量按额度计，最低额随之换算。
     */
    suspend fun topUpInfo(): MapleResult<MapleTopUpInfo> =
        attempt("top-up info") {
            val status = cachedStatus ?: fetchStatus()
            val tokensPerUnit = if (status.displayInCurrency) null else status.quotaPerUnit
            withSession(lockHeld = false) { api.topUpInfo(it, tokensPerUnit) }
        }

    /** 询价；低于该方式的最低数量时不发请求。 */
    suspend fun topUpQuote(method: MapleTopUpMethod, amount: Long): MapleResult<String> {
        belowMinimum(method, amount)?.let { return it }
        return attempt("top-up quote") { withSession(lockHeld = false) { api.topUpQuote(it, method, amount) } }
    }

    /** 下单。成功只代表支付页已就绪；到账以订单状态与余额为准，界面回到前台时刷新。 */
    suspend fun createTopUpPayment(method: MapleTopUpMethod, amount: Long): MapleResult<MapleTopUpPayment> {
        belowMinimum(method, amount)?.let { return it }
        return attempt("top-up payment") {
            withSession(lockHeld = false) { api.createTopUpPayment(it, method, amount) }
        }
    }

    suspend fun buyTopUpProduct(product: MapleTopUpProduct): MapleResult<MapleTopUpPayment> =
        attempt("top-up product") { withSession(lockHeld = false) { api.buyTopUpProduct(it, product.productId) } }

    suspend fun topUpOrders(page: Int, pageSize: Int): MapleResult<MapleTopUpOrderPage> {
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, MAX_PAGE_SIZE)
        return attempt("top-up orders") { withSession(lockHeld = false) { api.topUpOrders(it, safePage, safeSize) } }
    }

    suspend fun topUpOrder(tradeNo: String): MapleResult<MapleTopUpOrder?> =
        attempt("top-up order") { withSession(lockHeld = false) { api.topUpOrder(it, tradeNo) } }

    private fun belowMinimum(method: MapleTopUpMethod, amount: Long): MapleResult.Failure? =
        if (amount < method.minAmount) {
            MapleResult.Failure(MapleFailureKind.Rejected, MapleAccountMessages.amountBelowMinimum(method.minAmount))
        } else {
            null
        }

    suspend fun register(request: MapleRegisterRequest, humanVerification: MapleHumanVerificationTokens? = null): MapleResult<Unit> =
        attempt("register") {
            MapleRegistrationIssue.check(request.username, request.password)?.let {
                throw MapleApiException(MapleFailureKind.Rejected, it.message())
            }
            api.register(
                request.copy(
                    username = request.username.trim(),
                    email = request.email.trim(),
                    verificationCode = request.verificationCode.trim(),
                    inviteCode = request.inviteCode.trim(),
                ),
                humanVerification,
            )
        }

    suspend fun refresh(): MapleResult<Unit> =
        exclusive(onCancelled = { notSignedInFailure() }) { refreshLocked() }

    /** 模型面板静默刷新分组：请求不占账户锁，回填时保留最新选择及其他账户状态。 */
    suspend fun refreshGroups(): MapleResult<Unit> {
        val expected = identity.value ?: return notSignedInFailure()
        val pending = synchronized(groupsRequestLock) {
            groupsRequest?.takeIf { it.first == expected && !it.second.isCompleted }?.second
                ?: scope.async {
                    attempt("refresh groups") {
                        val groups = withSession(lockHeld = false, expectedIdentity = expected) { api.groups(it) }
                        mutex.withLock {
                            currentCoroutineContext().ensureActive()
                            requireIdentity(expected)
                            val latest = session ?: throw notSignedIn()
                            val storedGroups = groups.map { MapleStoredSession.StoredGroup.of(it) }
                            if (latest.groups != storedGroups) {
                                val refreshing = signedInState()?.refreshing ?: false
                                publish(commit(latest.copy(groups = storedGroups)), refreshing = refreshing)
                            }
                        }
                    }
                }.also { work ->
                    groupsRequest = expected to work
                    work.invokeOnCompletion {
                        synchronized(groupsRequestLock) {
                            if (groupsRequest?.second === work) groupsRequest = null
                        }
                    }
                }
        }
        return pending.await()
    }

    suspend fun selectGroup(group: String): MapleResult<MapleModelConnection> {
        cancelOtherTarget(group.trim())
        return exclusive(onCancelled = { notSignedInFailure() }) {
            val current = session ?: return@exclusive notSignedInFailure()
            val name = group.trim()
            if (name.isEmpty() || (current.groups.isNotEmpty() && current.groups.none { it.name == name })) {
                return@exclusive MapleResult.Failure(MapleFailureKind.Rejected, MapleAccountMessages.groupUnknown(name))
            }
            pendingVerificationFor(name)?.let { return@exclusive it }
            clearInferenceVerificationLocked()
            preferredFamily = null
            connectLocked(current.copy(selectedGroup = name, awaitingChoice = false))
        }
    }

    /**
     * 用户确认想用的模型家族与分组：这时才创建这台设备的推理密钥、同步模型，
     * 并在同步到的模型里优先选中 [family] 家族的模型（没有时按原规则挑默认模型）。
     */
    suspend fun confirmModelChoice(group: String, family: MapleModelFamily?): MapleResult<MapleModelConnection> {
        cancelOtherTarget(group.trim())
        return exclusive(onCancelled = { notSignedInFailure() }) {
            val current = session ?: return@exclusive notSignedInFailure()
            val name = group.trim()
            if (name.isEmpty() || (current.groups.isNotEmpty() && current.groups.none { it.name == name })) {
                return@exclusive MapleResult.Failure(MapleFailureKind.Rejected, MapleAccountMessages.groupUnknown(name))
            }
            pendingVerificationFor(name)?.let { return@exclusive it }
            clearInferenceVerificationLocked()
            preferredFamily = family
            connectLocked(current.copy(selectedGroup = name, awaitingChoice = false))
        }
    }

    private fun cancelOtherTarget(
        group: String,
        purpose: MapleInferencePurpose = MapleInferencePurpose.CHAT,
        imageModelId: String? = null,
    ) {
        val current = session ?: return
        if (group.isEmpty() || current.groups.isNotEmpty() && current.groups.none { it.name == group }) return
        pendingTokenVerification?.takeIf {
            it.group != group || it.purpose != purpose || it.imageModelId != imageModelId
        }?.cancelled = true
        connectProgress?.takeIf {
            it.purpose == MapleInferencePurpose.IMAGE &&
                (it.imageIntent?.onlyIfUnset != true || purpose == MapleInferencePurpose.IMAGE) &&
                (it.group != group || it.purpose != purpose || it.imageModelId != imageModelId)
        }?.imageIntent?.cancelled = true
    }

    /** 某个分组可用的模型 ID：只读，不创建密钥，供选择模型与分组时归类。 */
    suspend fun groupModels(group: String): MapleResult<List<String>> =
        attempt("group models") {
            MapleModelCatalog.prepare(withSession(lockHeld = false) { api.appModels(it, group) }).map { it.modelId }
        }

    /** 生图目录独立读取，不发钥，也不改变当前聊天分组。 */
    suspend fun groupImageModels(group: String): MapleResult<List<Model>> =
        attempt("image group models") {
            ImageGenModelCatalog.prepare(withSession(lockHeld = false) { api.appModels(it, group) })
        }

    suspend fun connectImageGeneration(
        group: String,
        modelId: String,
        onlyIfUnset: Boolean = false,
        expectedIdentity: MapleSessionIdentity? = null,
    ): MapleResult<MapleModelConnection> {
        val name = group.trim()
        val model = modelId.trim()
        val caller = currentCoroutineContext()[Job].takeIf { onlyIfUnset }
        if (!onlyIfUnset) cancelOtherTarget(name, MapleInferencePurpose.IMAGE, model)
        return exclusive(onCancelled = { notSignedInFailure() }, followCaller = onlyIfUnset) {
            val current = session ?: return@exclusive notSignedInFailure()
            if (onlyIfUnset && (caller?.isActive == false || pendingTokenVerification != null ||
                    connectProgress != null || expectedIdentity != null && identity.value != expectedIdentity)) {
                return@exclusive notSignedInFailure()
            }
            if (name.isEmpty() || (current.groups.isNotEmpty() && current.groups.none { it.name == name })) {
                return@exclusive MapleResult.Failure(MapleFailureKind.Rejected, MapleAccountMessages.groupUnknown(name))
            }
            pendingVerificationFor(name, MapleInferencePurpose.IMAGE, model)?.let { return@exclusive it }
            clearInferenceVerificationLocked()
            val intent = ImageConnectionIntent(requireNotNull(identity.value), onlyIfUnset, caller)
            connectProgress = ConnectProgress(
                current.userId, name, tokenName(), needsSelection = false,
                purpose = MapleInferencePurpose.IMAGE, imageModelId = model,
                imageIntent = intent,
            )
            try {
                connectImageLocked(current)
            } finally {
                if (onlyIfUnset && connectProgress?.imageIntent === intent) connectProgress = null
            }
        }
    }

    suspend fun syncModelConnection(interactive: Boolean = true): MapleResult<MapleModelConnection> =
        exclusive(onCancelled = { notSignedInFailure() }) {
            // 还没选择模型与分组时不替用户决定：由界面先让用户选。
            if (session?.awaitingChoice == true) {
                return@exclusive MapleResult.Failure(MapleFailureKind.Rejected, MapleAccountMessages.choiceRequired())
            }
            pendingVerificationFor(session?.selectedGroup)?.let { return@exclusive it }
            clearInferenceVerificationLocked()
            connectLocked(interactive = interactive)
        }

    private fun pendingVerificationFor(
        group: String?,
        purpose: MapleInferencePurpose = MapleInferencePurpose.CHAT,
        imageModelId: String? = null,
    ): MapleResult.Failure? {
        val current = signedInState()?.inferenceVerification ?: return null
        val pending = pendingTokenVerification ?: return null
        if (pending.cancelled || !current.interactive || pending.group != group ||
            pending.purpose != purpose || pending.imageModelId != imageModelId
        ) return null
        return MapleResult.Failure(MapleFailureKind.Rejected, current.recoveryReason ?: MapleAccountMessages.verifyForModels())
    }

    internal suspend fun completeDeviceSignIn(credentials: MapleCredentials, cookies: List<String>): MapleSignInResult =
        mutex.withLock {
            currentCoroutineContext().ensureActive()
            if (session != null) return@withLock signInCancelled()
            signInAttempt("device sign-in") {
                val status = fetchStatus()
                currentCoroutineContext().ensureActive()
                api.cookieJar.restore(api.accountUrl, cookies)
                loginResult(MapleLoginOutcome.Signed(credentials), status)
            }
        }

    suspend fun submitInferenceVerification(method: String, value: String): MapleResult<MapleModelConnection> {
        val pending = pendingTokenVerification ?: return notSignedInFailure()
        val initial = signedInState()?.inferenceVerification ?: return notSignedInFailure()
        return exclusive(onCancelled = { notSignedInFailure() }) {
            if (pendingTokenVerification !== pending || pending.cancelled || identity.value != pending.identity) return@exclusive notSignedInFailure()
            val verification = signedInState()?.inferenceVerification ?: return@exclusive notSignedInFailure()
            if (initial !== verification || verification.submitting || method !in verification.methods || verification.browser != MapleTokenBrowserState.Idle) return@exclusive notSignedInFailure()
            state.value = requireNotNull(signedInState()).copy(inferenceVerification = verification.copy(submitting = true, error = null))
            val result = attempt("inference verification") {
                val proof = withSession(lockHeld = true) { tokenClient.verify(it, pending.challenge, method, value) }
                finishInferenceVerification(pending.identity, pending.challenge, proof)
            }
            when (result) {
                is MapleResult.Failure -> {
                    if (pendingTokenVerification === pending && !pending.cancelled) {
                        signedInState()?.let { state.value = it.copy(inferenceVerification = verification.copy(submitting = false, error = result.message)) }
                    }
                    result
                }
                is MapleResult.Success -> continueConnectionLocked(result.value)
            }
        }
    }

    fun startBrowserInferenceVerification() {
        val pending = pendingTokenVerification ?: return
        scope.launch {
            mutex.withLock {
                if (pendingTokenVerification !== pending || pending.cancelled) return@withLock
                val verification = signedInState()?.inferenceVerification ?: return@withLock
                if (identity.value != pending.identity || verification.submitting || verification.browser == MapleTokenBrowserState.Completing) return@withLock
                proofFlow.start(pending.identity, pending.challenge)
            }
        }
    }

    fun takeInferenceVerificationBrowserUrl(): String? = proofFlow.takeBrowserUrl(identity.value)

    fun cancelInferenceVerification() {
        val pending = pendingTokenVerification
        val imageIntent = connectProgress?.imageIntent
        if (pending == null && imageIntent == null) return
        // 网络验证持有账户锁；先撤销当前轮次，避免迟到的 proof 越过取消继续发钥。
        pending?.cancelled = true
        imageIntent?.cancelled = true
        proofFlow.cancel()
        scope.launch {
            mutex.withLock {
                if (pending != null && pendingTokenVerification === pending ||
                    imageIntent != null && connectProgress?.imageIntent === imageIntent
                ) {
                    clearInferenceVerificationLocked()
                }
            }
        }
    }

    private fun matchesPendingVerification(pending: MapleTokenProofAttempt): Boolean =
        pending.isCurrent() && identity.value == pending.identity &&
            pendingTokenVerification?.let { !it.cancelled && it.identity == pending.identity && it.challenge === pending.challenge } == true

    private fun clearInferenceVerificationLocked() {
        proofFlow.cancel()
        connectProgress?.imageIntent?.cancelled = true
        if (pendingTokenVerification != null || connectProgress?.imageIntent != null) {
            connectProgress = null
            preferredFamily = null
        }
        pendingTokenVerification = null
        signedInState()?.let { state.value = it.copy(inferenceVerification = null) }
    }

    /** 密码、两步验证与浏览器领取的 proof 最终都消费原始 ensure 请求体。锁内调用。 */
    private suspend fun finishInferenceVerification(expected: MapleSessionIdentity, challenge: MapleTokenChallenge, proof: String): MapleStoredSession {
        val pending = pendingTokenVerification?.takeIf { !it.cancelled && it.challenge === challenge } ?: throw notSignedIn()
        val step = connectProgress ?: throw notSignedIn()
        val token = try {
            withSession(lockHeld = true, expectedIdentity = expected, retryUnauthorized = challenge.originalBody == null) { credentials ->
                tokenClient.complete(credentials, challenge, proof)
            }
        } catch (failure: MapleApiException) {
            if (challenge.originalBody != null && pendingTokenVerification === pending && !pending.cancelled) {
                pendingTokenVerification = null
                connectProgress = null
                preferredFamily = null
                signedInState()?.let { state.value = it.copy(
                    inferenceVerification = null,
                    connectionError = if (step.purpose == MapleInferencePurpose.CHAT) failure.message else it.connectionError,
                    imageConnectionError = if (step.purpose == MapleInferencePurpose.IMAGE) failure.message else it.imageConnectionError,
                ) }
            }
            throw failure
        }
        if (pending.cancelled) throw notSignedIn()
        step.imageIntent?.let(::requireImageIntent)
        connectProgress = step.copy(token = token)
        if (step.purpose == MapleInferencePurpose.IMAGE) {
            pending.completed = true
        } else {
            pendingTokenVerification = null
            signedInState()?.let { state.value = it.copy(inferenceVerification = null) }
        }
        val current = session ?: throw notSignedIn()
        return if (step.purpose == MapleInferencePurpose.IMAGE) current
        else current.copy(selectedGroup = step.group, awaitingChoice = false)
    }

    suspend fun redeem(code: String): MapleResult<Long> {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) {
            return MapleResult.Failure(MapleFailureKind.Rejected, MapleAccountMessages.redeemCodeBlank())
        }
        return attempt("redeem") { withSession(lockHeld = false) { api.redeem(it, trimmed) } }
            .also { if (it is MapleResult.Success) refreshLater() }
    }

    suspend fun checkInStatus(): MapleResult<MapleCheckInStatus> =
        attempt("check-in status") { withSession(lockHeld = false) { api.checkInStatus(it, currentMonth()) } }

    suspend fun checkIn(humanVerification: MapleHumanVerificationTokens? = null): MapleResult<Long> =
        attempt("check-in") { withSession(lockHeld = false) { api.checkIn(it, humanVerification) } }
            .also { if (it is MapleResult.Success) refreshLater() }

    suspend fun usageLogs(page: Int, pageSize: Int): MapleResult<MapleUsagePage> {
        val safePage = page.coerceAtLeast(1)
        val safeSize = pageSize.coerceIn(1, MAX_PAGE_SIZE)
        return attempt("usage logs") { withSession(lockHeld = false) { api.usageLogs(it, safePage, safeSize) } }
    }

    /** 分享与同步共用账户会话，原始冲突响应留给各自的数据层处理。 */
    suspend fun appRequest(method: String, path: String, body: String?, expectedIdentity: MapleSessionIdentity? = null): MapleAppHttpResponse =
        withSession(lockHeld = false, expectedIdentity = expectedIdentity) {
            require(path.startsWith("/api/app/"))
            api.appRequest(it, method, path, body)
        }

    /**
     * 退出登录：先取消进行中的登录、刷新与推理接入，再清除本机会话并通知服务端注销。
     * 通知失败不影响本机退出。[removeProvider] 为 false 时推理密钥留在模型服务商里，推理照常可用。
     */
    suspend fun signOut(removeProvider: Boolean) {
        connectProgress?.imageIntent?.cancelled = true
        proofFlow.cancel()
        cancelRunning()
        // 在应用级作用域里完成：调用方离开页面也不会留下半退出的状态。
        scope.async {
            mutex.withLock {
                val current = session
                invalidateSession()
                session = null
                challenge = null
                connectProgress = null
                pendingTokenVerification = null
                state.value = MapleAccountState.SignedOut
                clearStoredSession()
                if (current != null) {
                    try {
                        withTimeoutOrNull(LOGOUT_TIMEOUT_MILLIS) { api.logout(current.credentials()) }
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: Exception) {
                        logger.warn("Maple_AI logout failed: ${failure.kindForLog()}")
                    }
                }
                api.cookieJar.clear()
                savedCookieRevision = api.cookieJar.revision
                if (removeProvider) {
                    try {
                        provider.clear()
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: Exception) {
                        logger.warn("Maple_AI provider clear failed: ${failure.safeLogType()}")
                    }
                    try {
                        if (current != null) imageConnection?.clear(current.userId)
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: Exception) {
                        logger.warn("Maple_AI image credentials clear failed: ${failure.safeLogType()}")
                    }
                }
            }
        }.await()
    }

    private suspend fun loginResult(outcome: MapleLoginOutcome, status: MapleServiceStatus): MapleSignInResult =
        when (outcome) {
            is MapleLoginOutcome.Signed -> {
                challenge = null
                establishSession(outcome.credentials, status)
                MapleSignInResult.Success
            }
            is MapleLoginOutcome.TwoFactor -> {
                challenge = outcome.challenge
                MapleSignInResult.TwoFactorRequired
            }
            MapleLoginOutcome.VerificationUnsupported -> {
                challenge = null
                MapleSignInResult.Failure(MapleFailureKind.Rejected, MapleAccountMessages.verificationUnsupported())
            }
        }

    /**
     * 登录完成：读取账户与分组、保存会话。默认等用户选择想用的模型与分组后再创建密钥；
     * [awaitChoiceAfterSignIn] 为 false 时在后台立即按默认分组接入。锁内调用。
     */
    private suspend fun establishSession(credentials: MapleCredentials, status: MapleServiceStatus) {
        val user = api.self(credentials)
        // 新的登录从头接入：上一个账户留下的半路进度不能用在这个账户上。
        connectProgress = null
        preferredFamily = null
        // 分组读不到不影响登录：推理接入退回账户自身分组，下次刷新再补齐。
        val groups = try {
            api.groups(credentials)
        } catch (failure: MapleApiException) {
            if (failure.kind == MapleFailureKind.Unauthorized) throw failure
            logger.warn("Maple_AI groups unavailable at sign-in: ${failure.kind}")
            emptyList()
        }
        val established = commit(
            MapleStoredSession(
                userId = user.id,
                accessToken = credentials.accessToken,
                accessExpiresAt = credentials.accessExpiresAt,
                sessionId = credentials.sessionId,
                selectedGroup = chooseGroup(groups, user, status),
                user = MapleStoredSession.StoredUser.of(user),
                groups = groups.map { MapleStoredSession.StoredGroup.of(it) },
                status = MapleStoredSession.StoredStatus.of(status),
                connection = null,
                awaitingChoice = awaitChoiceAfterSignIn,
            ),
        )
        beginSession(established.userId)
        publish(
            established,
            refreshing = !awaitChoiceAfterSignIn,
            refreshError = null,
            connectionError = null,
            inferenceVerification = null,
            imageConnection = null,
            imageConnectionError = null,
        )
        logger.info("Maple_AI signed in")
        connectJob = if (awaitChoiceAfterSignIn) null else scope.launch { syncModelConnection(interactive = false) }
    }

    private suspend fun refreshLocked(): MapleResult<Unit> {
        val current = session ?: return notSignedInFailure()
        publish(current, refreshing = true)
        val result = attempt("refresh") {
            val status = fetchStatus()
            val user = withSession(lockHeld = true) { api.self(it) }
            val groups = withSession(lockHeld = true) { api.groups(it) }
            val latest = session ?: throw notSignedIn()
            val updated = commit(
                latest.copy(
                    user = MapleStoredSession.StoredUser.of(user),
                    groups = groups.map { MapleStoredSession.StoredGroup.of(it) },
                    status = MapleStoredSession.StoredStatus.of(status),
                    // 用户选过的分组保持不变；即使服务端撤掉了它，也如实展示，由推理接入给出原因。
                    selectedGroup = latest.selectedGroup.ifBlank { chooseGroup(groups, user, status) },
                ),
            )
            publish(updated, refreshing = false, refreshError = null)
        }
        if (result is MapleResult.Failure) {
            session?.let { publish(it, refreshing = false, refreshError = result.message) }
        }
        return result
    }

    private suspend fun continueConnectionLocked(current: MapleStoredSession): MapleResult<MapleModelConnection> =
        if (connectProgress?.purpose == MapleInferencePurpose.IMAGE) connectImageLocked(current)
        else connectLocked(current)

    private suspend fun connectImageLocked(current: MapleStoredSession): MapleResult<MapleModelConnection> {
        val step = connectProgress?.takeIf { it.userId == current.userId && it.purpose == MapleInferencePurpose.IMAGE }
            ?: return notSignedInFailure()
        val intent = step.imageIntent ?: return notSignedInFailure()
        signedInState()?.let { state.value = it.copy(imageConnectionError = null) }
        val result = attempt("image model connection") {
            requireImageIntent(intent)
            val target = imageConnection ?: throw IllegalStateException(MapleAccountMessages.providerMissing())
            val modelId = step.imageModelId.orEmpty()
            val models = ImageGenModelCatalog.prepare(catalogFor(step.group))
            requireImageIntent(intent)
            if (models.none { it.modelId == modelId }) {
                throw MapleApiException(MapleFailureKind.Rejected, MapleAccountMessages.noModels(step.group))
            }
            connectProgress = step.copy(token = null)
            val token = step.token ?: withSession(lockHeld = true) {
                inferenceToken(it, step.tokenName, step.group, interactive = !intent.onlyIfUnset)
            }
            requireImageIntent(intent)
            if (token.group != step.group) {
                throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.tokenGroupMismatch())
            }
            val key = token.plainKey ?: throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.keyUnusable())
            currentCoroutineContext().ensureActive()
            requireImageIntent(intent)
            providerStep {
                if (intent.onlyIfUnset) {
                    check(target.saveIfUnset(current.userId, step.group, modelId, key)) {
                        AppStrings.get(R.string.maple_imagegen_default_skipped, "生图配置已有更改，已保留你的设置")
                    }
                } else target.save(current.userId, step.group, modelId, key)
            }
            MapleModelConnection(
                providerId = MapleBrand.PROVIDER_ID,
                group = step.group,
                tokenName = token.name,
                maskedKey = mask(key),
                modelCount = models.size,
                syncedAtMillis = clock(),
            )
        }
        val waiting = result is MapleResult.Failure && pendingTokenVerification?.let {
            !it.cancelled && !it.completed && !intent.cancelled
        } == true
        if (!waiting) {
            pendingTokenVerification = null
            if (connectProgress?.imageIntent === intent) connectProgress = null
        }
        signedInState()?.let { latest ->
            state.value = when (result) {
                is MapleResult.Success -> latest.copy(imageConnection = result.value, imageConnectionError = null, inferenceVerification = null)
                is MapleResult.Failure -> latest.copy(
                    imageConnectionError = result.message.takeUnless { waiting || intent.cancelled },
                    inferenceVerification = latest.inferenceVerification.takeIf { waiting },
                )
            }
        }
        return result
    }

    private fun requireImageIntent(intent: ImageConnectionIntent) {
        requireIdentity(intent.identity)
        if (intent.cancelled || intent.automaticCaller?.isActive == false || connectProgress?.imageIntent !== intent) {
            throw MapleApiException(
                MapleFailureKind.Rejected,
                AppStrings.get(R.string.maple_account_proof_cancelled, "本次模型接入验证已取消，可重新发起验证"),
            )
        }
    }

    private suspend fun connectLocked(current: MapleStoredSession? = session, interactive: Boolean = true): MapleResult<MapleModelConnection> {
        current ?: return notSignedInFailure()
        publish(session ?: return notSignedInFailure(), refreshing = true)
        val result = attempt("model connection") { connect(current, interactive) }
        val latest = session
        if (latest != null) {
            when (result) {
                is MapleResult.Success -> publish(
                    commit(
                        latest.copy(
                            selectedGroup = result.value.group,
                            awaitingChoice = current.awaitingChoice,
                            connection = MapleStoredSession.StoredConnection.of(result.value),
                        ),
                    ),
                    refreshing = false,
                    connectionError = null,
                )
                is MapleResult.Failure -> {
                    // 需要验证时保存这次选择供 proof 完成后继续；其他失败保留原连接与分组。
                    val retained = if (pendingTokenVerification != null && latest.connection == null && pendingTokenVerification?.challenge?.originalBody == null) {
                        commit(latest.copy(selectedGroup = current.selectedGroup, awaitingChoice = current.awaitingChoice))
                    } else {
                        latest
                    }
                    publish(retained, refreshing = false, connectionError = if (pendingTokenVerification == null) result.message else null)
                }
            }
        }
        return result
    }

    /**
     * 推理接入：取得这台设备的推理密钥，写入内置 Maple_AI 服务商，按密钥实际可用的模型同步目录。
     * 用户当前没有可用的模型选择时，顺带选中 Maple_AI 的默认模型；已有可用选择时不改动。
     */
    private suspend fun connect(start: MapleStoredSession, interactive: Boolean): MapleModelConnection {
        val group = start.selectedGroup.ifBlank {
            chooseGroup(
                start.groups.map { it.toModel() },
                start.user.toModel(),
                start.status?.toModel() ?: MapleServiceStatus.Default,
            )
        }
        val tokenName = tokenName()
        val step = connectProgress?.takeIf { it.purpose == MapleInferencePurpose.CHAT && it.matches(start.userId, group, tokenName) }
            // 必须在写入密钥之前判断，否则写入后的 Maple_AI 会让“当前没有可用选择”被误判为已有。
            ?: ConnectProgress(start.userId, group, tokenName, needsSelection = !providerStep { provider.hasUsableSelection() })
        connectProgress = step.copy(token = null)
        val token = step.token ?: withSession(lockHeld = true) { inferenceToken(it, tokenName, group, interactive) }
        if (token.group != group) {
            connectProgress = null
            throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.tokenGroupMismatch())
        }
        val key = token.plainKey ?: throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.keyUnusable())
        val models = MapleModelCatalog.prepare(catalogFor(group))
        if (models.isEmpty()) {
            throw MapleApiException(MapleFailureKind.Rejected, MapleAccountMessages.noModels(group))
        }
        // 新分组的密钥与目录都取到后再替换，读取失败时继续使用原来的模型连接。
        currentCoroutineContext().ensureActive()
        val written = providerStep { provider.writeKey(key) }
        val count = providerStep { provider.applyModels(written, models) }
        // 用户刚挑了模型家族时，优先选中这个家族里的模型；没有这个家族的模型时按原规则处理。
        val family = preferredFamily
        val familySelected = family != null &&
            providerStep { provider.selectDefaultModel { MapleModelFamily.of(it.modelId) == family } }
        if (!familySelected && step.needsSelection) providerStep { provider.selectDefaultModel() }
        preferredFamily = null
        connectProgress = null
        logger.info("Maple_AI model connection synced: $count models")
        return MapleModelConnection(
            providerId = MapleBrand.PROVIDER_ID,
            group = group,
            tokenName = token.name,
            maskedKey = mask(key),
            modelCount = count,
            syncedAtMillis = clock(),
        )
    }

    /** 由服务端按账户、设备与分组复用应用密钥；需要验证时保留同一份请求体等待用户完成。 */
    private suspend fun inferenceToken(credentials: MapleCredentials, name: String, group: String, interactive: Boolean): MapleRemoteToken {
        val imageIntent = connectProgress?.imageIntent
        imageIntent?.let(::requireImageIntent)
        val body = buildJsonObject {
            put("device_id", deviceId())
            put("name", name)
            put("group", group)
        }.toString()
        val result = try {
            tokenClient.ensure(credentials, body)
        } catch (failure: MapleApiException) {
            imageIntent?.let(::requireImageIntent)
            if (failure.httpStatus == 409 && failure.bindingError in INVALID_BINDING_CODES) {
                forgetInvalidBinding(group)
            }
            throw failure
        }
        imageIntent?.let(::requireImageIntent)
        if (result is MapleTokenEnsureResult.Ready) return result.token
        val recovery = result as? MapleTokenEnsureResult.Recoverable
        if (recovery != null) {
            forgetInvalidBinding(group)
            if (!interactive) throw MapleApiException(MapleFailureKind.Rejected, recovery.reason, 409)
        }
        if (!interactive && imageIntent?.onlyIfUnset == true) {
            throw MapleApiException(MapleFailureKind.Rejected, MapleAccountMessages.verifyForModels())
        }
        val prepared = tokenClient.prepare(credentials, recovery?.requestBody ?: body, body.takeIf { recovery != null })
        imageIntent?.let(::requireImageIntent)
        proofFlow.cancel()
        val step = requireNotNull(connectProgress)
        pendingTokenVerification = PendingVerification(requireNotNull(identity.value), prepared, group, step.purpose, step.imageModelId)
        signedInState()?.let { state.value = it.copy(inferenceVerification = MapleInferenceVerification(
            prepared.methods, recoveryReason = recovery?.reason, interactive = interactive,
            purpose = step.purpose,
        )) }
        throw MapleApiException(MapleFailureKind.Rejected, recovery?.reason ?: MapleAccountMessages.verifyForModels())
    }

    private suspend fun forgetInvalidBinding(group: String) {
        val current = session ?: return
        if (connectProgress?.purpose == MapleInferencePurpose.IMAGE) {
            providerStep { imageConnection?.clearBoundKey(current.userId, group) }
            signedInState()?.let { state.value = it.copy(imageConnection = null) }
            return
        }
        val connection = current.connection?.takeIf { it.group == group } ?: return
        providerStep { provider.clearBoundKey(connection.maskedKey) }
        commit(current.copy(connection = null))
    }

    /** 账户目录按真实分组过滤；省略的能力保持未知，不套用其他厂商的同名模型预设。 */
    private suspend fun catalogFor(group: String): List<Model> =
        try {
            withSession(lockHeld = true) { api.appModels(it, group) }
        } catch (failure: MapleApiException) {
            if (failure.kind == MapleFailureKind.Unauthorized) throw failure
            throw MapleApiException(failure.kind, MapleAccountMessages.modelCatalog(failure.message), failure.httpStatus)
        }

    /**
     * 带会话调用账户接口。HTTP 401 时用续期接口换新会话后重试一次；
     * [lockHeld] 表示调用方已持有 [mutex]（锁不可重入，续期时不能再次加锁）。
     */
    private suspend fun <T> withSession(
        lockHeld: Boolean,
        expectedIdentity: MapleSessionIdentity? = null,
        retryUnauthorized: Boolean = true,
        call: suspend (MapleCredentials) -> T,
    ): T {
        val expected = expectedIdentity ?: identity.value ?: throw notSignedIn()
        val current = session ?: throw notSignedIn()
        val cookieEpoch = sessionCookieEpoch
        requireIdentity(expected)
        val result = try {
            call(current.credentials().copy(cookieEpoch = cookieEpoch))
        } catch (failure: MapleApiException) {
            if (failure.kind != MapleFailureKind.Unauthorized || !retryUnauthorized) throw failure
            // 未持锁的调用可能来自主线程；续期要加密落盘，放到应用级作用域里执行。
            val renewed = if (lockHeld) renew(current, expected) else scope.async { mutex.withLock { renew(current, expected) } }.await()
            val renewedCookieEpoch = sessionCookieEpoch
            requireIdentity(expected)
            call(renewed.copy(cookieEpoch = renewedCookieEpoch))
        }
        requireIdentity(expected)
        if (!lockHeld) saveCookiesLater(expected)
        return result
    }

    /**
     * 续期失效的会话。服务端拒绝续期时退出登录，但不动模型服务商里的推理密钥，推理不受影响；
     * 网络或服务端故障不算失效，保留会话，下次再试。锁内调用。
     */
    private suspend fun renew(stale: MapleStoredSession, expected: MapleSessionIdentity): MapleCredentials {
        requireIdentity(expected)
        val current = session ?: throw notSignedIn()
        // 另一个请求已经续期成功，直接用新的凭据。
        if (current.credentials() != stale.credentials()) return current.credentials()
        val outcome = try {
            api.refreshSession(current.credentials())
        } catch (failure: MapleApiException) {
            if (failure.kind == MapleFailureKind.Network || failure.kind == MapleFailureKind.Server) throw failure
            expire()
            throw MapleApiException(MapleFailureKind.Unauthorized, MapleAccountMessages.sessionExpired())
        }
        if (outcome !is MapleLoginOutcome.Signed || outcome.credentials.userId != current.userId) {
            expire()
            throw MapleApiException(MapleFailureKind.Unauthorized, MapleAccountMessages.sessionExpired())
        }
        logger.info("Maple_AI session renewed")
        return commit(current.withCredentials(outcome.credentials)).credentials()
    }

    private fun expire() {
        logger.info("Maple_AI session expired")
        invalidateSession()
        session = null
        challenge = null
        connectProgress = null
        pendingTokenVerification = null
        api.cookieJar.clear()
        savedCookieRevision = api.cookieJar.revision
        clearStoredSession()
        state.value = MapleAccountState.SignedOut
    }

    /** 替换会话、带上最新 Cookie 并落盘。落盘失败只影响下次启动时的恢复，本次照常使用。锁内调用。 */
    private fun commit(updated: MapleStoredSession): MapleStoredSession {
        val revision = api.cookieJar.revision
        val withCookies = updated.copy(cookies = api.cookieJar.snapshot())
        session = withCookies
        sessionCookieEpoch = api.cookieJar.epoch
        savedCookieRevision = revision
        try {
            sessions.write(withCookies)
        } catch (failure: Exception) {
            logger.warn("Maple_AI session save failed: ${failure.safeLogType()}")
        }
        return withCookies
    }

    private fun clearStoredSession() {
        try {
            sessions.clear()
        } catch (failure: Exception) {
            logger.warn("Maple_AI session clear failed: ${failure.safeLogType()}")
        }
    }

    /** 只读请求不占锁；服务端更新了 Cookie 时在后台进锁落盘。 */
    private fun saveCookiesLater(expected: MapleSessionIdentity) {
        if (api.cookieJar.revision == savedCookieRevision) return
        scope.launch { mutex.withLock { if (identity.value == expected) session?.let { commit(it) } } }
    }

    private fun beginSession(accountId: Long) {
        connectProgress?.imageIntent?.cancelled = true
        connectProgress = null
        proofFlow.cancel()
        pendingTokenVerification = null
        identity.value = MapleSessionIdentity(accountId, ++generation)
    }

    private fun invalidateSession() {
        connectProgress?.imageIntent?.cancelled = true
        proofFlow.cancel()
        generation++
        identity.value = null
    }

    private fun requireIdentity(expected: MapleSessionIdentity) {
        if (identity.value != expected || session?.userId != expected.accountId) throw notSignedIn()
    }

    /** 兑换、签到改变了余额：在后台刷新账户，界面随 [state] 更新。 */
    private fun refreshLater() {
        scope.launch { refresh() }
    }

    private fun publish(
        current: MapleStoredSession,
        refreshing: Boolean,
        refreshError: String? = signedInState()?.refreshError,
        connectionError: String? = signedInState()?.connectionError,
        inferenceVerification: MapleInferenceVerification? = signedInState()?.inferenceVerification,
        imageConnection: MapleModelConnection? = signedInState()?.imageConnection,
        imageConnectionError: String? = signedInState()?.imageConnectionError,
    ) {
        state.value = MapleAccountState.SignedIn(
            user = current.user.toModel(),
            status = current.status?.toModel() ?: cachedStatus ?: MapleServiceStatus.Default,
            groups = current.groups.map { it.toModel() },
            selectedGroup = current.selectedGroup,
            connection = current.connection?.toModel(),
            connectionError = connectionError,
            refreshing = refreshing,
            refreshError = refreshError,
            inferenceVerification = inferenceVerification,
            awaitingChoice = current.awaitingChoice,
            imageConnection = imageConnection,
            imageConnectionError = imageConnectionError,
        )
    }

    private fun signedInState(): MapleAccountState.SignedIn? = state.value as? MapleAccountState.SignedIn

    /** 多个页面同时刷新公共配置时共享在途请求，完成后仍允许重新读取云端最新值。 */
    private suspend fun fetchStatus(): MapleServiceStatus {
        val pending = synchronized(statusRequestLock) {
            statusRequest?.takeUnless { it.isCompleted }
                ?: scope.async { api.status().also { cachedStatus = it } }.also { work ->
                    statusRequest = work
                    work.invokeOnCompletion {
                        synchronized(statusRequestLock) {
                            if (statusRequest === work) statusRequest = null
                        }
                    }
                }
        }
        return pending.await()
    }

    /**
     * 在应用级作用域里持锁执行改动会话的操作。调用方被取消时照常传播；
     * 操作被退出登录取消时，调用方拿到 [onCancelled] 给出的结果。
     */
    private suspend fun <T> exclusive(onCancelled: () -> T, followCaller: Boolean = false, block: suspend () -> T): T {
        val work = scope.async { mutex.withLock { block() } }
        synchronized(running) { running += work }
        work.invokeOnCompletion { synchronized(running) { running -= work } }
        return try {
            work.await()
        } catch (cancelled: CancellationException) {
            if (followCaller) work.cancel(cancelled)
            currentCoroutineContext().ensureActive()
            onCancelled()
        }
    }

    private fun cancelRunning() {
        val works = synchronized(running) { running.toList() }
        works.forEach { it.cancel() }
    }

    /** 执行账户请求并转成结果。日志只记录失败类别，不记录原文：原文可能带有账户信息。 */
    private suspend fun <T> attempt(action: String, block: suspend () -> T): MapleResult<T> = try {
        MapleResult.Success(block())
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: MapleApiException) {
        logger.warn("Maple_AI $action failed: ${failure.kind}")
        MapleResult.Failure(failure.kind, failure.message, failure.paymentOrderId)
    } catch (failure: Exception) {
        logger.warn("Maple_AI $action failed: ${failure.safeLogType()}")
        MapleResult.Failure(MapleFailureKind.Server, failure.message?.takeIf { it.isNotBlank() } ?: failure.safeLogType())
    }

    private suspend fun signInAttempt(action: String, block: suspend () -> MapleSignInResult): MapleSignInResult =
        when (val result = attempt(action) { block() }) {
            is MapleResult.Success -> result.value
            is MapleResult.Failure -> MapleSignInResult.Failure(result.kind, result.message)
        }

    /** 模型服务商的本地写入失败统一转成账户层失败，原因取系统给出的说明。 */
    private suspend fun <T> providerStep(block: suspend () -> T): T = try {
        block()
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: MapleApiException) {
        throw failure
    } catch (failure: Exception) {
        logger.warn("Maple_AI provider update failed: ${failure.safeLogType()}")
        throw MapleApiException(
            MapleFailureKind.Server,
            MapleAccountMessages.providerWrite(failure.message?.takeIf { it.isNotBlank() } ?: failure.safeLogType()),
        )
    }

    private fun tokenName(): String {
        val device = deviceName().trim().ifBlank { DEFAULT_DEVICE_NAME }
        val source = MapleBrand.ACCOUNT_TOKEN_NAME_PREFIX + device
        return buildString {
            var bytes = 0
            val points = source.codePoints().iterator()
            while (points.hasNext()) {
                val chars = String(Character.toChars(points.nextInt()))
                val size = chars.toByteArray(Charsets.UTF_8).size
                if (bytes + size > MAX_TOKEN_NAME_LENGTH) break
                append(chars)
                bytes += size
            }
        }.trimEnd()
    }

    private fun currentMonth(): String =
        YearMonth.from(Instant.ofEpochMilli(clock()).atZone(ZoneId.systemDefault())).toString()

    private fun signInCancelled(): MapleSignInResult =
        MapleSignInResult.Failure(MapleFailureKind.Unauthorized, MapleAccountMessages.notSignedIn())

    private fun notSignedInFailure(): MapleResult.Failure =
        MapleResult.Failure(MapleFailureKind.Unauthorized, MapleAccountMessages.notSignedIn())

    private fun notSignedIn(): MapleApiException =
        MapleApiException(MapleFailureKind.Unauthorized, MapleAccountMessages.notSignedIn())

    private fun Exception.kindForLog(): String = (this as? MapleApiException)?.kind?.name ?: safeLogType()

    /** [token] 仅用于验证成功后立即续接目录同步，不进日志。 */
    private data class ConnectProgress(
        val userId: Long,
        val group: String,
        val tokenName: String,
        val needsSelection: Boolean,
        val token: MapleRemoteToken? = null,
        val purpose: MapleInferencePurpose = MapleInferencePurpose.CHAT,
        val imageModelId: String? = null,
        val imageIntent: ImageConnectionIntent? = null,
    ) {
        fun matches(userId: Long, group: String, tokenName: String): Boolean =
            this.userId == userId && this.group == group && this.tokenName == tokenName

        override fun toString(): String = "ConnectProgress(redacted)"
    }

    internal companion object {
        private val INVALID_BINDING_CODES = setOf("token_deleted", "token_credential_changed", "token_disabled", "token_expired", "insufficient_quota")
        const val DEFAULT_GROUP = "default"
        const val DEFAULT_DEVICE_NAME = "Android"

        /** 服务端按 UTF-8 字节限制密钥名称长度。 */
        const val MAX_TOKEN_NAME_LENGTH = 50
        const val MAX_PAGE_SIZE = 100
        const val LOGOUT_TIMEOUT_MILLIS = 5_000L
        private const val MILLIS_PER_SECOND = 1_000L
        private const val MASK_PREFIX = 7
        private const val MASK_SUFFIX = 4

        /**
         * 推理接入默认使用的分组：服务端默认用 auto 且账户可用 auto 时选 auto，
         * 否则用账户自身分组，再否则取第一个可用分组。
         */
        fun chooseGroup(groups: List<MapleAccountGroup>, user: MapleAccountUser, status: MapleServiceStatus): String {
            val names = groups.map { it.name }
            return when {
                status.defaultUseAutoGroup && MapleAccountWire.AUTO_GROUP in names -> MapleAccountWire.AUTO_GROUP
                user.group.isNotBlank() && (names.isEmpty() || user.group in names) -> user.group
                names.isNotEmpty() -> names.first()
                else -> user.group.ifBlank { DEFAULT_GROUP }
            }
        }

        /** 只用于展示的脱敏密钥。 */
        fun mask(key: String): String =
            if (key.length <= MASK_PREFIX + MASK_SUFFIX + 4) "****" else key.take(MASK_PREFIX) + "****" + key.takeLast(MASK_SUFFIX)
    }
}
