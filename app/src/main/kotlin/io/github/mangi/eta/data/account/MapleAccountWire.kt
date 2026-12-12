package io.github.mangi.eta.data.account

import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.provider.MapleInferenceErrors
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/*
 * Maple_AI 账户接口的线上格式。这里只做纯解析，不碰网络与存储，便于逐个接口单测。
 * 响应统一为 {"success":bool,"message":string,"data":…}；字段名沿用服务端原样。
 */

/** 账户接口失败；[message] 用于展示，状态和绑定错误码保留服务端原值。 */
internal class MapleApiException(
    val kind: MapleFailureKind,
    override val message: String,
    /** HTTP 状态码；没拿到响应时为 0。 */
    val httpStatus: Int = 0,
    val paymentOrderId: String? = null,
    val bindingError: String? = null,
) : Exception(message)

/** 账户会话凭据：只发往账户接口，绝不写进模型服务商。 */
internal data class MapleCredentials(
    val userId: Long,
    /** 服务端签发的访问令牌；只用 Cookie 会话的服务端为空。 */
    val accessToken: String,
    /** 服务端会话 ID，随 X-Auth-Session 发送。 */
    val sessionId: String,
    /** 访问令牌到期时间，服务端原值。 */
    val accessExpiresAt: Long,
    /** 仅本次进程内请求使用，阻止旧请求携带后来登录的 Cookie。 */
    val cookieEpoch: Long? = null,
) {
    override fun toString(): String = "MapleCredentials(redacted)"
}

/** 两步验证的待完成状态；[legacy] 为旧式流程（凭 Cookie 中的待验证会话，无 flow_token）。 */
internal class MapleTwoFactorChallenge(
    val flowToken: String,
    val expiresAt: Long,
    val legacy: Boolean,
) {
    override fun toString(): String = "MapleTwoFactorChallenge(legacy=$legacy, redacted)"
}

internal sealed interface MapleLoginOutcome {
    class Signed(val credentials: MapleCredentials) : MapleLoginOutcome

    class TwoFactor(val challenge: MapleTwoFactorChallenge) : MapleLoginOutcome

    /** 账户要求的验证方式（如通行密钥）无法在应用内完成。 */
    data object VerificationUnsupported : MapleLoginOutcome
}

/** 服务端的一条推理密钥记录。 */
internal data class MapleRemoteToken(
    val id: Long,
    val name: String,
    val group: String,
    /** 1 启用、2 停用、3 过期、4 额度耗尽。 */
    val status: Int,
    /** 到期时间（秒）；-1 表示永不过期。 */
    val expiredTime: Long,
    /** 列表直接给出的完整密钥；新版服务端只给脱敏值，此时为 null，需要单独取回。 */
    val plainKey: String?,
) {
    fun isUsable(nowSeconds: Long): Boolean =
        status == STATUS_ENABLED && (expiredTime <= 0L || expiredTime > nowSeconds)

    override fun toString(): String = "MapleRemoteToken(id=$id, status=$status, redacted)"

    companion object {
        const val STATUS_ENABLED = 1
    }
}

/** 密码加密登录用的服务端公钥。 */
internal class MapleLoginKey(val keyId: String, val publicKeyPem: String) {
    override fun toString(): String = "MapleLoginKey(redacted)"
}

/** 账户层本地提示，服务端已知错误和客户端检查共用。 */
internal object MapleAccountMessages {
    fun network(reason: String) =
        AppStrings.get(R.string.maple_account_data_error_network, "无法连接 Maple_AI：%1\$s", reason)

    fun http(status: Int) = when (status) {
        400, 422 -> AppStrings.get(R.string.maple_service_parameters, "请求参数有误")
        401 -> sessionExpired()
        403 -> AppStrings.get(R.string.maple_service_forbidden, "当前账户没有此操作权限")
        404 -> AppStrings.get(R.string.maple_service_not_found, "未找到请求的内容")
        408, 504 -> AppStrings.get(R.string.maple_service_timeout, "请求超时，请检查网络后重试")
        409 -> AppStrings.get(R.string.maple_service_conflict, "数据已变化，请刷新后重试")
        413 -> AppStrings.get(R.string.maple_service_too_large, "请求内容超出服务器大小限制")
        429 -> rateLimited()
        in 500..599 -> AppStrings.get(R.string.maple_service_unavailable, "服务暂时不可用，请稍后重试")
        else -> AppStrings.get(R.string.maple_account_data_error_http, "Maple_AI 返回 HTTP %1\$d", status)
    }

    fun invalidResponse(status: Int) = AppStrings.get(
        R.string.maple_account_data_error_invalid_response, "Maple_AI 返回的内容无法解析（HTTP %1\$d）", status,
    )

    fun responseTooLarge() =
        AppStrings.get(R.string.maple_account_data_error_response_too_large, "Maple_AI 返回的数据超出上限")

    fun requestFailed() =
        AppStrings.get(R.string.maple_account_data_error_request_failed, "Maple_AI 未能完成请求")

    fun rateLimited() = AppStrings.get(
        R.string.maple_account_data_error_rate_limited, "Maple_AI 正在限制本设备的请求频率，请稍后重试",
    )

    fun notInitialized() =
        AppStrings.get(R.string.maple_account_data_error_not_initialized, "Maple_AI 账户服务尚未启动")

    fun notSignedIn() = AppStrings.get(R.string.maple_account_data_error_not_signed_in, "未登录 Maple_AI")

