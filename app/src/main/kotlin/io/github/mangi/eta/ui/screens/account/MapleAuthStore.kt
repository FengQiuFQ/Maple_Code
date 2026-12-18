package io.github.mangi.eta.ui.screens.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleFailureKind
import io.github.mangi.eta.data.account.MapleHumanVerification
import io.github.mangi.eta.data.account.MapleHumanVerificationRequest
import io.github.mangi.eta.data.account.MapleHumanVerificationResult
import io.github.mangi.eta.data.account.MapleHumanVerificationScope
import io.github.mangi.eta.data.account.MapleHumanVerificationTokens
import io.github.mangi.eta.data.account.MapleOAuthRequest
import io.github.mangi.eta.data.account.MapleRegisterRequest
import io.github.mangi.eta.data.account.MapleRegistrationIssue
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleServiceStatus
import io.github.mangi.eta.data.account.MapleSignInResult
import io.github.mangi.eta.data.account.isMapleEmailVerificationCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

internal enum class MapleAuthTab { SignIn, Register }

internal sealed interface MapleHumanVerificationFailure {
    data object Expired : MapleHumanVerificationFailure
    data object Rejected : MapleHumanVerificationFailure
    data object Unsupported : MapleHumanVerificationFailure
    data class Loading(val message: String) : MapleHumanVerificationFailure
}

/** 服务端公开配置的读取结果：决定登录、注册表单是否可用。 */
internal sealed interface MapleStatusLoad {
    data object Loading : MapleStatusLoad

    data class Failed(val message: String) : MapleStatusLoad

    data class Ready(val status: MapleServiceStatus) : MapleStatusLoad
}

/** 第三方登录的进度：取 state → 网页授权 → 回调换会话（可能要两步验证）→ 完成或失败。 */
internal sealed interface MapleOAuthPhase {
    data object Starting : MapleOAuthPhase

    data class Authorizing(val request: MapleOAuthRequest) : MapleOAuthPhase

    /** 授权码已交给服务端；需要两步验证时停在这里，等弹窗完成。 */
    data object Completing : MapleOAuthPhase

    data object Done : MapleOAuthPhase

    data object Cancelled : MapleOAuthPhase

    data class Failed(val message: String) : MapleOAuthPhase
}

/**
 * 未登录页的表单状态：服务配置、登录、两步验证、注册与验证码倒计时。
 *
 * - 每个动作进行中时再次触发直接忽略，连点不会重复请求。
 * - 验证中的操作只在本页内存里，离开、修改表单或取消时结束；已发出的账户请求不重放。
 * - 口令只随本次操作传给账户层，不进入可保存状态。
 * - 当前标签、两步验证弹窗与验证码冷却截止时间可保存，旋转屏幕后原样恢复。
 */
