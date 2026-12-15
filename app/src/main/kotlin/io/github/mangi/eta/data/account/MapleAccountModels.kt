package io.github.mangi.eta.data.account

import java.util.Locale

/** 非凭据的登录身份；每次重新登录都会改变 [generation]，同一会话续期保持不变。 */
data class MapleSessionIdentity(val accountId: Long, val generation: Long)

/** 发放本机推理密钥前需要完成的账户验证，不包含口令或凭据。 */
enum class MapleInferencePurpose { CHAT, IMAGE }

data class MapleInferenceVerification(
    val methods: List<String>,
    val submitting: Boolean = false,
    val error: String? = null,
    val browser: MapleTokenBrowserState = MapleTokenBrowserState.Idle,
    val recoveryReason: String? = null,
    val interactive: Boolean = false,
    val purpose: MapleInferencePurpose = MapleInferencePurpose.CHAT,
)

/*
 * Maple_AI 账户层对界面公开的类型。
 *
 * 账户层分两份凭据，互不混用：
 * - 账户会话：登录后由 Maple_AI 签发，只用于账户接口（用户信息、余额、分组、密钥管理、兑换、用量）。
 * - 推理密钥：账户层在服务端查找或创建的 API Key，写入模型服务商后由 Agent 推理链路使用。
 * 界面只读这里的状态并调用 [MapleAccountRepository]，不接触任何一份凭据的明文。
 */

/** 账户用户信息。额度字段是服务端原始单位，展示时用 [MapleQuotaFormat]。 */
data class MapleAccountUser(
    val id: Long,
    val username: String,
    val displayName: String,
    val email: String,
    val group: String,
    /** 剩余额度。 */
    val quota: Long,
    /** 累计已用额度。 */
    val usedQuota: Long,
    /** 累计请求次数。 */
    val requestCount: Long,
)

/** 服务端公开配置中客户端需要的部分（来自服务状态接口）。 */
data class MapleServiceStatus(
    val systemName: String,
    /** 多少原始额度折合 1 个展示货币单位。 */
    val quotaPerUnit: Double,
    /** 是否按货币展示；否则展示原始额度。 */
    val displayInCurrency: Boolean,
    /** 展示货币符号。 */
    val currencySymbol: String,
    /** 展示货币相对基准单位的汇率。 */
    val exchangeRate: Double,
    val passwordLoginEnabled: Boolean,
    val registerEnabled: Boolean,
    /** 注册是否需要邮箱验证码。 */
    val emailVerificationRequired: Boolean,
    val checkInEnabled: Boolean,
    /** 登录、注册或发验证码前是否需要完成应用内人机验证。 */
    val humanVerificationRequired: Boolean,
    /** 新密钥默认使用 auto 分组；为 true 且账户可用 auto 时，登录后的推理接入默认选它。 */
    val defaultUseAutoGroup: Boolean = false,
    /** 密码登录需先取服务端公钥加密口令再提交。 */
    val passwordLoginEncryptionEnabled: Boolean = false,
    /** 服务端开启、且能在应用内网页完成的第三方登录；为空表示只有账号口令登录。 */
    val oauthProviders: List<MapleOAuthProvider> = emptyList(),
    /**
     * 服务端配置的站点地址（server_address）。第三方登录的回调页挂在这个站点上，
     * 为空时退回 Maple_AI 账户站点。
     */
    val serverAddress: String = "",
    val turnstileEnabled: Boolean = false,
    val capEnabled: Boolean = false,
    val androidAttestationEnabled: Boolean = false,
) {
    companion object {
        /** 服务状态尚未取到时用于格式化的缺省值，与 Maple_AI 当前配置一致。 */
        val Default = MapleServiceStatus(
            systemName = "Maple_AI",
            quotaPerUnit = 500_000.0,
            displayInCurrency = true,
            currencySymbol = "$",
            exchangeRate = 1.0,
            passwordLoginEnabled = true,
            registerEnabled = true,
            emailVerificationRequired = true,
            checkInEnabled = false,
            humanVerificationRequired = false,
        )
    }
}