    fun sessionExpired() =
        AppStrings.get(R.string.maple_account_data_error_session_expired, "Maple_AI 登录已过期，请重新登录")

    fun noSession() =
        AppStrings.get(R.string.maple_account_data_error_no_session, "Maple_AI 已接受登录，但没有签发会话")

    fun invalidAccount() =
        AppStrings.get(R.string.maple_account_data_error_invalid_account, "Maple_AI 返回的账户缺少 ID")

    fun verificationUnsupported() = AppStrings.get(
        R.string.maple_account_data_error_verification_unsupported,
        "该账户要求的登录验证方式无法在 Maple Code 内完成，请在 Maple_AI 网站登录",
    )

    fun twoFactorExpired() =
        AppStrings.get(R.string.maple_account_data_error_two_factor_expired, "验证步骤已结束，请重新登录")

    fun loginEncryption() =
        AppStrings.get(R.string.maple_account_data_error_login_encryption, "无法用 Maple_AI 提供的公钥加密密码")

    fun groupUnknown(group: String) =
        AppStrings.get(R.string.maple_account_data_error_group_unknown, "该账户不能使用分组 %1\$s", group)

    fun choiceRequired() =
        AppStrings.get(R.string.maple_account_data_error_choice_required, "先选择想用的模型与分组，再创建 API Key")

    fun tokenUnusable(name: String, group: String) = AppStrings.get(
        R.string.maple_account_data_error_token_unusable,
        "Maple_AI 密钥“%1\$s”（分组 %2\$s）已停用或过期。请在 Maple_AI 控制台启用它，或删除后由 Maple Code 重新创建",
        name,
        group,
    )

    fun tokenMissing() =
        AppStrings.get(R.string.maple_account_data_error_token_missing, "Maple_AI 已创建密钥，但列表中查不到它")

    fun keyUnusable() =
        AppStrings.get(R.string.maple_account_data_error_key_unusable, "Maple_AI 没有返回可用的密钥")

    fun verifyForModels() = AppStrings.get(R.string.maple_provider_builtin_verification, "完成账户验证后接入模型")

    fun bindingError(code: String?): String? = when (code) {
        "token_deleted" -> AppStrings.get(R.string.maple_account_token_deleted, "此设备的密钥已删除")
        "token_credential_changed" -> AppStrings.get(R.string.maple_account_token_changed, "此设备的密钥已重置或移至其他分组")
        "token_disabled" -> AppStrings.get(R.string.maple_account_token_disabled, "此设备的密钥已停用，请在控制台启用后同步")
        "token_expired" -> AppStrings.get(R.string.maple_account_token_expired, "此设备的密钥已过期，请在控制台更新有效期后同步")
        "insufficient_quota" -> AppStrings.get(R.string.maple_account_token_exhausted, "此设备的密钥额度已用完，请在控制台调整额度后同步")
        "token_limit_reached" -> AppStrings.get(R.string.maple_account_token_limit, "密钥数量已达上限，请在控制台清理后同步")
        "token_recovery_stale" -> AppStrings.get(R.string.maple_account_token_stale, "密钥状态已变化，请重新同步")
        else -> null
    }

    fun tokenGroupMismatch() =
        AppStrings.get(R.string.maple_account_data_error_token_group_mismatch, "Maple_AI 返回的密钥未关联到所选分组")

    fun noModels(group: String) =
        AppStrings.get(R.string.maple_account_data_error_no_models, "分组 %1\$s 下没有该账户可用的对话模型", group)

    fun redeemCodeBlank() = AppStrings.get(R.string.maple_account_data_error_redeem_code_blank, "请输入兑换码")

    fun providerMissing() =
        AppStrings.get(R.string.maple_account_data_error_provider_missing, "Maple_AI 模型服务商不存在")

    fun providerWrite(reason: String) =
        AppStrings.get(R.string.maple_account_data_error_provider_write, "无法更新 Maple_AI 模型服务商：%1\$s", reason)

    fun modelCatalog(reason: String) =
        AppStrings.get(R.string.maple_account_data_error_model_catalog, "无法读取 Maple_AI 模型列表：%1\$s", reason)

    fun paymentUnavailable() =
        AppStrings.get(R.string.maple_account_data_error_payment_unavailable, "Maple_AI 没有返回可打开的支付页")

    fun paymentRequestFailed() =
        AppStrings.get(R.string.maple_account_data_error_payment_request_failed, "支付请求失败")

    fun paymentCreationUnresolved() = AppStrings.get(
        R.string.maple_account_data_error_payment_creation_unresolved, "订单已创建，支付状态待确认。请核对这笔订单",
    )

    fun paymentViewUnavailable() = AppStrings.get(
        R.string.maple_account_data_error_payment_view_unavailable, "订单已创建，但支付页面未能生成。请核对这笔订单",
    )

    fun paymentOrderMissing() = AppStrings.get(
        R.string.maple_account_data_error_payment_order_missing, "订单记录尚未返回，请再次核对",
    )

    fun quoteUnavailable() =
        AppStrings.get(R.string.maple_account_data_error_quote_unavailable, "Maple_AI 没有返回应付金额")

    fun amountBelowMinimum(minimum: Long) =
        AppStrings.get(R.string.maple_account_data_error_amount_below_minimum, "充值数量不能少于 %1\$d", minimum)

    fun oauthUnavailable(provider: String) =
        AppStrings.get(R.string.maple_account_data_error_oauth_unavailable, "Maple_AI 当前没有开启 %1\$s 登录", provider)

