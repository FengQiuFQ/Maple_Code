package io.github.mangi.eta.data.account

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.share.MapleAppHttpResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 浏览器登录的公开进度；设备密钥和登录凭据始终留在账户层。 */
sealed interface MapleDeviceLoginState {
    data object Idle : MapleDeviceLoginState
    data object Starting : MapleDeviceLoginState
    data class AwaitingApproval(
        val userCode: String,
        val verificationUrl: String,
        val expiresAtMillis: Long,
        val intervalSeconds: Long,
    ) : MapleDeviceLoginState
    data class Failed(val message: String) : MapleDeviceLoginState
}

/** 浏览器登录方式提示；会话仍由同一设备授权流程签发。 */
enum class MapleDeviceLoginProvider(val id: String) {
    GitHub("github"),
}

/**
 * 浏览器负责账户登录和验证，本控制器只申请设备授权并领取应用自己的会话。
 * 每轮使用独立 Cookie 存储，取消后晚到的响应不会进入下一轮或当前账户。
 */
internal class MapleDeviceAuthController(
    private val scope: CoroutineScope,
    private val complete: suspend (MapleCredentials, List<String>) -> MapleSignInResult,
    private val apiFactory: () -> MapleAccountApi = { MapleAccountApi() },
    private val clock: () -> Long = System::currentTimeMillis,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private val mutableState = MutableStateFlow<MapleDeviceLoginState>(MapleDeviceLoginState.Idle)
    val state: StateFlow<MapleDeviceLoginState> = mutableState.asStateFlow()
    private var generation = 0L
    private var job: Job? = null
    private var provider: MapleDeviceLoginProvider? = null
    private var browserOpenedGeneration: Long? = null

    fun start(deviceName: String, provider: MapleDeviceLoginProvider? = null) {
        synchronized(this) {
            if (job?.isActive == true && this.provider == provider) return
            val attempt = ++generation
            job?.cancel()
            this.provider = provider
            mutableState.value = MapleDeviceLoginState.Starting
            job = scope.launch(start = CoroutineStart.LAZY) { authorize(attempt, deviceName, provider) }.also { it.start() }
        }
    }

    /** 每轮只自动打开一次，避免页面重建或内容交叉淡入时重复打开浏览器。 */
    fun takeBrowserUrl(): String? = synchronized(this) {
        val waiting = mutableState.value as? MapleDeviceLoginState.AwaitingApproval ?: return null
        if (browserOpenedGeneration == generation) return null
        browserOpenedGeneration = generation
        waiting.verificationUrl
    }

    fun cancel() {
        synchronized(this) {
            generation++
            job?.cancel()
            job = null
            mutableState.value = MapleDeviceLoginState.Idle
        }
    }

    private suspend fun authorize(attempt: Long, deviceName: String, provider: MapleDeviceLoginProvider?) {
        val api = apiFactory()
        try {
            val response = api.appRequest(
                credentials = null,
                method = "POST",
                path = "/api/app/device/code",
                jsonBody = buildJsonObject {
                    put("client", "maple_code")
                    put("device_name", boundedDeviceName(deviceName))
                }.toString(),
            )
            val grant = deviceGrant(successData(response), api.accountUrl, provider)
            var interval = grant.intervalSeconds
            fun awaiting() = MapleDeviceLoginState.AwaitingApproval(
                grant.userCode, grant.verificationUrl, grant.expiresAtMillis, interval,
            )
            publish(attempt, awaiting())
            while (true) {
                val remaining = grant.expiresAtMillis - clock()
                if (remaining <= 0L) throw expired()
                pause(minOf(interval * MILLIS_PER_SECOND, remaining))
                currentCoroutineContext().ensureActive()
                if (clock() >= grant.expiresAtMillis) throw expired()
                val token = api.appRequest(
                    credentials = null,
                    method = "POST",
                    path = "/api/app/device/token",
                    jsonBody = buildJsonObject { put("device_code", grant.deviceCode) }.toString(),
                )
                val root = responseRoot(token)
                val data = root["data"] as? JsonObject ?: throw rejected(root)
                when (data.text("error")) {
                    "authorization_pending", "pending" -> {
                        interval = maxOf(interval, data.number("interval") ?: interval).coerceAtMost(MAX_EXPIRY_SECONDS)
                        publish(attempt, awaiting())
                    }
                    "slow_down" -> {
                        interval = maxOf(interval + INTERVAL_STEP_SECONDS, data.number("interval") ?: 0L)
                        // 超过有效期的间隔只需等待到过期，避免不可信数字乘法溢出。
                        interval = interval.coerceAtMost(MAX_EXPIRY_SECONDS)
                        publish(attempt, awaiting())
                    }
                    "expired_token" -> throw expired()
                    "access_denied" -> throw MapleApiException(MapleFailureKind.Rejected, MapleDeviceMessages.denied())
                    null, "" -> {
                        if (!MapleAccountWire.succeeded(root)) throw rejected(root)
                        val outcome = MapleAccountWire.loginOutcome(data) as? MapleLoginOutcome.Signed
                            ?: throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.noSession())
                        val refreshUrl = requireNotNull(api.accountUrl.resolve("/api/user/auth/refresh"))
                        val hasRefresh = api.cookieJar.loadForRequest(refreshUrl).any {
                            it.name == "new_api_refresh" && it.value.isNotBlank()
                        }
                        if (outcome.credentials.accessToken.isBlank() || outcome.credentials.sessionId.isBlank() || !hasRefresh) {
                            throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.noSession())
                        }
                        currentCoroutineContext().ensureActive()
                        if (!isCurrent(attempt)) return
                        when (val result = complete(outcome.credentials, api.cookieJar.snapshot())) {
                            MapleSignInResult.Success -> publish(attempt, MapleDeviceLoginState.Idle)
                            is MapleSignInResult.Failure -> publish(attempt, MapleDeviceLoginState.Failed(result.message))
                            MapleSignInResult.TwoFactorRequired -> throw MapleApiException(
                                MapleFailureKind.Server, MapleAccountMessages.noSession(),
                            )
                        }
                        return
                    }
                    else -> throw rejected(root)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: MapleApiException) {
            publish(attempt, MapleDeviceLoginState.Failed(failure.message))
        } catch (_: Exception) {
            publish(attempt, MapleDeviceLoginState.Failed(MapleAccountMessages.requestFailed()))
        } finally {
            api.cookieJar.clear()
        }
    }

    private fun deviceGrant(data: JsonObject, accountUrl: HttpUrl, provider: MapleDeviceLoginProvider?): DeviceGrant {
        val code = data.text("device_code").orEmpty()
        val userCode = data.text("user_code").orEmpty()
        val verification = data.text("verification_uri")?.toHttpUrlOrNull()
        val expires = data.number("expires_in") ?: 0L
        val interval = data.number("interval") ?: 0L
        if (!DEVICE_CODE.matches(code) || !USER_CODE.matches(userCode) ||
            verification == null || verification.scheme != accountUrl.scheme ||
            verification.host != accountUrl.host || verification.port != accountUrl.port ||
            verification.username.isNotEmpty() || verification.password.isNotEmpty() ||
            verification.encodedPath != "/device" || verification.query != null || verification.fragment != null ||
            expires !in 1L..MAX_EXPIRY_SECONDS || interval !in MIN_INTERVAL_SECONDS..MAX_EXPIRY_SECONDS
        ) {
            throw MapleApiException(MapleFailureKind.Server, MapleDeviceMessages.invalid())
        }
        // 地址从已校验的本站入口与用户码组装，不执行响应里任意的跳转地址。
        val url = verification.newBuilder().addQueryParameter("code", userCode).apply {
            provider?.let { addQueryParameter("provider", it.id) }
        }.build().toString()
        return DeviceGrant(code, userCode, url, clock() + expires * MILLIS_PER_SECOND, interval)
    }

    private fun responseRoot(response: MapleAppHttpResponse): JsonObject {
        val root = MapleAccountWire.root(response.body)
        if (response.status !in 200..299) {
            throw MapleApiException(
                if (response.status in 400..499) MapleFailureKind.Rejected else MapleFailureKind.Server,
                MapleAccountWire.message(root) ?: MapleAccountMessages.http(response.status),
                response.status,
            )
        }
        return root ?: throw MapleApiException(
            MapleFailureKind.Server, MapleAccountMessages.invalidResponse(response.status), response.status,
        )
    }

    private fun successData(response: MapleAppHttpResponse): JsonObject {
        val root = responseRoot(response)
        if (!MapleAccountWire.succeeded(root)) throw rejected(root)
        return root["data"] as? JsonObject
            ?: throw MapleApiException(MapleFailureKind.Server, MapleDeviceMessages.invalid())
    }

    private fun rejected(root: JsonObject) = MapleApiException(
        MapleFailureKind.Rejected, MapleAccountWire.message(root) ?: MapleAccountMessages.requestFailed(),
    )

    private fun expired() = MapleApiException(MapleFailureKind.Rejected, MapleDeviceMessages.expired())

    private fun isCurrent(attempt: Long): Boolean = synchronized(this) { attempt == generation }

    private fun publish(attempt: Long, state: MapleDeviceLoginState) {
        synchronized(this) { if (attempt == generation) mutableState.value = state }
    }

    private class DeviceGrant(
        val deviceCode: String,
        val userCode: String,
        val verificationUrl: String,
        val expiresAtMillis: Long,
        val intervalSeconds: Long,
    ) {
        override fun toString(): String = "DeviceGrant(redacted)"
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1_000L
        const val MIN_INTERVAL_SECONDS = 5L
        const val INTERVAL_STEP_SECONDS = 5L
        const val MAX_EXPIRY_SECONDS = 600L
        val DEVICE_CODE = Regex("[A-Za-z0-9_-]{43}")
        val USER_CODE = Regex("[ABCDEFGHJKLMNPQRSTUVWXYZ23456789]{4}-[ABCDEFGHJKLMNPQRSTUVWXYZ23456789]{4}")

        fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
        fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.longOrNull

        fun boundedDeviceName(raw: String): String {
            val clean = raw.replace('\r', ' ').replace('\n', ' ').replace('\u0000', ' ').trim()
                .ifEmpty { MapleBrand.APP_NAME }
            var end = 0
            var bytes = 0
            while (end < clean.length) {
                val next = clean.offsetByCodePoints(end, 1)
                val size = clean.substring(end, next).toByteArray(Charsets.UTF_8).size
                if (bytes + size > 128) break
                bytes += size
                end = next
            }
            return clean.substring(0, end)
        }
    }
}

private object MapleDeviceMessages {
    fun denied() = AppStrings.get(R.string.maple_account_device_denied, "本次浏览器登录已被拒绝，可重新发起登录")
    fun expired() = AppStrings.get(R.string.maple_account_device_expired, "本次登录已过期，请重新发起浏览器登录")
    fun invalid() = AppStrings.get(R.string.maple_account_device_invalid, "%s 返回的设备登录信息不完整", MapleBrand.SERVICE_NAME)
}