/** 分组：决定可用模型与计费倍率。 */
data class MapleAccountGroup(
    /** 请求与密钥绑定使用的稳定标识，和展示名分别保存。 */
    val name: String,
    val description: String,
    val ratio: Double,
    /**
     * 服务端按可用性在多个分组间自动路由（auto 分组），倍率随实际命中的分组变化。
     * 此时服务端给的倍率是文字而非数值，[ratio] 置为 1.0，界面应展示“自动”而不是倍率。
     */
    val automatic: Boolean = false,
    val label: String = "",
    /** 服务端声明的展示分类；缺失或未知时按模型家族兼容归类。 */
    val platform: String = "",
) {
    val displayName: String get() = label.ifBlank { name }
}

/** 推理接入的当前状态：密钥已写入哪个服务商、同步了多少模型。 */
data class MapleModelConnection(
    val providerId: String,
    val group: String,
    /** 服务端密钥名称，便于在控制台对应。 */
    val tokenName: String,
    /** 脱敏后的密钥，仅用于展示。 */
    val maskedKey: String,
    val modelCount: Int,
    val syncedAtMillis: Long,
)

sealed interface MapleAccountState {
    /** 正在读取本机保存的会话。 */
    data object Restoring : MapleAccountState

    data object SignedOut : MapleAccountState

    data class SignedIn(
        val user: MapleAccountUser,
        val status: MapleServiceStatus,
        val groups: List<MapleAccountGroup>,
        val selectedGroup: String,
        /** 推理接入；为 null 表示尚未完成自动接入。 */
        val connection: MapleModelConnection?,
        /** 最近一次自动接入失败的原因；成功后清空。 */
        val connectionError: String?,
        /** 正在向服务端刷新用户信息或同步模型。 */
        val refreshing: Boolean,
        /** 最近一次刷新失败的原因；界面保留旧数据并展示它。 */
        val refreshError: String?,
        val inferenceVerification: MapleInferenceVerification? = null,
        /**
         * 刚登录、还没选择想用的模型与分组。此时还没有创建推理密钥，
         * 界面引导用户选择后调用 [MapleAccountRepository.confirmModelChoice]。
         */
        val awaitingChoice: Boolean = false,
        /** 本次进程中完成的生图接入回执；与聊天连接分开。 */
        val imageConnection: MapleModelConnection? = null,
        val imageConnectionError: String? = null,
    ) : MapleAccountState {
        fun groupDisplayName(name: String): String = groups.firstOrNull { it.name == name }?.displayName ?: name
    }
}

enum class MapleFailureKind {
    /** 网络不可达、超时、TLS 失败。 */
    Network,

    /** 会话失效或凭据错误，需要重新登录。 */
    Unauthorized,

    /** 服务端明确拒绝（参数错误、额度不足、兑换码无效等），[MapleResult.Failure.message] 为可展示的原因。 */
    Rejected,

    /** 服务端 5xx 或返回了无法解析的内容。 */
    Server,
}

sealed interface MapleResult<out T> {
    data class Success<T>(val value: T) : MapleResult<T>

    data class Failure(
        val kind: MapleFailureKind,
        /** 可直接展示的失败原因。 */
        val message: String,
        /** 下单已创建但支付页未就绪时，保留原订单用于认证核对。 */
        val paymentOrderId: String? = null,
    ) : MapleResult<Nothing>
}

sealed interface MapleSignInResult {
    data object Success : MapleSignInResult

    /** 账户开启了两步验证，需继续调用 [MapleAccountRepository.submitTwoFactorCode]。 */
    data object TwoFactorRequired : MapleSignInResult

    data class Failure(val kind: MapleFailureKind, val message: String) : MapleSignInResult
}

internal const val MAPLE_EMAIL_CODE_LENGTH = 6

internal fun isMapleEmailVerificationCode(code: CharSequence): Boolean =
    code.length == MAPLE_EMAIL_CODE_LENGTH && code.all { it in '0'..'9' }

data class MapleRegisterRequest(
    val username: String,
    val password: String,
    val email: String,
    val verificationCode: String,
    /** 邀请码，可空。 */
    val inviteCode: String = "",
)

enum class MapleUsageType { TopUp, Consume, Manage, System, Error, Other }