    fun oauthStateMismatch() = AppStrings.get(
        R.string.maple_account_data_error_oauth_state_mismatch, "授权回调与本次登录请求不一致，请重新登录",
    )

    fun oauthExpired() =
        AppStrings.get(R.string.maple_account_data_error_oauth_expired, "这次授权已超过 10 分钟，请重新登录")

    fun oauthNoCode() =
        AppStrings.get(R.string.maple_account_data_error_oauth_no_code, "授权页没有返回授权码")
}

internal object MapleAccountWire {
    const val AUTO_GROUP = "auto"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /** 解析响应根对象；不是 JSON 对象时返回 null，由调用方按 HTTP 状态归类。 */
    fun root(body: String): JsonObject? {
        if (body.isBlank()) return null
        return try {
            json.parseToJsonElement(body) as? JsonObject
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** 账户接口同时存在 message、翻译键和嵌套错误。只有明确的错误字段可用于展示。 */
    fun message(root: JsonObject?): String? = failureMessage(root, payment = false)

    private fun failureMessage(root: JsonObject?, payment: Boolean): String? {
        root ?: return null
        val data = root.child("data")
        val error = root.child("error") ?: data?.child("error")
        val code = root.text("code") ?: error?.text("code") ?: data?.text("code")
        val paramError = root.child("message_params")?.text("error")
        val paymentReason = if (payment) root.text("data") else null
        val reasons = listOfNotNull(paymentReason, error?.text("message"), root.text("message"),
            data?.text("message"), root.text("error_description"), root.text("error"), data?.text("error"))
        return MapleServiceErrors.translate(code, paramError ?: reasons.firstOrNull())
            ?: reasons.firstNotNullOfOrNull { MapleServiceErrors.translate(null, it) }
            ?: MapleServiceErrors.translate(null, root.text("message_key"))
            ?: reasons.firstNotNullOfOrNull(MapleServiceErrors::readable)
    }

    fun readable(text: String): String = MapleServiceErrors.describe(null, text)

    fun succeeded(root: JsonObject): Boolean = root.flag("success") ?: false

    /**
     * 服务状态 → 客户端需要的公开配置。
     *
     * 产品名固定取 [MapleBrand.SERVICE_NAME]，不采用服务端 system_name，界面上的服务名只有一个来源。
     * 展示货币按 quota_display_type 决定：USD 按美元、CNY 按 usd_exchange_rate 折算、
     * CUSTOM 用自定义符号与汇率、TOKENS 直接展示原始额度；旧服务端没有该字段时退回 display_in_currency。
     */
    fun status(data: JsonObject): MapleServiceStatus {
        val displayType = data.text("quota_display_type")?.trim()?.uppercase().orEmpty()
        val displayInCurrency = when (displayType) {
            "TOKENS" -> false
            "USD", "CNY", "CUSTOM" -> true
            else -> data.flag("display_in_currency") ?: true
        }
        val symbol = when (displayType) {
            "CNY" -> "¥"
            "CUSTOM" -> data.text("custom_currency_symbol")?.trim()?.takeIf { it.isNotEmpty() } ?: "¤"
            else -> "$"
        }
        val rate = when (displayType) {
            "CNY" -> data.decimal("usd_exchange_rate")
            "CUSTOM" -> data.decimal("custom_currency_exchange_rate")
            else -> null
        }?.takeIf { it > 0.0 } ?: 1.0
        return MapleServiceStatus(
            systemName = MapleBrand.SERVICE_NAME,
            quotaPerUnit = data.decimal("quota_per_unit")?.takeIf { it > 0.0 }
                ?: MapleServiceStatus.Default.quotaPerUnit,
            displayInCurrency = displayInCurrency,
            currencySymbol = symbol,
            exchangeRate = rate,
            passwordLoginEnabled = data.flag("password_login_enabled") ?: true,
            registerEnabled = (data.flag("register_enabled") ?: true) &&
                (data.flag("password_register_enabled") ?: true),
            emailVerificationRequired = data.flag("email_verification") ?: false,
            checkInEnabled = data.flag("checkin_enabled") ?: false,
            humanVerificationRequired = (data.flag("turnstile_check") ?: false) || (data.flag("cap_check") ?: false),
            defaultUseAutoGroup = data.flag("default_use_auto_group") ?: false,
            passwordLoginEncryptionEnabled = data.flag("password_login_encryption_enabled") ?: false,
            oauthProviders = oauthProviders(data),
            serverAddress = data.text("server_address")?.trim()?.removeSuffix("/").orEmpty(),
            turnstileEnabled = data.flag("turnstile_check") ?: false,
            capEnabled = data.flag("cap_check") ?: false,
            androidAttestationEnabled = data.flag("android_attestation_enabled") ?: false,
        )
    }

    /**
     * 服务端开启的第三方登录，授权地址与参数照服务端网页前端（web/src/lib/oauth.ts）的拼法。
     *
     * - 微信（关注公众号取验证码）与 Telegram（登录挂件）不是标准授权码流程，应用内网页走不通，不列出；
     * - 缺少客户端 ID 或授权页地址的提供方拼不出授权请求，也不列出；
     * - 授权页必须是 https，回调里的授权码不能经明文链路。
     */
    fun oauthProviders(data: JsonObject): List<MapleOAuthProvider> = buildList {
        if (data.flag("github_oauth") == true) {
            data.text("github_client_id")?.trim()?.takeIf { it.isNotEmpty() }?.let { clientId ->
                add(
                    MapleOAuthProvider(
                        id = "github",
                        name = "GitHub",
                        clientId = clientId,
                        authorizationEndpoint = "https://github.com/login/oauth/authorize",
                        scope = "user:email",
                        sendsRedirectUri = false,
                    ),
                )
            }
        }
        if (data.flag("discord_oauth") == true) {
            data.text("discord_client_id")?.trim()?.takeIf { it.isNotEmpty() }?.let { clientId ->
                add(
                    MapleOAuthProvider(
                        id = "discord",
                        name = "Discord",
                        clientId = clientId,
                        authorizationEndpoint = "https://discord.com/oauth2/authorize",
                        scope = "identify+openid",
                        sendsRedirectUri = true,
                    ),
                )
            }
        }
        if (data.flag("oidc_enabled") == true) {
            val clientId = data.text("oidc_client_id")?.trim().orEmpty()
            val endpoint = data.text("oidc_authorization_endpoint")?.trim().orEmpty()
            if (clientId.isNotEmpty() && endpoint.startsWith(HTTPS_PREFIX)) {
                add(
                    MapleOAuthProvider(
                        id = "oidc",
                        name = data.text("oidc_display_name")?.trim()?.takeIf { it.isNotEmpty() } ?: "OIDC",
                        clientId = clientId,
                        authorizationEndpoint = endpoint,
                        scope = "openid profile email",
                        sendsRedirectUri = true,
                    ),
                )
            }
        }
        if (data.flag("linuxdo_oauth") == true) {
            data.text("linuxdo_client_id")?.trim()?.takeIf { it.isNotEmpty() }?.let { clientId ->
                add(
                    MapleOAuthProvider(
                        id = "linuxdo",
                        name = "LinuxDO",
                        clientId = clientId,
                        authorizationEndpoint = "https://connect.linux.do/oauth2/authorize",
                        scope = "",
                        sendsRedirectUri = false,
                    ),
                )
            }
        }
        data.list("custom_oauth_providers").orEmpty().forEach { element ->
            val custom = element as? JsonObject ?: return@forEach
            val slug = custom.text("slug")?.trim().orEmpty()
            val clientId = custom.text("client_id")?.trim().orEmpty()
            val endpoint = custom.text("authorization_endpoint")?.trim().orEmpty()
            // slug 进入接口路径，只接受路径安全的字符；与内置提供方重名时以内置为准。
            if (!SLUG_PATTERN.matches(slug) || clientId.isEmpty() || !endpoint.startsWith(HTTPS_PREFIX)) return@forEach
            if (slug in BUILT_IN_OAUTH) return@forEach
            add(
                MapleOAuthProvider(
                    id = slug,
                    name = custom.text("name")?.trim()?.takeIf { it.isNotEmpty() } ?: slug,
                    clientId = clientId,
                    authorizationEndpoint = endpoint,
                    scope = custom.text("scopes")?.trim().orEmpty(),
                    sendsRedirectUri = true,
                ),
            )
        }
    }

    /** 第三方登录的 state：{"flow_token":"…","expires_at":秒}。 */
    fun oauthFlow(data: JsonObject): Pair<String, Long> {
        val token = data.text("flow_token")?.trim().orEmpty()
        if (token.isEmpty()) {
            throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.requestFailed())
        }
        return token to (data.number("expires_at") ?: 0L)
    }

    /** 支付类接口的外壳：成功为 message=success（个别接口为 success=true）。 */
    fun paymentSucceeded(root: JsonObject): Boolean =
        root.flag("success") ?: (root.text("message")?.trim() == PAYMENT_SUCCESS)

    /** 支付类接口的失败原因：{"message":"error","data":"原因"}，或 {"success":false,"message":"原因"}。 */
    fun paymentFailure(root: JsonObject): String? = failureMessage(root, payment = true)

    /** 原 pending 订单不含历史记录的数据库 ID；这里只保留可用于查询的真实交易号。 */
    fun unresolvedPaymentOrderId(root: JsonObject): String? {
        if (root.text("code") !in setOf("payment_creation_unresolved", "payment_view_unavailable")) return null
        val order = root["order"] as? JsonObject ?: return null
        if (order.text("kind") != "topup") return null
        return order.text("order_id")?.takeIf { it.isNotBlank() && it.length <= 255 }
    }

    /**
     * 充值配置（GET /api/user/topup/info）。
     *
     * - 各类支付只在对应的 enable_* 为 true 时列出；易支付类方式来自 pay_methods，
     *   Stripe 与 Waffo Pancake 也由服务端追加在 pay_methods 里；Waffo 的具体方式在 waffo_pay_methods，
     *   下单时带它在服务端列表里的下标；Creem 按商品下单，列在 [MapleTopUpInfo.products]。
     * - 各方式的最低数量取方式自己的 min_topup 与该类支付最低额的较大者。
     * - [tokensPerUnit] 不为 null 表示服务端按原始额度展示：服务端校验时把最低额乘以每单位额度，这里照做。
     * - 预设金额严格使用云端 amount_options；空列表不在本机生成金额档位。
     */
    fun topUpInfo(data: JsonObject, tokensPerUnit: Double?): MapleTopUpInfo {
        fun scaled(value: Long): Long = if (tokensPerUnit != null) (value * tokensPerUnit).toLong() else value
        val epayEnabled = data.flag("enable_online_topup") == true
        val stripeEnabled = data.flag("enable_stripe_topup") == true
        val waffoEnabled = data.flag("enable_waffo_topup") == true
        val pancakeEnabled = data.flag("enable_waffo_pancake_topup") == true
        val creemEnabled = data.flag("enable_creem_topup") == true
        val minTopUp = scaled(data.number("min_topup") ?: 1L).coerceAtLeast(1L)
        val stripeMin = scaled(data.number("stripe_min_topup") ?: 0L)
        val waffoMin = scaled(data.number("waffo_min_topup") ?: 0L)
        val pancakeMin = scaled(data.number("waffo_pancake_min_topup") ?: 0L)
        var waffoName: String? = null
        val methods = mutableListOf<MapleTopUpMethod>()
        jsonArray(data["pay_methods"]).forEach { element ->
            val method = element as? JsonObject ?: return@forEach
            val type = method.text("type")?.trim().orEmpty()
            val name = method.text("name")?.trim().orEmpty()
            if (type.isEmpty() || name.isEmpty()) return@forEach
            val ownMin = method.number("min_topup")?.let(::scaled) ?: 0L
            when (type) {
                METHOD_STRIPE -> if (stripeEnabled) {
                    methods += MapleTopUpMethod(type, name, MapleTopUpKind.Stripe, maxOf(ownMin, stripeMin, 1L))
                }
                METHOD_WAFFO_PANCAKE -> if (pancakeEnabled) {
                    methods += MapleTopUpMethod(type, name, MapleTopUpKind.WaffoPancake, maxOf(ownMin, pancakeMin, 1L))
                }
                METHOD_WAFFO -> waffoName = name
                METHOD_CREEM -> Unit
                else -> if (epayEnabled) {
                    methods += MapleTopUpMethod(type, name, MapleTopUpKind.Epay, maxOf(ownMin, minTopUp))
                }
            }
        }
        if (waffoEnabled) {
            val waffoMethods = jsonArray(data["waffo_pay_methods"])
            val waffoMinimum = maxOf(waffoMin, 1L)
            var listed = false
            waffoMethods.forEachIndexed { index, element ->
                val name = (element as? JsonObject)?.text("name")?.trim().orEmpty()
                if (name.isEmpty()) return@forEachIndexed
                listed = true
                methods += MapleTopUpMethod(METHOD_WAFFO, name, MapleTopUpKind.Waffo, waffoMinimum, waffoIndex = index)
            }
            // 没有细分方式时整体作为一种方式，由网关自动选择；名称只用服务端给出的。
            val fallbackName = waffoName
            if (!listed && fallbackName != null) {
                methods += MapleTopUpMethod(METHOD_WAFFO, fallbackName, MapleTopUpKind.Waffo, waffoMinimum)
            }
        }
        val products = if (creemEnabled) {
            jsonArray(data["creem_products"]).mapNotNull { element ->
                val product = element as? JsonObject ?: return@mapNotNull null
                val id = product.text("productId")?.trim().orEmpty()
                val name = product.text("name")?.trim().orEmpty()
                if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
                MapleTopUpProduct(
                    productId = id,
                    name = name,
                    price = product.decimal("price") ?: 0.0,
                    currency = product.text("currency")?.trim().orEmpty(),
                    quota = product.number("quota") ?: 0L,
                )
            }
        } else {
            emptyList()
        }
        val discounts = (data["discount"] as? JsonObject).orEmpty().mapNotNull { (key, value) ->
            val amount = key.trim().toLongOrNull() ?: return@mapNotNull null
            val rate = (value as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.trim()?.toDoubleOrNull() }
            rate?.takeIf { it > 0.0 }?.let { amount to it }
        }.toMap()
        val options = jsonArray(data["amount_options"])
            .mapNotNull { (it as? JsonPrimitive)?.wholeNumber() }
            .filter { it > 0L }
            .distinct()
        val presetAmounts = options
        return MapleTopUpInfo(
            methods = methods,
            products = products,
            minAmount = minTopUp,
            presets = presetAmounts.map { MapleTopUpPreset(it, discounts[it] ?: 1.0) },
            redemptionEnabled = data.flag("enable_redemption") ?: true,
            topUpLink = data.text("topup_link")?.trim().orEmpty(),
            amountInTokens = tokensPerUnit != null,
            customAmountMax = data.number("custom_amount_max")?.takeIf { it >= 0 }?.let(::scaled),
        )
    }

    /** 应付金额：服务端以两位小数的字符串返回（如 "12.34"），原样展示。 */
    fun topUpQuote(data: JsonElement?): String {
        val text = (data as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (text.isEmpty() || text.toDoubleOrNull() == null) {
            throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.quoteUnavailable())
        }
        return text
    }

    /** 易支付类下单：网关地址在根上的 url，表单参数在 data。 */
    fun paymentForm(root: JsonObject): MapleTopUpPayment.SubmitForm {
        val url = root.text("url")?.trim().orEmpty()
        val fields = (root["data"] as? JsonObject).orEmpty().mapNotNull { (name, value) ->
            (value as? JsonPrimitive)?.contentOrNull?.let { name to it }
        }.toMap()
        if (!url.isWebUrl() || fields.isEmpty()) {
            throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.paymentUnavailable())
        }
        return MapleTopUpPayment.SubmitForm(url, fields)
    }

