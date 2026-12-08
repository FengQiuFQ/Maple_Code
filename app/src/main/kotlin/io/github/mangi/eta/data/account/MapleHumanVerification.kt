package io.github.mangi.eta.data.account

import io.github.mangi.eta.core.MapleBrand
import java.net.URI
import java.security.SecureRandom
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class MapleHumanVerificationScope(val wireValue: String) {
    Login("login"), Register("register"), Email("email"), CheckIn("checkin"),
}

/** 单次请求的验证结果，只在内存中传给账户接口。 */
data class MapleHumanVerificationTokens(
    val turnstileToken: String = "",
    val capToken: String = "",
    val attestationToken: String = "",
) {
    init {
        require(validHumanToken(turnstileToken) && validHumanToken(capToken) && validHumanToken(attestationToken))
        require(attestationToken.isEmpty() || (turnstileToken.isEmpty() && capToken.isEmpty()))
    }

    override fun toString(): String = "MapleHumanVerificationTokens(redacted)"
}

data class MapleHumanVerificationRequest(
    val nonce: String,
    val scope: MapleHumanVerificationScope,
    val turnstileRequired: Boolean,
    val capRequired: Boolean,
    val createdAtMillis: Long,
    val background: Boolean = false,
)

sealed interface MapleHumanVerificationResult {
    data class Verified(val tokens: MapleHumanVerificationTokens) : MapleHumanVerificationResult
    data object InteractionRequired : MapleHumanVerificationResult
    data object Invalid : MapleHumanVerificationResult
    data object Expired : MapleHumanVerificationResult
    data class Failed(val code: String) : MapleHumanVerificationResult
}

/** 固定站点的验证页协议；不向网页暴露账户、口令或本机会话。 */
object MapleHumanVerification {
    const val MAX_AGE_MILLIS = 120_000L
    private const val MAX_MESSAGE_BYTES = 32_768
    private const val PATH = "/app/human-check"
    private val noncePattern = Regex("[A-Za-z0-9_-]{43}")
    private val origin = requireNotNull(MapleBrand.ACCOUNT_BASE_URL.toHttpUrl().resolve("/"))

    fun createRequest(
        status: MapleServiceStatus,
        scope: MapleHumanVerificationScope,
        clock: () -> Long = System::currentTimeMillis,
        nonceFactory: () -> String = ::newNonce,
        background: Boolean = false,
    ): MapleHumanVerificationRequest = MapleHumanVerificationRequest(
        nonce = nonceFactory().also { require(noncePattern.matches(it)) },
        scope = scope,
        // 旧快照只有聚合开关时不接受空验证；动作开始前应读取最新公开配置。
        turnstileRequired = status.turnstileEnabled || (status.humanVerificationRequired && !status.capEnabled),
        capRequired = status.capEnabled,
        createdAtMillis = clock(),
        background = background,
    )

    fun verificationUrl(request: MapleHumanVerificationRequest): String {
        require(noncePattern.matches(request.nonce))
        return origin.newBuilder().encodedPath(PATH)
            .addQueryParameter("scope", request.scope.wireValue)
            .addQueryParameter("nonce", request.nonce)
            .apply { if (request.background) addQueryParameter("presentation", "background") }
            .build().toString()
    }

    fun isExpired(request: MapleHumanVerificationRequest, nowMillis: Long = System.currentTimeMillis()): Boolean =
        nowMillis < request.createdAtMillis || nowMillis - request.createdAtMillis >= MAX_AGE_MILLIS

    fun parseMessage(
        request: MapleHumanVerificationRequest,
        sourceOrigin: String,
        isMainFrame: Boolean,
        message: String,
        clock: () -> Long = System::currentTimeMillis,
    ): MapleHumanVerificationResult {
        val source = sourceOrigin.toHttpUrlOrNull()
        val sourceUri = runCatching { URI(sourceOrigin) }.getOrNull()
        if (!isMainFrame || source == null || sourceUri == null || sourceUri.rawUserInfo != null ||
            !source.isHttps || source.host != origin.host ||
            source.port != origin.port || source.username.isNotEmpty() || source.password.isNotEmpty() ||
            source.encodedPath != "/" || source.query != null || source.fragment != null ||
            !noncePattern.matches(request.nonce) || message.length > MAX_MESSAGE_BYTES ||
            message.toByteArray(Charsets.UTF_8).size > MAX_MESSAGE_BYTES
        ) return MapleHumanVerificationResult.Invalid
        val payload = runCatching { Json.parseToJsonElement(message) as? JsonObject }.getOrNull()
            ?: return MapleHumanVerificationResult.Invalid
        fun text(key: String): String? = (payload[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        fun hasTerminalShape(keys: Set<String>): Boolean = payload.keys == keys ||
            (payload.keys == keys + setOf("turnstile_token", "cap_token") &&
                text("turnstile_token") == "" && text("cap_token") == "")
        val version = payload["version"] as? JsonPrimitive
        if (version == null || version.isString || version.content != "1" ||
            text("nonce") != request.nonce || text("scope") != request.scope.wireValue
        ) return MapleHumanVerificationResult.Invalid
        val result = when (text("type")) {
            "maple.human.interaction" -> {
                if (payload.keys != setOf("type", "version", "nonce", "scope")) return MapleHumanVerificationResult.Invalid
                MapleHumanVerificationResult.InteractionRequired
            }
            "maple.human.verified" -> {
                if (payload.keys != setOf("type", "version", "nonce", "scope", "turnstile_token", "cap_token")) {
                    return MapleHumanVerificationResult.Invalid
                }
                val turnstile = text("turnstile_token") ?: return MapleHumanVerificationResult.Invalid
                val cap = text("cap_token") ?: return MapleHumanVerificationResult.Invalid
                if (!validHumanToken(turnstile) || !validHumanToken(cap) ||
                    (request.turnstileRequired && turnstile.isEmpty()) || (request.capRequired && cap.isEmpty())
                ) return MapleHumanVerificationResult.Invalid
                MapleHumanVerificationResult.Verified(MapleHumanVerificationTokens(turnstile, cap))
            }
            "maple.human.expired" -> {
                if (!hasTerminalShape(setOf("type", "version", "nonce", "scope"))) return MapleHumanVerificationResult.Invalid
                MapleHumanVerificationResult.Expired
            }
            "maple.human.error" -> {
                val code = text("code") ?: return MapleHumanVerificationResult.Invalid
                if (!hasTerminalShape(setOf("type", "version", "nonce", "scope", "code")) ||
                    !Regex("[a-z][a-z0-9_]{0,63}").matches(code)
                ) return MapleHumanVerificationResult.Invalid
                MapleHumanVerificationResult.Failed(code)
            }
            else -> MapleHumanVerificationResult.Invalid
        }
        return if (result != MapleHumanVerificationResult.Invalid && isExpired(request, clock())) {
            MapleHumanVerificationResult.Expired
        } else result
    }

    private fun newNonce(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(
        ByteArray(32).also { SecureRandom().nextBytes(it) },
    )
}

private fun validHumanToken(token: String): Boolean = token.length <= 8_192 && token.all { it.code in 0x21..0x7e }