@Stable
internal class MapleAuthStore(
    private val scope: CoroutineScope,
    initialTab: MapleAuthTab = MapleAuthTab.SignIn,
    twoFactorPending: Boolean = false,
    codeCooldownUntilMillis: Long = 0L,
    private val clock: () -> Long = System::currentTimeMillis,
    private val readStatus: suspend (Boolean) -> MapleResult<MapleServiceStatus> = {
        MapleAccountRepository.serviceStatus(forceRefresh = it)
    },
    private val signInRequest: suspend (String, String, MapleHumanVerificationTokens?) -> MapleSignInResult =
        { username, password, proof -> MapleAccountRepository.signIn(username, password, proof) },
    private val sendCodeRequest: suspend (String, MapleHumanVerificationTokens?) -> MapleResult<Unit> =
        { email, proof -> MapleAccountRepository.sendVerificationCode(email, proof) },
    private val registerRequest: suspend (MapleRegisterRequest, MapleHumanVerificationTokens?) -> MapleResult<Unit> =
        { request, proof -> MapleAccountRepository.register(request, proof) },
    private val oauthRequest: suspend (String, MapleHumanVerificationTokens?) -> MapleResult<MapleOAuthRequest> =
        { providerId, proof -> MapleAccountRepository.startOAuthSignIn(providerId, proof) },
    private val verifyDeviceRequest: suspend (MapleHumanVerificationScope) -> MapleHumanVerificationTokens? =
        MapleAccountRepository::verifyDevice,
) {
    private val events = MutableSharedFlow<MapleFeedback>(extraBufferCapacity = FEEDBACK_BUFFER)
    val feedback: SharedFlow<MapleFeedback> = events.asSharedFlow()

    var tab by mutableStateOf(initialTab)
        private set
    var status by mutableStateOf<MapleStatusLoad>(MapleStatusLoad.Loading)
        private set

    var signingIn by mutableStateOf(false)
        private set
    var signInError by mutableStateOf<String?>(null)
        private set

    /** 刚注册成功的用户名：回到登录表单时提示一次。 */
    var registeredUsername by mutableStateOf<String?>(null)
        private set

    var twoFactorVisible by mutableStateOf(twoFactorPending)
        private set
    var verifying by mutableStateOf(false)
        private set
    var twoFactorError by mutableStateOf<String?>(null)
        private set

    var sendingCode by mutableStateOf(false)
        private set
    var codeError by mutableStateOf<String?>(null)
        private set
    var codeSentTo by mutableStateOf<String?>(null)
        private set

    /** 验证码重发剩余秒数；0 表示可以发送。 */
    var cooldownSeconds by mutableIntStateOf(0)
        private set
    var cooldownUntilMillis: Long = codeCooldownUntilMillis
        private set

    var registering by mutableStateOf(false)
        private set
    var registerError by mutableStateOf<String?>(null)
        private set

    /** 第三方登录页的进度；只在内存里，页面重建时重新开始一次授权。 */
    var oauth by mutableStateOf<MapleOAuthPhase>(MapleOAuthPhase.Starting)
        private set
    private var startingOAuth by mutableStateOf(false)

    var humanVerification by mutableStateOf<MapleHumanVerificationRequest?>(null)
        private set
    var humanVerificationFailure by mutableStateOf<MapleHumanVerificationFailure?>(null)
        private set
    var retryingHumanVerification by mutableStateOf(false)
        private set
    var humanVerificationInteractionRequired by mutableStateOf(false)
        private set

    val humanVerificationVisible: Boolean get() = humanVerification?.let {
        !it.background || humanVerificationInteractionRequired || humanVerificationFailure != null
    } ?: false

    private var nativeAuthJob: Job? = null
    private var verificationRetryJob: Job? = null
    private var pendingProof: CompletableDeferred<MapleHumanVerificationTokens?>? = null
    private var statusJob: Job? = null
    private var oauthJob: Job? = null
    private var cooldownJob: Job? = null

    val busy: Boolean get() = signingIn || registering || sendingCode || verifying || startingOAuth

    fun selectTab(target: MapleAuthTab) {
        if (target == tab) return
        if (humanVerification != null || nativeAuthJob?.isActive == true) {
            cancelNativeAction()
            tab = target
            return
        }
        if (busy) return
        tab = target
    }

    /** 读取服务配置；[force] 用于失败后的重试，绕过账户层的内存缓存。 */
    fun loadStatus(force: Boolean = false) {
        if (statusJob?.isActive == true) return
        if (!force && status is MapleStatusLoad.Ready) return
        val retry = status is MapleStatusLoad.Failed
        status = MapleStatusLoad.Loading
        statusJob = scope.launch {
            status = when (val result = readStatus(force)) {
                is MapleResult.Success -> MapleStatusLoad.Ready(result.value)
                is MapleResult.Failure -> {
                    if (retry) emit(MapleFeedback.Reject)
                    MapleStatusLoad.Failed(result.message)
                }
            }
        }
    }

    fun signIn(username: String, password: String) {
        val name = username.trim()
        if (busy || name.isEmpty() || password.isEmpty()) return
        signingIn = true
        signInError = null
        registeredUsername = null
        nativeAuthJob = scope.launch {
            try {
                val proof = when (val result = awaitHumanVerification(MapleHumanVerificationScope.Login)) {
                    is MapleResult.Success -> result.value
                    is MapleResult.Failure -> {
                        signInError = result.message
                        emit(MapleFeedback.Reject)
                        return@launch
                    }
                }
                when (val result = signInRequest(name, password, proof)) {
                    MapleSignInResult.Success -> emit(MapleFeedback.Confirm)
                    MapleSignInResult.TwoFactorRequired -> {
                        twoFactorError = null
                        twoFactorVisible = true
                    }
                    is MapleSignInResult.Failure -> {
                        signInError = result.message
                        emit(MapleFeedback.Reject)
                    }
                }
            } finally {
                signingIn = false
            }
        }
    }

    /**
     * 提交两步验证码。验证码错误时账户层保留本次验证，弹窗留在原处展示服务端原因；
     * 验证流程本身失效（会话被拒，或本次验证已过期 / 应用重启后已不存在）时关闭弹窗，
     * 把原因放回登录表单，用户重新登录即可。
     *
     * 账户层对会话被拒与“验证已结束”都返回 Unauthorized，据此关闭弹窗。
     */
    fun submitTwoFactor(code: String) {
        val trimmed = code.trim()
        if (verifying || trimmed.isEmpty()) return
        verifying = true
        twoFactorError = null
        scope.launch {
            try {
                when (val result = MapleAccountRepository.submitTwoFactorCode(trimmed)) {
                    MapleSignInResult.Success -> {
                        twoFactorVisible = false
                        if (oauth == MapleOAuthPhase.Completing) oauth = MapleOAuthPhase.Done
                        emit(MapleFeedback.Confirm)
                    }
                    MapleSignInResult.TwoFactorRequired -> {
                        twoFactorVisible = true
                    }
                    is MapleSignInResult.Failure -> {
                        if (result.kind == MapleFailureKind.Unauthorized) {
                            twoFactorVisible = false
                            signInError = result.message
                            if (oauth == MapleOAuthPhase.Completing) oauth = MapleOAuthPhase.Failed(result.message)
                        } else {
                            twoFactorError = result.message
                        }
                        emit(MapleFeedback.Reject)
                    }
                }
            } finally {
                verifying = false
            }
        }
    }

    /** 关掉两步验证弹窗；第三方登录停在这一步时，登录随之结束，给出 [cancelledMessage]。 */
    fun dismissTwoFactor(cancelledMessage: String? = null) {
        if (verifying) return
        twoFactorVisible = false
        twoFactorError = null
        if (oauth == MapleOAuthPhase.Completing && cancelledMessage != null) {
            oauth = MapleOAuthPhase.Failed(cancelledMessage)
        }
    }

    /** 第三方登录先完成本次 login 验证，再向服务端申请一次 state。 */
    fun startOAuth(providerId: String) {
        if (busy || oauthJob?.isActive == true) return
        startingOAuth = true
        oauth = MapleOAuthPhase.Starting
        oauthJob = scope.launch {
            try {
                val proof = when (val result = awaitHumanVerification(MapleHumanVerificationScope.Login)) {
                    is MapleResult.Success -> result.value
                    is MapleResult.Failure -> {
                        oauth = MapleOAuthPhase.Failed(result.message)
                        emit(MapleFeedback.Reject)
                        return@launch
                    }
                }
                val result = oauthRequest(providerId, proof)
                currentCoroutineContext().ensureActive()
                oauth = when (result) {
                    is MapleResult.Success -> MapleOAuthPhase.Authorizing(result.value)
                    is MapleResult.Failure -> {
                        emit(MapleFeedback.Reject)
                        MapleOAuthPhase.Failed(result.message)
                    }
                }
            } finally {
                startingOAuth = false
            }
        }
    }

    fun cancelOAuth() {
        cancelNativeAction()
        oauthJob?.cancel()
        if (oauth != MapleOAuthPhase.Done) oauth = MapleOAuthPhase.Cancelled
    }

    /** 网页被拦下的回调地址交给账户层；结果与密码登录一致（成功、两步验证、失败）。 */
    fun completeOAuth(callbackUrl: String) {
        val request = (oauth as? MapleOAuthPhase.Authorizing)?.request ?: return
        oauth = MapleOAuthPhase.Completing
        oauthJob = scope.launch {
            when (val result = MapleAccountRepository.completeOAuthSignIn(request, callbackUrl)) {
                MapleSignInResult.Success -> {
                    oauth = MapleOAuthPhase.Done
                    emit(MapleFeedback.Confirm)
                }
                MapleSignInResult.TwoFactorRequired -> {
                    twoFactorError = null
                    twoFactorVisible = true
                }
                is MapleSignInResult.Failure -> {
                    oauth = MapleOAuthPhase.Failed(result.message)
                    emit(MapleFeedback.Reject)
                }
            }
        }
    }

    /** 网页加载失败、证书错误或被拦下：授权到此结束，原因原样展示。 */
    fun failOAuth(message: String) {
        if (oauth !is MapleOAuthPhase.Authorizing) return
        oauth = MapleOAuthPhase.Failed(message)
        emit(MapleFeedback.Reject)
    }

    fun sendCode(email: String) {
        val address = email.trim()
        if (busy || cooldownSeconds > 0 || address.isEmpty()) return
        sendingCode = true
        codeError = null
        codeSentTo = null
        nativeAuthJob = scope.launch {
            try {
                val proof = when (val result = awaitHumanVerification(MapleHumanVerificationScope.Email)) {
                    is MapleResult.Success -> result.value
                    is MapleResult.Failure -> {
                        codeError = result.message
                        emit(MapleFeedback.Reject)
                        return@launch
                    }
                }
                when (val result = sendCodeRequest(address, proof)) {
                    is MapleResult.Success -> {
                        codeSentTo = address
                        cooldownUntilMillis = clock() + CODE_COOLDOWN_MILLIS
                        resumeCooldown()
                        emit(MapleFeedback.Confirm)
                    }
                    is MapleResult.Failure -> {
                        codeError = result.message
                        emit(MapleFeedback.Reject)
                    }
                }
            } finally {
                sendingCode = false
            }
        }
    }

    /** 按保存的截止时间继续倒计时；进入页面与发送成功后各调用一次。 */
    fun resumeCooldown() {
        cooldownJob?.cancel()
        cooldownJob = scope.launch {
            while (true) {
                val remaining = cooldownUntilMillis - clock()
                if (remaining <= 0L) {
                    cooldownSeconds = 0
                    break
                }
                val seconds = ((remaining + SECOND_MILLIS - 1) / SECOND_MILLIS).toInt()
                cooldownSeconds = seconds
                // 睡到下一个整秒边界，显示的秒数与真实剩余时间对齐。
                delay(remaining - (seconds - 1) * SECOND_MILLIS)
            }
        }
    }

    /**
     * 注册。两次口令不一致时不发请求，直接给出 [mismatchMessage]。
     * 成功后账户层不自动登录：切回登录标签，由 [onRegistered] 带上用户名。
     */
    fun register(
        request: MapleRegisterRequest,
        confirmPassword: String,
        mismatchMessage: String,
        onRegistered: (String) -> Unit,
    ) {
        if (busy) return
        MapleRegistrationIssue.check(request.username, request.password)?.let { issue ->
            registerError = issue.message()
            emit(MapleFeedback.Reject)
            return
        }
        if (confirmPassword.isEmpty()) return
        if (request.password != confirmPassword) {
            registerError = mismatchMessage
            emit(MapleFeedback.Reject)
            return
        }
        if (request.verificationCode.isNotEmpty() && !isMapleEmailVerificationCode(request.verificationCode.trim())) {
            registerError = AppStrings.get(R.string.maple_account_email_code_digits, "请输入 6 位数字验证码。")
            emit(MapleFeedback.Reject)
            return
        }
        registering = true
        registerError = null
        nativeAuthJob = scope.launch {
            try {
                val proof = when (val result = awaitHumanVerification(MapleHumanVerificationScope.Register)) {
                    is MapleResult.Success -> result.value
                    is MapleResult.Failure -> {
                        registerError = result.message
                        emit(MapleFeedback.Reject)
                        return@launch
                    }
                }
                when (val result = registerRequest(request, proof)) {
                    is MapleResult.Success -> {
                        val name = request.username.trim()
                        registeredUsername = name
                        signInError = null
                        codeSentTo = null
                        tab = MapleAuthTab.SignIn
                        onRegistered(name)
                        emit(MapleFeedback.Confirm)
                    }
                    is MapleResult.Failure -> {
                        registerError = result.message
                        emit(MapleFeedback.Reject)
                    }
                }
            } finally {
                registering = false
            }
        }
    }

    /** 每个实际提交动作先读最新配置；凭证只唤醒等待它的这一次操作。 */
    suspend fun verifyCheckIn(): MapleResult<MapleHumanVerificationTokens?> =
        awaitHumanVerification(MapleHumanVerificationScope.CheckIn)

    private suspend fun awaitHumanVerification(
        action: MapleHumanVerificationScope,
    ): MapleResult<MapleHumanVerificationTokens?> {
        val result = readStatus(true)
        currentCoroutineContext().ensureActive()
        val service = when (result) {
            is MapleResult.Success -> result.value.also { status = MapleStatusLoad.Ready(it) }
            is MapleResult.Failure -> return result
        }
        if (service.androidAttestationEnabled) {
            val proof = verifyDeviceRequest(action)
            currentCoroutineContext().ensureActive()
            if (proof != null) return MapleResult.Success(proof)
        }
        if (!service.humanVerificationRequired && !service.turnstileEnabled && !service.capEnabled) {
            return if (service.androidAttestationEnabled) verificationFailed() else MapleResult.Success(null)
        }
        val waiting = CompletableDeferred<MapleHumanVerificationTokens?>()
        pendingProof = waiting
        humanVerificationFailure = null
        humanVerificationInteractionRequired = false
        humanVerification = MapleHumanVerification.createRequest(service, action, clock, background = service.androidAttestationEnabled)
        try {
            return MapleResult.Success(waiting.await())
        } finally {
            if (pendingProof === waiting) {
                pendingProof = null
                humanVerification = null
                humanVerificationFailure = null
                humanVerificationInteractionRequired = false
                verificationRetryJob?.cancel()
                retryingHumanVerification = false
            }
        }
    }

    fun receiveHumanVerification(
        request: MapleHumanVerificationRequest,
        sourceOrigin: String,
        isMainFrame: Boolean,
        message: String,
    ) {
        if (humanVerification != request || humanVerificationFailure != null || retryingHumanVerification) return
        when (val result = MapleHumanVerification.parseMessage(request, sourceOrigin, isMainFrame, message, clock)) {
            is MapleHumanVerificationResult.Verified -> {
                // 先关掉当前回执入口，再唤醒操作；重复或延迟消息没有可消费的请求。
                humanVerification = null
                pendingProof?.complete(result.tokens)
            }
            MapleHumanVerificationResult.InteractionRequired -> humanVerificationInteractionRequired = true
            MapleHumanVerificationResult.Expired -> humanVerificationFailure = MapleHumanVerificationFailure.Expired
            is MapleHumanVerificationResult.Failed -> humanVerificationFailure = MapleHumanVerificationFailure.Rejected
            MapleHumanVerificationResult.Invalid -> Unit
        }
    }

    fun failHumanVerification(
        request: MapleHumanVerificationRequest,
        failure: MapleHumanVerificationFailure,
    ) {
        if (humanVerification == request && !retryingHumanVerification) humanVerificationFailure = failure
    }

    fun retryHumanVerification() {
        val oldRequest = humanVerification ?: return
        val waiting = pendingProof ?: return
        if (retryingHumanVerification || !waiting.isActive) return
        retryingHumanVerification = true
        verificationRetryJob = scope.launch {
            try {
                val result = readStatus(true)
                currentCoroutineContext().ensureActive()
                when (result) {
                    is MapleResult.Failure -> humanVerificationFailure = MapleHumanVerificationFailure.Loading(result.message)
                    is MapleResult.Success -> {
                        if (humanVerification != oldRequest || pendingProof !== waiting) return@launch
                        val service = result.value
                        status = MapleStatusLoad.Ready(service)
                        if (service.androidAttestationEnabled) {
                            val proof = verifyDeviceRequest(oldRequest.scope)
                            currentCoroutineContext().ensureActive()
                            if (humanVerification != oldRequest || pendingProof !== waiting) return@launch
                            if (proof != null) {
                                humanVerification = null
                                waiting.complete(proof)
                                return@launch
                            }
                        }
                        humanVerificationFailure = null
                        humanVerificationInteractionRequired = false
                        if (!service.humanVerificationRequired && !service.turnstileEnabled && !service.capEnabled) {
                            if (service.androidAttestationEnabled) {
                                humanVerificationFailure = MapleHumanVerificationFailure.Rejected
                            } else {
                                humanVerification = null
                                waiting.complete(null)
                            }
                        } else {
                            humanVerification = MapleHumanVerification.createRequest(
                                service, oldRequest.scope, clock, background = service.androidAttestationEnabled,
                            )
                        }
                    }
                }
            } finally {
                retryingHumanVerification = false
            }
        }
    }

    fun onAuthFieldsEdited() {
        registerError = null
        cancelNativeAction()
    }

    /** 修改字段、切换表单、离开页面或切换账户时撤销本页等待中的动作。 */
    fun cancelNativeAction() {
        verificationRetryJob?.cancel()
        pendingProof?.cancel()
        pendingProof = null
        humanVerification = null
        humanVerificationFailure = null
        humanVerificationInteractionRequired = false
        retryingHumanVerification = false
        nativeAuthJob?.cancel()
    }

    private fun emit(event: MapleFeedback) {
        events.tryEmit(event)
    }

    private fun verificationFailed() = MapleResult.Failure(
        MapleFailureKind.Rejected,
        AppStrings.get(R.string.maple_account_native_check_failed, "验证未完成，点击重试重新验证。"),
    )

    companion object {
        private const val FEEDBACK_BUFFER = 4
        private const val CODE_COOLDOWN_MILLIS = 60_000L
        private const val SECOND_MILLIS = 1_000L

        fun saver(scope: CoroutineScope): Saver<MapleAuthStore, Any> = listSaver<MapleAuthStore, Any>(
            save = { store -> listOf(store.tab.ordinal, store.twoFactorVisible, store.cooldownUntilMillis) },
            restore = { saved ->
                MapleAuthStore(
                    scope = scope,
                    initialTab = MapleAuthTab.entries.getOrElse(saved[0] as Int) { MapleAuthTab.SignIn },
                    twoFactorPending = saved[1] as Boolean,
                    codeCooldownUntilMillis = saved[2] as Long,
                )
            },
        )
    }
}

@Composable
internal fun rememberMapleAuthStore(): MapleAuthStore {
    val scope = rememberCoroutineScope()
    val saver = remember(scope) { MapleAuthStore.saver(scope) }
    return rememberSaveable(saver = saver) { MapleAuthStore(scope) }
}