    /** 新订单直接消费云端的支付资料，不把站点钱包嵌进原生页面。 */
    fun epayPayment(root: JsonObject): MapleTopUpPayment {
        val data = root["data"] as? JsonObject ?: return paymentForm(root)
        val orderId = data.text("order_id")?.trim()?.takeIf { it.isNotEmpty() } ?: return paymentForm(root)
        fun unavailable(): Nothing = throw MapleApiException(
            MapleFailureKind.Server, MapleAccountMessages.paymentViewUnavailable(), paymentOrderId = orderId,
        )
        val paymentUrl = data.text("checkout_url")?.takeIf { it.isNotBlank() }?.also { value ->
            val url = value.toHttpUrlOrNull()
            if (url == null || !url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) unavailable()
        }
        val qrCode = data.text("qr_code")?.takeIf { it.isNotEmpty() }?.also {
            if (it.length > 2048 || it != it.trim() || it.any { char -> char.isISOControl() }) unavailable()
        }
        val transfer = (data["usdt"] as? JsonObject)?.let { usdt ->
            val amount = usdt.text("amount")?.takeIf { it.isNotBlank() } ?: unavailable()
            val network = usdt.text("network")?.takeIf { it.isNotBlank() } ?: unavailable()
            val address = usdt.text("address")?.takeIf { it.isNotBlank() && it.length <= 256 } ?: unavailable()
            MapleTopUpTransfer(amount, network, address, usdt.number("expires_at") ?: 0)
        }
        if (paymentUrl == null && qrCode == null && transfer == null) unavailable()
        return MapleTopUpPayment.Native(
            orderId = orderId,
            amount = data.text("amount")?.takeIf { it.isNotBlank() } ?: unavailable(),
            currency = data.text("currency")?.takeIf { it.isNotBlank() } ?: unavailable(),
            paymentUrl = paymentUrl,
            qrCode = qrCode,
            transfer = transfer,
            expiresAtSeconds = data.number("action_expires_at") ?: transfer?.expiresAtSeconds ?: 0,
        )
    }

