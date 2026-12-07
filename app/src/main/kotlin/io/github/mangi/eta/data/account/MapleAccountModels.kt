package io.github.mangi.eta.data.account

import java.util.Locale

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
    /** 登录或注册是否需要人机验证；为 true 时应用内无法直接完成，需要走网页。 */
    val humanVerificationRequired: Boolean,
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

/** 渠道分组：决定可用模型与计费倍率。 */
data class MapleAccountGroup(
    val name: String,
    val description: String,
    val ratio: Double,
)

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
    ) : MapleAccountState
}

enum class MapleFailureKind {
    /** 网络不可达、超时、TLS 失败。 */
    Network,

    /** 会话失效或凭据错误，需要重新登录。 */
    Unauthorized,

    /** 服务端明确拒绝（参数错误、额度不足、兑换码无效等），[MapleResult.Failure.message] 为服务端原文。 */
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
    ) : MapleResult<Nothing>
}

sealed interface MapleSignInResult {
    data object Success : MapleSignInResult

    /** 账户开启了两步验证，需继续调用 [MapleAccountRepository.submitTwoFactorCode]。 */
    data object TwoFactorRequired : MapleSignInResult

    data class Failure(val kind: MapleFailureKind, val message: String) : MapleSignInResult
}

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
