package io.github.mangi.eta.data.account

import io.github.mangi.eta.agent.model.provider.AgentHttpClient
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.share.MapleAppHttpResponse
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * Maple_AI 账户接口客户端。
 *
 * 不持有会话：每次调用显式传入 [MapleCredentials]，续期与失效由账户层统一处理。
 * 请求头约定：Authorization 为 Bearer 访问令牌，New-Api-User 为用户 ID，X-Auth-Session 为会话 ID；
 * 只用 Cookie 维持会话的服务端由 [cookieJar] 自动携带。所有失败都转成 [MapleApiException]。
 */
internal class MapleAccountApi(
    private val baseUrl: HttpUrl = MapleBrand.ACCOUNT_BASE_URL.toHttpUrl(),
    val cookieJar: MapleCookieJar = MapleCookieJar(),
    /** 为 null 时复用应用共享的连接池；构建推迟到首次请求，应用启动时不在主线程初始化 TLS。 */
    private val baseClient: OkHttpClient? = null,
    /** 幂等读取失败后再试一次之前的等待；测试可以调短。 */
    private val readRetryDelayMillis: Long = READ_RETRY_DELAY_MILLIS,
) {
    // 账户请求不跟随重定向：凭据与 Cookie 只能留在账户站点；创建密钥等请求也不能因连接重试被重复提交。
    private val client: OkHttpClient by lazy {
        (baseClient ?: AgentHttpClient.client).newBuilder()
            .cookieJar(cookieJar)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    private val origin: String = requireNotNull(baseUrl.resolve("/")).toString().removeSuffix("/")

    /** Cookie 归属的站点地址，恢复会话时用于解析保存的 Cookie。 */
    val accountUrl: HttpUrl get() = baseUrl

    suspend fun attestationChallenge(scope: MapleHumanVerificationScope, nonce: String): JsonObject = request(
        POST, "api/app/attestation/challenge", authorize = false,
        body = buildJsonObject {
            put("version", 1)
            put("scope", scope.wireValue)
            put("client_nonce", nonce)
        },
    ).dataObject()

    suspend fun verifyAttestation(body: JsonObject): JsonObject =
        request(POST, "api/app/attestation/verify", body = body, authorize = false).dataObject()

    /** 固定账户站点内的应用协议入口，保留 409 正文供同步合并或验证流程处理。 */
    suspend fun appRequest(
        credentials: MapleCredentials?,
        method: String,
        path: String,
        jsonBody: String?,
        headers: Map<String, String> = emptyMap(),
    ): MapleAppHttpResponse {
        val appPath = path.startsWith("/api/app/")
        require(appPath || path in setOf("/api/token/prepare-create", "/api/verify", "/api/verify/methods?scope=token.create"))
        val url = requireNotNull(baseUrl.resolve(path))
        require(url.scheme == baseUrl.scheme && url.host == baseUrl.host && url.port == baseUrl.port)
        require(if (appPath) url.encodedPath.startsWith("/api/app/") else url.encodedPath in setOf("/api/token/prepare-create", "/api/verify", "/api/verify/methods"))
        require(method in setOf(GET, POST, "PUT", "DELETE"))
        require(headers.keys.all { it == "X-Security-Proof" })
        val builder = requestBuilder(url, credentials, authorize = true)
        headers.forEach { (name, value) -> builder.header(name, value) }
        if (method == GET) builder.get()
        else builder.method(method, (jsonBody ?: EMPTY_BODY.toString()).toRequestBody(JSON_MEDIA_TYPE))
        val maxBytes = if (url.encodedPath == "/api/app/sync" || url.encodedPath.startsWith("/api/app/sync/")) MAX_SYNC_RESPONSE_BYTES else MAX_RESPONSE_BYTES
        val response = executeRaw(builder.build(), maxBytes)
        if (response.status == HTTP_UNAUTHORIZED) interpret(response.status, response.body)
        return response
    }

    suspend fun status(): MapleServiceStatus =
        MapleAccountWire.status(request(GET, "api/status", retryable = true).dataObject())

    /** 服务端未开启加密登录（或不支持该接口）时返回 null。 */
    suspend fun loginKey(): MapleLoginKey? = try {
        MapleAccountWire.loginKey(request(GET, "api/user/login/encryption-key", retryable = true).dataObject())
    } catch (failure: MapleApiException) {
        if (failure.httpStatus == HTTP_NOT_FOUND) null else throw failure
    }

    suspend fun login(
        username: String,
        password: String,
        encryptPassword: Boolean,
        humanVerification: MapleHumanVerificationTokens? = null,
    ): MapleLoginOutcome {
        val key = if (encryptPassword) loginKey() else null
        val sealed = key?.let { sealPassword(password, it) }
        val body = buildJsonObject {
            put("username", username)
            if (key != null && sealed != null) {
                put("encryption_key_id", key.keyId)
                put("password_encrypted", sealed)
            } else {
                put("password", password)
            }
        }
        return outcome(request(POST, "api/user/login", body = body, humanVerification = humanVerification), fallback = null)
    }

    /** 新式流程提交到 login/verify 并带 flow_token；旧式流程提交到 login/2fa，靠 Cookie 中的待验证会话。 */
    suspend fun verifyTwoFactor(challenge: MapleTwoFactorChallenge, code: String): MapleLoginOutcome {
        val path = if (challenge.legacy) "api/user/login/2fa" else "api/user/login/verify"
        val body = buildJsonObject {
            put("flow_token", challenge.flowToken)
            put("method", "2fa")
            put("code", code)
        }
        return outcome(request(POST, path, body = body), fallback = null)
    }

    /** 续期只带会话 ID 与 Cookie，不带已失效的访问令牌。 */
    suspend fun refreshSession(stale: MapleCredentials): MapleLoginOutcome =
        outcome(
            request(POST, "api/user/auth/refresh", body = EMPTY_BODY, credentials = stale, authorize = false),
            fallback = stale,
        )

    suspend fun logout(credentials: MapleCredentials) {
        try {
            request(POST, "api/user/auth/logout", body = EMPTY_BODY, credentials = credentials)
        } catch (failure: MapleApiException) {
            // 没有会话接口的服务端只提供旧式退出。
            if (failure.httpStatus != HTTP_NOT_FOUND && failure.httpStatus != HTTP_METHOD_NOT_ALLOWED) throw failure
            request(GET, "api/user/logout", credentials = credentials)
        }
    }

    suspend fun self(credentials: MapleCredentials): MapleAccountUser =
        MapleAccountWire.user(request(GET, "api/user/self", credentials = credentials, retryable = true).dataObject())

    suspend fun groups(credentials: MapleCredentials): List<MapleAccountGroup> =
        MapleAccountWire.groups(request(GET, "api/user/self/groups", credentials = credentials, retryable = true).data())

    suspend fun userModels(credentials: MapleCredentials, group: String): List<String> =
        MapleAccountWire.modelNames(
            request(GET, "api/user/models", query = mapOf("group" to group), credentials = credentials, retryable = true).data(),
        )

    suspend fun appModels(credentials: MapleCredentials, group: String): List<Model> =
        MapleModelCatalog.fromAppData(
            request(GET, "api/app/models", query = mapOf("group" to group), credentials = credentials, retryable = true).data(),
        )

    suspend fun searchTokens(credentials: MapleCredentials, keyword: String): List<MapleRemoteToken> =
        MapleAccountWire.tokens(
            request(
                GET,
                "api/token/search",
                query = mapOf("keyword" to keyword, "p" to "1", "page_size" to TOKEN_PAGE_SIZE.toString()),
                credentials = credentials,
                retryable = true,
            ).data(),
        )

    /** 创建不限额、永不过期、不限模型与 IP 的推理密钥；服务端回传记录时直接返回，否则为 null。 */
    suspend fun createToken(credentials: MapleCredentials, name: String, group: String): MapleRemoteToken? {
        val body = buildJsonObject {
            put("name", name)
            put("group", group)
            put("expired_time", -1)
            put("unlimited_quota", true)
            put("remain_quota", 0)
            put("model_limits_enabled", false)
            put("model_limits", "")
            put("allow_ips", "")
        }
        return MapleAccountWire.token(request(POST, "api/token/", body = body, credentials = credentials).data())
    }

    suspend fun revealTokenKey(credentials: MapleCredentials, tokenId: Long): String =
        MapleAccountWire.revealedKey(
            request(POST, "api/token/$tokenId/key", body = EMPTY_BODY, credentials = credentials).data(),
        )

    suspend fun redeem(credentials: MapleCredentials, code: String): Long =
        MapleAccountWire.redeemedQuota(
            request(POST, "api/user/topup", body = buildJsonObject { put("key", code) }, credentials = credentials).data(),
        )

    /** type=0 表示全部类型（充值、消费、管理、系统、错误）。 */
    suspend fun usageLogs(credentials: MapleCredentials, page: Int, pageSize: Int): MapleUsagePage =
        MapleAccountWire.usagePage(
            request(
                GET,
                "api/log/self",
                query = mapOf("p" to page.toString(), "page_size" to pageSize.toString(), "type" to "0"),
                credentials = credentials,
                retryable = true,
            ).data(),
            page,
            pageSize,
        )

    /** [month] 形如 2026-12。 */
    suspend fun checkInStatus(credentials: MapleCredentials, month: String): MapleCheckInStatus =
        MapleAccountWire.checkInStatus(
            request(GET, "api/user/checkin", query = mapOf("month" to month), credentials = credentials, retryable = true).data(),
        )

    suspend fun checkIn(credentials: MapleCredentials, humanVerification: MapleHumanVerificationTokens? = null): Long =
        MapleAccountWire.checkInReward(
            request(POST, "api/user/checkin", body = EMPTY_BODY, credentials = credentials, humanVerification = humanVerification).data(),
        )

    suspend fun sendVerificationCode(email: String, humanVerification: MapleHumanVerificationTokens? = null) {
        request(GET, "api/verification", query = mapOf("email" to email), humanVerification = humanVerification)
    }

    suspend fun register(registration: MapleRegisterRequest, humanVerification: MapleHumanVerificationTokens? = null) {
        val body = buildJsonObject {
            put("username", registration.username)
            put("password", registration.password)
            put("email", registration.email)
            put("verification_code", registration.verificationCode)
            if (registration.inviteCode.isNotBlank()) put("aff_code", registration.inviteCode)
        }
        request(POST, "api/user/register", body = body, humanVerification = humanVerification)
    }

    /** 第三方登录第一步：取 state。登录意图的 state 不绑定会话，十分钟内有效。 */
    suspend fun oauthState(provider: String, humanVerification: MapleHumanVerificationTokens? = null): Pair<String, Long> {
        val body = buildJsonObject {
            put("provider", provider)
            put("intent", OAUTH_INTENT_LOGIN)
        }
        return MapleAccountWire.oauthFlow(
            request(POST, "api/oauth/state", body = body, humanVerification = humanVerification).dataObject(),
        )
    }

    /**
     * 第三方登录最后一步：把回调里的 code、state（以及提供方给出的 error）交给服务端。
     * 响应与密码登录相同，会话 Cookie 写进同一个 [cookieJar]。
     */
    suspend fun oauthLogin(provider: String, callback: Map<String, String>): MapleLoginOutcome =
        outcome(request(GET, "api/oauth/$provider", query = callback), fallback = null)

    /** 充值配置；[tokensPerUnit] 见 [MapleAccountWire.topUpInfo]。 */
    suspend fun topUpInfo(credentials: MapleCredentials, tokensPerUnit: Double?): MapleTopUpInfo =
        MapleAccountWire.topUpInfo(
            request(GET, "api/user/topup/info", credentials = credentials, retryable = true).dataObject(),
            tokensPerUnit,
        )

    /** 按充值方式所属的支付接口询价，返回服务端给出的应付金额原文。 */
    suspend fun topUpQuote(credentials: MapleCredentials, method: MapleTopUpMethod, amount: Long): String {
        val path = when (method.kind) {
            MapleTopUpKind.Epay -> "api/user/amount"
            MapleTopUpKind.Stripe -> "api/user/stripe/amount"
            MapleTopUpKind.Waffo -> "api/user/waffo/amount"
            MapleTopUpKind.WaffoPancake -> "api/user/waffo-pancake/amount"
        }
        val body = buildJsonObject {
            put("amount", amount)
            if (method.kind == MapleTopUpKind.Epay) put("payment_method", method.type)
        }
        return MapleAccountWire.topUpQuote(request(POST, path, body = body, credentials = credentials, payment = true)["data"])
    }

    /** 下单：直接读取云端订单的扫码与收银台资料，保留旧式表单的兼容解析。 */
    suspend fun createTopUpPayment(credentials: MapleCredentials, method: MapleTopUpMethod, amount: Long): MapleTopUpPayment =
        when (method.kind) {
            MapleTopUpKind.Epay -> {
                val body = buildJsonObject {
                    put("amount", amount)
                    put("payment_method", method.type)
                }
                MapleAccountWire.epayPayment(request(POST, "api/user/pay", body = body, credentials = credentials, payment = true))
            }
            MapleTopUpKind.Stripe -> {
                val body = buildJsonObject {
                    put("amount", amount)
                    put("payment_method", method.type)
                }
                val root = request(POST, "api/user/stripe/pay", body = body, credentials = credentials, payment = true)
                MapleAccountWire.paymentLink(root["data"], "pay_link")
            }
            MapleTopUpKind.Waffo -> {
                val body = buildJsonObject {
                    put("amount", amount)
                    method.waffoIndex?.let { put("pay_method_index", it) }
                }
                val root = request(POST, "api/user/waffo/pay", body = body, credentials = credentials, payment = true)
                MapleAccountWire.paymentLink(root["data"], "payment_url")
            }
            MapleTopUpKind.WaffoPancake -> {
                val body = buildJsonObject { put("amount", amount) }
                val root = request(POST, "api/user/waffo-pancake/pay", body = body, credentials = credentials, payment = true)
                MapleAccountWire.paymentLink(root["data"], "checkout_url")
            }
        }

    /** 按商品下单（Creem），返回支付页地址。 */
    suspend fun buyTopUpProduct(credentials: MapleCredentials, productId: String): MapleTopUpPayment {
        val body = buildJsonObject {
            put("product_id", productId)
            put("payment_method", PAYMENT_METHOD_CREEM)
        }
        val root = request(POST, "api/user/creem/pay", body = body, credentials = credentials, payment = true)
        return MapleAccountWire.paymentLink(root["data"], "checkout_url")
    }

    suspend fun topUpOrders(credentials: MapleCredentials, page: Int, pageSize: Int): MapleTopUpOrderPage =
        MapleAccountWire.topUpOrders(
            request(
                GET,
                "api/user/topup/self",
                query = mapOf("p" to page.toString(), "page_size" to pageSize.toString()),
                credentials = credentials,
                retryable = true,
            ).data(),
            page,
            pageSize,
        )

    /** 服务端 keyword 为包含匹配，客户端仍按交易号精确选中，不把其他订单当成本次结果。 */
    suspend fun topUpOrder(credentials: MapleCredentials, tradeNo: String): MapleTopUpOrder? =
        MapleAccountWire.topUpOrders(
            request(
                GET,
                "api/user/topup/self",
                query = mapOf("p" to "1", "page_size" to "100", "keyword" to tradeNo),
                credentials = credentials,
                retryable = true,
            ).data(),
            1,
            100,
        ).items.firstOrNull { it.tradeNo == tradeNo }

    private fun outcome(root: JsonObject, fallback: MapleCredentials?): MapleLoginOutcome {
        val outcome = MapleAccountWire.loginOutcome(root.dataObject(), fallback)
        if (outcome is MapleLoginOutcome.Signed &&
            outcome.credentials.accessToken.isBlank() &&
            !cookieJar.hasCookies()
        ) {
            throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.noSession())
        }
        return outcome
    }

    private fun sealPassword(password: String, key: MapleLoginKey): String = try {
        MaplePasswordSeal.seal(password, key)
    } catch (_: GeneralSecurityException) {
        throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.loginEncryption())
    } catch (_: IllegalArgumentException) {
        throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.loginEncryption())
    }

    private suspend fun request(
        method: String,
        path: String,
        query: Map<String, String> = emptyMap(),
        body: JsonObject? = null,
        credentials: MapleCredentials? = null,
        authorize: Boolean = true,
        payment: Boolean = false,
        retryable: Boolean = false,
        humanVerification: MapleHumanVerificationTokens? = null,
    ): JsonObject {
        val url = baseUrl.newBuilder()
            .addPathSegments(path)
            .apply { query.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        val builder = requestBuilder(url, credentials, authorize)
        if (humanVerification != null) {
            require((method == POST && path in setOf("api/user/login", "api/user/register", "api/oauth/state", "api/user/checkin")) ||
                (method == GET && path == "api/verification"))
            if (humanVerification.turnstileToken.isNotEmpty()) {
                builder.header("X-Turnstile-Token", humanVerification.turnstileToken)
            }
            if (humanVerification.capToken.isNotEmpty()) {
                builder.header("X-Cap-Token", humanVerification.capToken)
            }
            if (humanVerification.attestationToken.isNotEmpty()) {
                builder.header("X-Maple-Attestation", humanVerification.attestationToken)
            }
        }
        if (method == GET) {
            builder.get()
        } else {
            builder.method(method, (body ?: EMPTY_BODY).toString().toRequestBody(JSON_MEDIA_TYPE))
        }
        val (status, text) = send(builder.build(), retryable)
        return interpret(status, text, payment)
    }

    private fun requestBuilder(url: HttpUrl, credentials: MapleCredentials?, authorize: Boolean): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Accept-Language", Locale.getDefault().toLanguageTag())
            .header("User-Agent", MapleBrand.USER_AGENT)
            .header("Origin", origin)
        if (credentials != null) {
            credentials.cookieEpoch?.let { builder.tag(CookieEpoch::class.java, CookieEpoch(it)) }
            if (authorize) {
                if (credentials.accessToken.isNotBlank()) {
                    builder.header("Authorization", "Bearer ${credentials.accessToken}")
                }
                if (credentials.userId > 0) builder.header("New-Api-User", credentials.userId.toString())
            }
            if (credentials.sessionId.isNotBlank()) builder.header("X-Auth-Session", credentials.sessionId)
        }
        return builder
    }

    /**
     * 幂等的读取（[retryable]）在网络失败或网关类错误（502/503/504）时隔一会儿再试一次，
     * 第二次的结果如实返回。会改动服务端状态的请求（登录、注册、建密钥、兑换、下单、签到）从不自动重试：
     * 第一次可能已经生效，重发会重复提交。
     */
    private suspend fun send(request: Request, retryable: Boolean): Pair<Int, String> {
        if (!retryable) return execute(request)
        val first = try {
            execute(request)
        } catch (failure: MapleApiException) {
            if (failure.kind != MapleFailureKind.Network) throw failure
            null
        }
        if (first != null && first.first !in RETRYABLE_STATUSES) return first
        delay(readRetryDelayMillis)
        return execute(request)
    }

    private suspend fun execute(request: Request): Pair<Int, String> =
        executeRaw(request, MAX_RESPONSE_BYTES).let { it.status to it.body }

    private suspend fun executeRaw(request: Request, maxResponseBytes: Long): MapleAppHttpResponse = suspendCancellableCoroutine { continuation ->
        val call = client.newBuilder().cookieJar(cookieJar.forRequest(request.tag(CookieEpoch::class.java)?.value)).build().newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(networkFailure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                val result: Result<MapleAppHttpResponse> = try {
                    Result.success(response.use { MapleAppHttpResponse(it.code, readBody(it, maxResponseBytes)) })
                } catch (failure: MapleApiException) {
                    Result.failure(failure)
                } catch (failure: IOException) {
                    Result.failure(networkFailure(failure))
                } catch (failure: Exception) {
                    Result.failure(MapleApiException(MapleFailureKind.Server, MapleAccountMessages.invalidResponse(response.code), response.code))
                }
                continuation.resumeWith(result)
            }
        })
    }

    private fun readBody(response: Response, maxResponseBytes: Long): String {
        val source = response.body.source()
        source.request(maxResponseBytes + 1)
        if (source.buffer.size > maxResponseBytes) {
            throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.responseTooLarge(), response.code)
        }
        return source.readUtf8()
    }

    /**
     * HTTP 401 视为会话失效；429 与其余 4xx 是服务端明确拒绝；5xx 为服务端故障。
     * 2xx 但 success=false 也是拒绝，原因取服务端 message 原文。
     * 支付类接口（[payment]）的外壳不同：成功是 message=success，失败原因在 data。
     */
    private fun interpret(status: Int, text: String, payment: Boolean = false): JsonObject {
        val root = MapleAccountWire.root(text)
        if (status !in 200..299) {
            val serverMessage = if (payment && root != null) MapleAccountWire.paymentFailure(root) else MapleAccountWire.message(root)
            val kind = when {
                status == HTTP_UNAUTHORIZED -> MapleFailureKind.Unauthorized
                status in 400..499 -> MapleFailureKind.Rejected
                else -> MapleFailureKind.Server
            }
            val message = serverMessage
                ?: if (status == HTTP_TOO_MANY_REQUESTS) MapleAccountMessages.rateLimited() else MapleAccountMessages.http(status)
            throw MapleApiException(kind, message, status)
        }
        root ?: throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.invalidResponse(status), status)
        if (payment) {
            if (!MapleAccountWire.paymentSucceeded(root)) {
                throw MapleApiException(
                    MapleFailureKind.Rejected,
                    MapleAccountWire.paymentFailure(root) ?: MapleAccountMessages.requestFailed(),
                    status,
                    paymentOrderId = MapleAccountWire.unresolvedPaymentOrderId(root),
                )
            }
            return root
        }
        if (!MapleAccountWire.succeeded(root)) {
            throw MapleApiException(
                MapleFailureKind.Rejected,
                MapleAccountWire.message(root) ?: MapleAccountMessages.requestFailed(),
                status,
            )
        }
        return root
    }

    private fun networkFailure(failure: IOException): MapleApiException =
        MapleApiException(
            MapleFailureKind.Network,
            MapleAccountMessages.network(failure.message?.takeIf { it.isNotBlank() } ?: failure.javaClass.simpleName),
        )

    private fun JsonObject.data(): JsonElement? = this["data"]

    private fun JsonObject.dataObject(): JsonObject = this["data"] as? JsonObject ?: EMPTY_BODY

    override fun toString(): String = "MapleAccountApi(redacted)"

    private class CookieEpoch(val value: Long)

    private companion object {
        const val GET = "GET"
        const val POST = "POST"
        const val CALL_TIMEOUT_SECONDS = 30L
        const val MAX_RESPONSE_BYTES = 2L * 1024 * 1024
        const val MAX_SYNC_RESPONSE_BYTES = 8L * 1024 * 1024
        const val TOKEN_PAGE_SIZE = 100
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_NOT_FOUND = 404
        const val HTTP_METHOD_NOT_ALLOWED = 405
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val OAUTH_INTENT_LOGIN = "login"
        const val PAYMENT_METHOD_CREEM = "creem"
        const val READ_RETRY_DELAY_MILLIS = 1_000L
        val RETRYABLE_STATUSES = setOf(502, 503, 504)
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val EMPTY_BODY = JsonObject(emptyMap())
    }
}