    /** 直接打开的支付页：Stripe 为 pay_link，Waffo 为 payment_url，Waffo Pancake 与 Creem 为 checkout_url。 */
    fun paymentLink(data: JsonElement?, field: String): MapleTopUpPayment.OpenUrl {
        val url = (data as? JsonObject)?.text(field)?.trim().orEmpty()
        if (!url.isWebUrl()) {
            throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.paymentUnavailable())
        }
        return MapleTopUpPayment.OpenUrl(url)
    }

    /** 充值订单分页（GET /api/user/topup/self），格式与用量记录相同。 */
    fun topUpOrders(data: JsonElement?, page: Int, pageSize: Int): MapleTopUpOrderPage {
        val items = pageItems(data).mapNotNull { topUpOrder(it) }
        val wrapper = data as? JsonObject
        val total = wrapper?.number("total")?.toInt()
            ?: ((page - 1) * pageSize + items.size + if (items.size >= pageSize) 1 else 0)
        return MapleTopUpOrderPage(
            items = items,
            page = wrapper?.number("page")?.toInt()?.takeIf { it > 0 } ?: page,
            pageSize = wrapper?.number("page_size")?.toInt()?.takeIf { it > 0 } ?: pageSize,
            total = total,
        )
    }

    private fun topUpOrder(element: JsonElement): MapleTopUpOrder? {
        val order = element as? JsonObject ?: return null
        val raw = order.text("status")?.trim().orEmpty()
        return MapleTopUpOrder(
            id = order.number("id") ?: return null,
            tradeNo = order.text("trade_no")?.trim().orEmpty(),
            amount = order.number("amount") ?: 0L,
            money = order.decimal("money") ?: 0.0,
            paymentMethod = order.text("payment_method")?.trim().orEmpty(),
            createdAtSeconds = order.number("create_time") ?: 0L,
            completedAtSeconds = order.number("complete_time") ?: 0L,
            status = when (raw.lowercase()) {
                "pending" -> MapleTopUpStatus.Pending
                "success" -> MapleTopUpStatus.Success
                "failed" -> MapleTopUpStatus.Failed
                "expired" -> MapleTopUpStatus.Expired
                else -> MapleTopUpStatus.Unknown
            },
            rawStatus = raw,
        )
    }

    /** 列表字段可能是数组，也可能是存成字符串的 JSON 数组（服务端选项表里的原文）。 */
    private fun jsonArray(element: JsonElement?): List<JsonElement> = when (element) {
        is JsonArray -> element
        is JsonPrimitive -> element.contentOrNull?.trim()?.takeIf { it.startsWith("[") }?.let { text ->
            try {
                json.parseToJsonElement(text) as? JsonArray
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }.orEmpty()
        else -> emptyList()
    }

    private fun String.isWebUrl(): Boolean = startsWith(HTTPS_PREFIX) || startsWith(HTTP_PREFIX)

    fun loginKey(data: JsonObject): MapleLoginKey? {
        if (data.flag("enabled") != true) return null
        val keyId = data.text("kid")?.trim().orEmpty()
        val publicKey = data.text("public_key")?.trim().orEmpty()
        if (keyId.isEmpty() || publicKey.isEmpty()) return null
        return MapleLoginKey(keyId, publicKey)
    }

    /**
     * 登录、两步验证与会话续期共用同一种响应。
     *
     * 新式两步验证给出 require_verification + methods + flow_token；旧式只给 require_2fa，
     * 待验证状态保存在 Cookie 会话里。[fallback] 用于续期响应省略的凭据字段。
     */
    fun loginOutcome(data: JsonObject, fallback: MapleCredentials? = null): MapleLoginOutcome {
        if (data.flag("require_verification") == true) {
            val twoFactorAvailable = data.list("methods").orEmpty().any { element ->
                val method = element as? JsonObject ?: return@any false
                method.text("method") == "2fa" && method.flag("available") == true
            }
            val flowToken = data.text("flow_token")?.trim().orEmpty()
            return if (twoFactorAvailable && flowToken.isNotEmpty()) {
                MapleLoginOutcome.TwoFactor(
                    MapleTwoFactorChallenge(flowToken, data.number("expires_at") ?: 0L, legacy = false),
                )
            } else {
                MapleLoginOutcome.VerificationUnsupported
            }
        }
        if (data.flag("require_2fa") == true) {
            return MapleLoginOutcome.TwoFactor(MapleTwoFactorChallenge("", 0L, legacy = true))
        }
        val userObject = data.child("user") ?: data
        val userId = userObject.number("id")?.takeIf { it > 0 }
            ?: fallback?.userId?.takeIf { it > 0 }
            ?: throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.invalidAccount())
        return MapleLoginOutcome.Signed(
            MapleCredentials(
                userId = userId,
                accessToken = if ("access_token" in data) {
                    data.text("access_token")?.trim().orEmpty()
                } else {
                    fallback?.accessToken.orEmpty()
                },
                sessionId = data.child("session")?.text("sid")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: fallback?.sessionId.orEmpty(),
                accessExpiresAt = if ("access_expires_at" in data) {
                    data.number("access_expires_at") ?: 0L
                } else {
                    fallback?.accessExpiresAt ?: 0L
                },
            ),
        )
    }

    fun user(data: JsonObject): MapleAccountUser {
        val id = data.number("id")?.takeIf { it > 0 }
            ?: throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.invalidAccount())
        return MapleAccountUser(
            id = id,
            username = data.text("username")?.trim().orEmpty(),
            displayName = data.text("display_name")?.trim().orEmpty(),
            email = data.text("email")?.trim().orEmpty(),
            group = data.text("group")?.trim().orEmpty(),
            quota = data.number("quota") ?: 0L,
            usedQuota = data.number("used_quota") ?: 0L,
            requestCount = data.number("request_count") ?: 0L,
        )
    }

    /**
     * 分组以名称为键：{"default":{"desc":"…","ratio":1},"auto":{"desc":"…","ratio":"自动"}}。
     * 倍率可能是数值、数值字符串或说明文字；文字倍率只出现在自动路由分组上。
     */
    fun groups(data: JsonElement?): List<MapleAccountGroup> {
        val groups = data as? JsonObject ?: return emptyList()
        return groups.mapNotNull { (rawName, value) ->
            val name = rawName.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val info = value as? JsonObject
            if (info?.flag("hidden") == true) return@mapNotNull null
            val ratioValue = info?.get("ratio") as? JsonPrimitive
            val ratio = ratioValue?.doubleOrNull ?: ratioValue?.contentOrNull?.trim()?.toDoubleOrNull()
            val textualRatio = ratio == null && !ratioValue?.contentOrNull.isNullOrBlank()
            MapleAccountGroup(
                name = name,
                description = (info?.text("desc") ?: info?.text("description"))?.trim().orEmpty(),
                ratio = ratio ?: 1.0,
                automatic = name == AUTO_GROUP || textualRatio,
                label = info?.text("label")?.trim().orEmpty(),
                platform = info?.text("platform")?.trim().orEmpty(),
            )
        }
    }

    fun modelNames(data: JsonElement?): List<String> =
        (data as? JsonArray).orEmpty()
            .mapNotNull { element ->
                when (element) {
                    is JsonPrimitive -> element.contentOrNull
                    is JsonObject -> element.text("id") ?: element.text("name")
                    else -> null
                }?.trim()
            }
            .filter { it.isNotEmpty() && it.length <= MAX_MODEL_ID_LENGTH }
            .distinctBy { it.lowercase() }

    /** 令牌列表：新版分页为 {"items":[…],"total":n}，旧版直接是数组。 */
    fun tokens(data: JsonElement?): List<MapleRemoteToken> = pageItems(data).mapNotNull { token(it) }

    fun token(data: JsonElement?): MapleRemoteToken? {
        val token = data as? JsonObject ?: return null
        val id = token.number("id")?.takeIf { it > 0 } ?: return null
        return MapleRemoteToken(
            id = id,
            name = token.text("name").orEmpty(),
            group = token.text("group")?.trim().orEmpty(),
            status = token.number("status")?.toInt() ?: MapleRemoteToken.STATUS_ENABLED,
            expiredTime = token.number("expired_time") ?: -1L,
            plainKey = token.text("key")?.let(::normalizeKey),
        )
    }

    /** 取回的密钥：data 可以是 {"key":"…"} 或直接是字符串。 */
    fun revealedKey(data: JsonElement?): String {
        val raw = when (data) {
            is JsonObject -> data.text("key")
            is JsonPrimitive -> data.contentOrNull
            else -> null
        }
        return raw?.let(::normalizeKey)
            ?: throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.keyUnusable())
    }

    /**
     * 规范化推理密钥：脱敏值（含 *）与多行内容不可用；服务端存储时去掉了 sk- 前缀，这里补回。
     */
    fun normalizeKey(raw: String): String? {
        val key = raw.trim()
        if (key.isEmpty() || key.any { it == '*' || it.isWhitespace() }) return null
        return if (key.startsWith(KEY_PREFIX)) key else KEY_PREFIX + key
    }

    fun redeemedQuota(data: JsonElement?): Long = when (data) {
        is JsonPrimitive -> data.wholeNumber()
        is JsonObject -> data.number("quota") ?: data.number("data")
        else -> null
    } ?: 0L

    /**
     * 用量记录。新版返回 {"items","total","page","page_size"}；旧版只给当页数组，
     * 此时总数未知：当页满额时多算一条，让界面知道还有下一页。
     */
    fun usagePage(data: JsonElement?, page: Int, pageSize: Int): MapleUsagePage {
        val items = pageItems(data).mapNotNull { usageLog(it) }
        val wrapper = data as? JsonObject
        val total = wrapper?.number("total")?.toInt()
            ?: ((page - 1) * pageSize + items.size + if (items.size >= pageSize) 1 else 0)
        return MapleUsagePage(
            items = items,
            page = wrapper?.number("page")?.toInt()?.takeIf { it > 0 } ?: page,
            pageSize = wrapper?.number("page_size")?.toInt()?.takeIf { it > 0 } ?: pageSize,
            total = total,
        )
    }

    private fun usageLog(element: JsonElement): MapleUsageLog? {
        val log = element as? JsonObject ?: return null
        val type = when (log.number("type")?.toInt()) {
            1 -> MapleUsageType.TopUp
            2 -> MapleUsageType.Consume
            3 -> MapleUsageType.Manage
            4 -> MapleUsageType.System
            5 -> MapleUsageType.Error
            else -> MapleUsageType.Other
        }
        val content = log.text("content").orEmpty()
        return MapleUsageLog(
            id = log.number("id") ?: 0L,
            createdAtSeconds = log.number("created_at") ?: 0L,
            type = type,
            modelName = log.text("model_name").orEmpty(),
            tokenName = log.text("token_name").orEmpty(),
            group = log.text("group").orEmpty(),
            promptTokens = log.number("prompt_tokens") ?: 0L,
            completionTokens = log.number("completion_tokens") ?: 0L,
            quota = log.number("quota") ?: 0L,
            durationSeconds = log.number("use_time")?.toInt() ?: 0,
            stream = log.flag("is_stream") ?: false,
            content = if (type == MapleUsageType.Error && content.isNotBlank()) {
                MapleInferenceErrors.usageReason(content) ?: readable(content)
            } else content,
        )
    }

    /** 签到状态：stats 取所请求月份，旧式平铺统计保留原字段解释。 */
    fun checkInStatus(data: JsonElement?): MapleCheckInStatus {
        val wrapper = data as? JsonObject ?: JsonObject(emptyMap())
        val monthly = wrapper.child("stats")
        val stats = monthly ?: wrapper
        return MapleCheckInStatus(
            checkedInToday = stats.flag("checked_in_today") ?: wrapper.flag("checked_in_today") ?: false,
            totalDays = if (monthly != null) {
                (monthly.number("checkin_count") ?: 0L).toInt()
            } else {
                (stats.number("total_checkins") ?: stats.number("checkin_count") ?: 0L).toInt()
            },
            totalQuota = if (monthly != null) {
                monthly.list("records").orEmpty().sumOf { record ->
                    (record as? JsonObject)?.number("quota_awarded") ?: 0L
                }
            } else {
                stats.number("total_quota") ?: 0L
            },
        )
    }

    fun checkInReward(data: JsonElement?): Long = when (data) {
        is JsonObject -> data.number("quota_awarded") ?: data.number("quota")
        is JsonPrimitive -> data.wholeNumber()
        else -> null
    } ?: 0L

    private fun pageItems(data: JsonElement?): List<JsonElement> = when (data) {
        is JsonArray -> data
        is JsonObject -> data.list("items") ?: data.list("data").orEmpty()
        else -> emptyList()
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.child(name: String): JsonObject? = this[name] as? JsonObject

    private fun JsonObject.list(name: String): JsonArray? = this[name] as? JsonArray

    private fun JsonObject.number(name: String): Long? = (this[name] as? JsonPrimitive)?.wholeNumber()

    private fun JsonObject.decimal(name: String): Double? {
        val value = this[name] as? JsonPrimitive ?: return null
        return value.doubleOrNull ?: value.contentOrNull?.trim()?.toDoubleOrNull()
    }

    private fun JsonObject.flag(name: String): Boolean? {
        val value = this[name] as? JsonPrimitive ?: return null
        value.booleanOrNull?.let { return it }
        return when (value.contentOrNull?.trim()?.lowercase()) {
            "1", "true" -> true
            "0", "false" -> false
            else -> null
        }
    }

    /** 数值字段可能以字符串或小数形式出现。 */
    private fun JsonPrimitive.wholeNumber(): Long? =
        longOrNull ?: contentOrNull?.trim()?.toDoubleOrNull()?.toLong()

    private const val KEY_PREFIX = "sk-"
    private const val MAX_MODEL_ID_LENGTH = 512
    private const val HTTPS_PREFIX = "https://"
    private const val HTTP_PREFIX = "http://"
    private const val PAYMENT_SUCCESS = "success"

    private const val METHOD_STRIPE = "stripe"
    private const val METHOD_WAFFO = "waffo"
    private const val METHOD_WAFFO_PANCAKE = "waffo_pancake"
    private const val METHOD_CREEM = "creem"
    private val SLUG_PATTERN = Regex("[A-Za-z0-9_-]{1,64}")
    private val BUILT_IN_OAUTH = setOf("github", "discord", "oidc", "linuxdo", "telegram", "wechat")
}
