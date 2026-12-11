package io.github.mangi.eta.data.account

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.share.MapleAppHttpResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 发钥验证的浏览器进度；不包含会话、验证 proof 或推理密钥。 */
sealed interface MapleTokenBrowserState {
    data object Idle : MapleTokenBrowserState
    data object Starting : MapleTokenBrowserState
    data class AwaitingApproval(
        val verificationUrl: String,
        val expiresAtMillis: Long,
        val intervalSeconds: Long,
    ) : MapleTokenBrowserState {
        override fun toString(): String = "AwaitingApproval(redacted)"
    }
    data object Completing : MapleTokenBrowserState
}

/** 回调在账户锁内再次核对轮次，迟到回执不会覆盖新一轮验证。 */
internal class MapleTokenProofAttempt(
    val identity: MapleSessionIdentity,
    val challenge: MapleTokenChallenge,
    val isCurrent: () -> Boolean,
) {
    override fun toString(): String = "MapleTokenProofAttempt(redacted)"
}

/** 复用原应用会话的单次浏览器验证；等待期间不持有账户锁。 */
internal class MapleTokenProofFlow(
    private val scope: CoroutineScope,
    private val accountUrl: HttpUrl,
    private val request: suspend (MapleSessionIdentity, String, String) -> MapleAppHttpResponse,
    private val update: suspend (MapleTokenProofAttempt, MapleTokenBrowserState, String?) -> Unit,
    private val complete: suspend (MapleTokenProofAttempt, String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private var generation = 0L
    private var job: Job? = null
    private var attempt: MapleTokenProofAttempt? = null
    private var state: MapleTokenBrowserState = MapleTokenBrowserState.Idle
    private var browserOpenedGeneration: Long? = null

    fun start(identity: MapleSessionIdentity, challenge: MapleTokenChallenge) {
        synchronized(this) {
            if (job?.isActive == true && state != MapleTokenBrowserState.Idle &&
                attempt?.identity == identity && attempt?.challenge === challenge
            ) return
            val current = ++generation
            job?.cancel()
            val pending = MapleTokenProofAttempt(identity, challenge) { synchronized(this) { generation == current } }
            attempt = pending
            state = MapleTokenBrowserState.Starting
            job = scope.launch(start = CoroutineStart.LAZY) { authorize(pending) }.also { it.start() }
        }
    }

    fun takeBrowserUrl(identity: MapleSessionIdentity?): String? = synchronized(this) {
        if (attempt?.identity != identity || browserOpenedGeneration == generation) return null
        val waiting = state as? MapleTokenBrowserState.AwaitingApproval ?: return null
        browserOpenedGeneration = generation
        waiting.verificationUrl
    }

    fun cancel() {
        synchronized(this) {
            generation++
            job?.cancel()
            job = null
            attempt = null
            state = MapleTokenBrowserState.Idle
        }
    }

    private suspend fun authorize(pending: MapleTokenProofAttempt) {
        var requestId: String? = null
        var claimed = false
        try {
            if (pending.challenge.methods.none { it in FACTORS } || pending.challenge.operation.text("scope") != TOKEN_SCOPE) {
                throw invalid()
            }
            publish(pending, MapleTokenBrowserState.Starting)
            currentCoroutineContext().ensureActive()
            if (!pending.isCurrent()) return
            val start = request(pending.identity, START, buildJsonObject { put("operation", pending.challenge.operation) }.toString())
            val grant = grant(successData(start))
            requestId = grant.requestId
            currentCoroutineContext().ensureActive()
            if (!pending.isCurrent()) return
            var interval = grant.intervalSeconds
            fun awaiting() = MapleTokenBrowserState.AwaitingApproval(grant.verificationUrl, grant.expiresAtMillis, interval)
            publish(pending, awaiting())
            val body = buildJsonObject { put("request_id", grant.requestId) }.toString()
            while (true) {
                val remaining = grant.expiresAtMillis - clock()
                if (remaining <= 0L) throw expired()
                pause(minOf(interval * MILLIS_PER_SECOND, remaining))
                currentCoroutineContext().ensureActive()
                if (!pending.isCurrent()) return
                if (clock() >= grant.expiresAtMillis) throw expired()
                // 不重试丢失的成功回执；领取 proof 是一次性提交。
                val response = request(pending.identity, POLL, body)
                val root = root(response)
                val data = root["data"] as? JsonObject ?: throw rejected(root, response.status)
                if (MapleAccountWire.succeeded(root)) {
                    val proof = data.text("proof_token").orEmpty()
                    val expires = data.number("expires_at") ?: 0L
                    if (!data.text("error").isNullOrEmpty() || data.text("scope") != TOKEN_SCOPE || data.text("method") !in pending.challenge.methods ||
                        data.text("method") !in FACTORS || proof.isBlank() || proof.length > MAX_PROOF_LENGTH ||
                        proof.any { it.code !in 0x21..0x7e } || expires <= clock() / MILLIS_PER_SECOND ||
                        expires > grant.expiresAtMillis / MILLIS_PER_SECOND
                    ) throw invalid()
                    claimed = true
                    currentCoroutineContext().ensureActive()
                    if (!pending.isCurrent()) return
                    publish(pending, MapleTokenBrowserState.Completing)
                    complete(pending, proof)
                    return
                }
                when (data.text("error")) {
                    "authorization_pending" -> {
                        interval = maxOf(interval, data.number("interval") ?: interval).coerceAtMost(MAX_EXPIRY_SECONDS)
                    }
                    "slow_down" -> {
                        interval = maxOf(interval + INTERVAL_STEP_SECONDS, data.number("interval") ?: 0L)
                            .coerceAtMost(MAX_EXPIRY_SECONDS)
                    }
                    "access_denied" -> throw MapleApiException(MapleFailureKind.Rejected, MapleProofMessages.denied())
                    "expired_token" -> throw expired()
                    "cancelled" -> throw MapleApiException(MapleFailureKind.Rejected, MapleProofMessages.cancelled())
                    else -> throw rejected(root, response.status)
                }
                publish(pending, awaiting())
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: MapleApiException) {
            publish(pending, MapleTokenBrowserState.Idle, failure.message)
        } catch (_: Exception) {
            publish(pending, MapleTokenBrowserState.Idle, MapleAccountMessages.requestFailed())
        } finally {
            if (requestId != null && !claimed) {
                // 使用捕获的身份；切换账户后账户层会在发请求前拒绝，不会借用新会话取消旧申请。
                withContext(NonCancellable) {
                    withTimeoutOrNull(CANCEL_TIMEOUT_MILLIS) {
                        try {
                            request(pending.identity, CANCEL, buildJsonObject { put("request_id", requestId) }.toString())
                        } catch (_: Exception) {
                            // 服务端仍按原申请的过期时间清理；不覆盖本次验证的真实结果。
                        }
                    }
                }
            }
        }
    }

    private suspend fun publish(pending: MapleTokenProofAttempt, value: MapleTokenBrowserState, error: String? = null) {
        synchronized(this) {
            if (!pending.isCurrent()) return
            state = value
        }
        update(pending, value, error)
    }

    private fun grant(data: JsonObject): Grant {
        val id = data.text("request_id").orEmpty()
        val url = data.text("verification_uri")?.toHttpUrlOrNull()
        val expires = data.number("expires_at") ?: 0L
        val now = clock() / MILLIS_PER_SECOND
        val interval = data.number("interval") ?: 0L
        if (!REQUEST_ID.matches(id) || data.text("poll_uri") != POLL || url == null ||
            accountUrl.scheme != "https" || url.scheme != accountUrl.scheme ||
            url.host != accountUrl.host || url.port != accountUrl.port ||
            url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null ||
            url.encodedPath != "/app-token-proof" || url.queryParameterNames != setOf("request_id") ||
            url.queryParameterValues("request_id") != listOf(id) ||
            expires <= now || expires - now > MAX_EXPIRY_SECONDS ||
            interval !in MIN_INTERVAL_SECONDS..MAX_EXPIRY_SECONDS
        ) throw invalid()
        return Grant(id, url.toString(), expires * MILLIS_PER_SECOND, interval)
    }

    private fun root(response: MapleAppHttpResponse): JsonObject {
        val parsed = MapleAccountWire.root(response.body)
        if (response.status !in 200..299) throw rejected(parsed, response.status)
        return parsed ?: throw invalid()
    }

    private fun successData(response: MapleAppHttpResponse): JsonObject {
        val root = root(response)
        if (!MapleAccountWire.succeeded(root)) throw rejected(root, response.status)
        return root["data"] as? JsonObject ?: throw invalid()
    }

    private fun rejected(root: JsonObject?, status: Int) = MapleApiException(
        when {
            status == 401 -> MapleFailureKind.Unauthorized
            status in 200..499 -> MapleFailureKind.Rejected
            else -> MapleFailureKind.Server
        },
        MapleAccountWire.message(root) ?: if (status in 200..299) MapleAccountMessages.requestFailed() else MapleAccountMessages.http(status),
        status,
    )

    private fun invalid() = MapleApiException(MapleFailureKind.Server, MapleProofMessages.invalid())
    private fun expired() = MapleApiException(MapleFailureKind.Rejected, MapleProofMessages.expired())

    private class Grant(val requestId: String, val verificationUrl: String, val expiresAtMillis: Long, val intervalSeconds: Long) {
        override fun toString(): String = "Grant(redacted)"
    }

    private companion object {
        const val START = "/api/app/token/proof/start"
        const val POLL = "/api/app/token/proof/poll"
        const val CANCEL = "/api/app/token/proof/cancel"
        const val TOKEN_SCOPE = "token.create"
        const val MILLIS_PER_SECOND = 1_000L
        const val MIN_INTERVAL_SECONDS = 5L
        const val MAX_EXPIRY_SECONDS = 600L
        const val INTERVAL_STEP_SECONDS = 5L
        const val CANCEL_TIMEOUT_MILLIS = 5_000L
        const val MAX_PROOF_LENGTH = 16_384
        val FACTORS = setOf("password", "2fa", "passkey")
        val REQUEST_ID = Regex("[A-Za-z0-9_-]{43}")
        fun JsonObject.text(name: String): String? = (get(name) as? JsonPrimitive)?.contentOrNull
        fun JsonObject.number(name: String): Long? = (get(name) as? JsonPrimitive)?.longOrNull
    }
}

private object MapleProofMessages {
    fun denied() = AppStrings.get(R.string.maple_account_proof_denied, "本次模型接入验证已被拒绝，请重新发起验证")
    fun expired() = AppStrings.get(R.string.maple_account_proof_expired, "本次模型接入验证已过期，请重新发起验证")
    fun cancelled() = AppStrings.get(R.string.maple_account_proof_cancelled, "本次模型接入验证已取消，可重新发起验证")
    fun invalid() = AppStrings.get(R.string.maple_account_proof_invalid, "%s 返回的模型接入验证信息不完整", MapleBrand.SERVICE_NAME)
}