/** 一条用量或账务记录。 */
data class MapleUsageLog(
    val id: Long,
    val createdAtSeconds: Long,
    val type: MapleUsageType,
    val modelName: String,
    val tokenName: String,
    val group: String,
    val promptTokens: Long,
    val completionTokens: Long,
    /** 本条消耗或到账的额度。 */
    val quota: Long,
    /** 请求耗时，秒。 */
    val durationSeconds: Int,
    val stream: Boolean,
    /** 服务端备注原文。 */
    val content: String,
)

data class MapleUsagePage(
    val items: List<MapleUsageLog>,
    /** 从 1 开始。 */
    val page: Int,
    val pageSize: Int,
    val total: Int,
) {
    val hasMore: Boolean get() = page * pageSize < total
}

data class MapleCheckInStatus(
    val checkedInToday: Boolean,
    /** 累计签到天数。 */
    val totalDays: Int,
    /** 累计签到获得的额度。 */
    val totalQuota: Long,
)

/**
 * 一种第三方登录方式，来自服务状态。
 *
 * 授权页地址与参数照服务端网页前端的拼法：GitHub 与 LinuxDO 的回调地址登记在提供方后台，
 * 请求里不带 redirect_uri；其余提供方带上站点下的 /oauth/{id}。
 */
data class MapleOAuthProvider(
    /** 服务端路由里的提供方标识：github、discord、oidc、linuxdo，或自定义提供方的 slug。 */
    val id: String,
    /** 按钮上的名称：自定义提供方与 OIDC 用服务端给出的名称。 */
    val name: String,
    val clientId: String,
    /** 授权页地址，不含查询参数。 */
    val authorizationEndpoint: String,
    /** 授权范围原文；为空时不带 scope 参数。 */
    val scope: String,
    /** 是否在授权请求里带 redirect_uri。 */
    val sendsRedirectUri: Boolean,
)

/**
 * 一次进行中的第三方登录：应用内网页加载 [authorizeUrl]，导航到 [callbackPrefix]
 * 开头的地址时拦下，交给 [MapleAccountRepository.completeOAuthSignIn]。
 */
data class MapleOAuthRequest(
    val providerId: String,
    val providerName: String,
    val authorizeUrl: String,
    /** 服务端签发的 state，回调里必须原样带回。 */
    val state: String,
    /** 回调页所在的站点（Maple_AI 账户站点与服务端配置的站点地址），只含主机名。 */
    val callbackHosts: Set<String>,
    /** 回调页路径：/oauth/{providerId}。 */
    val callbackPath: String,
    /** 允许在网页里打开的主机后缀：提供方授权页所在的站点。 */
    val allowedHostSuffixes: Set<String>,
    /** state 过期时间（秒）；0 表示服务端没有给出。 */
    val expiresAtSeconds: Long,
) {
    override fun toString(): String = "MapleOAuthRequest(provider=$providerId, redacted)"
}

/** 第三方登录网页里一次主框架导航的处理方式。 */
enum class MapleOAuthNavigation {
    /** 回到 Maple_AI 站点的回调：拦下，不在网页里加载，交给账户层换会话。 */
    Callback,

    /** 授权页所在站点内的 https 页面：照常加载。 */
    Allowed,

    /** 登录流程之外的地址：拦下并告诉用户被拦的站点。 */
    Blocked,
}

/** 在线充值方式的类别：决定报价、下单走哪组接口，以及支付页怎么打开。 */
enum class MapleTopUpKind {
    /** 易支付类网关：下单返回表单参数，需要 POST 到网关地址。 */
    Epay,
    Stripe,
    Waffo,
    WaffoPancake,
}

/** 一种在线充值方式。 */
data class MapleTopUpMethod(
    /** 服务端支付方式标识（alipay、wxpay、stripe…），下单时原样带回。 */
    val type: String,
    /** 服务端配置的名称，原样展示。 */
    val name: String,
    val kind: MapleTopUpKind,
    /** 这一方式的最低充值数量（与输入框同一单位）。 */
    val minAmount: Long,
    /** Waffo 支付方式在服务端列表里的下标；为 null 时由网关自动选择。 */
    val waffoIndex: Int? = null,
) {
    /** 界面与保存选择时用的稳定标识。 */
    val key: String get() = if (waffoIndex != null) "$type#$waffoIndex" else type
}

/** 固定价格的充值商品（按商品下单，不按数量）。 */
data class MapleTopUpProduct(
    val productId: String,
    val name: String,
    val price: Double,
    val currency: String,
    /** 到账额度（原始单位）。 */
    val quota: Long,
)

/** 预设充值数量与折扣（1.0 表示不打折）。 */
data class MapleTopUpPreset(val amount: Long, val discount: Double = 1.0)

/** 充值页需要的服务端配置。 */
data class MapleTopUpInfo(
    val methods: List<MapleTopUpMethod>,
    val products: List<MapleTopUpProduct>,
    /** 全局最低充值数量（与输入框同一单位）。 */
    val minAmount: Long,
    val presets: List<MapleTopUpPreset>,
    /** 服务端是否接受兑换码（enable_redemption）。 */
    val redemptionEnabled: Boolean,
    /** 服务端配置的外部充值链接；为空表示没有。 */
    val topUpLink: String,
    /** 充值数量是否按原始额度（TOKENS 展示）计；否则按货币单位计。 */
    val amountInTokens: Boolean,
    /** 非预设金额的上限；为空时由服务端下单校验。 */
    val customAmountMax: Long? = null,
) {
    /** 服务端开启了至少一种在线充值。 */
    val onlineAvailable: Boolean get() = methods.isNotEmpty() || products.isNotEmpty()

    fun allowsAmount(method: MapleTopUpMethod, amount: Long): Boolean =
        amount > 0 && amount >= method.minAmount &&
            (customAmountMax == null || amount <= customAmountMax || presets.any { it.amount == amount })
}

/** 下单结果：支付页的打开方式。 */
sealed interface MapleTopUpPayment {
    /** 云端本次订单的原生支付资料；二维码内容与支付链接不从网页提取。 */
    data class Native(
        val orderId: String,
        val amount: String,
        val currency: String,
        val paymentUrl: String? = null,
        val qrCode: String? = null,
        val transfer: MapleTopUpTransfer? = null,
        val expiresAtSeconds: Long = 0,
    ) : MapleTopUpPayment {
        override fun toString(): String = "NativePayment(redacted)"
    }

    /** 直接打开的支付页地址。 */
    data class OpenUrl(val url: String) : MapleTopUpPayment

    /** 需要把 [fields] 以表单 POST 到 [url] 的网关。 */
    data class SubmitForm(val url: String, val fields: Map<String, String>) : MapleTopUpPayment {
        override fun toString(): String = "SubmitForm(redacted)"
    }
}

data class MapleTopUpTransfer(val amount: String, val network: String, val address: String, val expiresAtSeconds: Long) {
    override fun toString(): String = "MapleTopUpTransfer(redacted)"
}

enum class MapleTopUpStatus { Pending, Success, Failed, Expired, Unknown }

/** 一笔充值订单。 */
data class MapleTopUpOrder(
    val id: Long,
    val tradeNo: String,
    /** 充值数量（与输入框同一单位）。 */
    val amount: Long,
    /** 实付金额，服务端原值。 */
    val money: Double,
    val paymentMethod: String,
    val createdAtSeconds: Long,
    /** 0 表示尚未完成。 */
    val completedAtSeconds: Long,
    val status: MapleTopUpStatus,
    /** 服务端状态原文，状态无法识别时展示它。 */
    val rawStatus: String,
)

data class MapleTopUpOrderPage(
    val items: List<MapleTopUpOrder>,
    val page: Int,
    val pageSize: Int,
    val total: Int,
) {
    val hasMore: Boolean get() = page * pageSize < total
}

/** 额度的展示格式化：按服务端配置换算为货币或保留原始额度。 */
object MapleQuotaFormat {
    fun format(quota: Long, status: MapleServiceStatus = MapleServiceStatus.Default): String {
        if (!status.displayInCurrency || status.quotaPerUnit <= 0.0) {
            return String.format(Locale.US, "%,d", quota)
        }
        val amount = quota / status.quotaPerUnit * status.exchangeRate
        val digits = if (kotlin.math.abs(amount) < 1.0 && amount != 0.0) 4 else 2
        return status.currencySymbol + String.format(Locale.US, "%,.${digits}f", amount)
    }
}
