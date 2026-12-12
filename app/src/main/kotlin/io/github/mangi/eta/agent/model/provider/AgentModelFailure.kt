package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand
import org.json.JSONObject
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.ProtocolException
import java.net.SocketException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLProtocolException

/**
 * Provider 边界只分类失败；重试预算与上下文由 Loop 持有。
 *
 * 本地摘要用于分类；[displayMessage] 另外提供错误码与服务端诊断，供重试及最终错误卡片显示。
 */
internal class AgentModelFailure(
    val code: String,
    val retryable: Boolean,
    message: String,
    cause: Throwable? = null,
    /** 服务端用 Retry-After 指定的最短等待时间，已截到上限。 */
    val retryAfterMs: Long? = null,
    /** 账户余额不足：充值或换用 Maple_AI 就能继续，界面据此提示。 */
    val balanceExhausted: Boolean = false,
    /** API Key 自身的额度用完：充值不一定解除这个 Key 的限额，界面只给出原因，不提示充值。 */
    val keyQuotaExhausted: Boolean = false,
    val details: String = "",
    val showErrorCode: Boolean = true,
) : IllegalStateException(message, cause) {
    val displayMessage: String
        get() = listOfNotNull(
            redactDetails(message.orEmpty()),
            if (showErrorCode) AppStrings.get(R.string.model_error_code, "错误码：%1\$s", code) else null,
            details,
        ).filter { it.isNotBlank() }.joinToString("\n\n")

    /** 请求凭据只用于去除错误回显中的对应值，不进入事件或消息。 */
    fun withoutSecrets(config: AgentModelClient.ModelConfig): AgentModelFailure = withoutSecrets(
        listOf(config.apiKey) + config.customHeaders.filter { header ->
            val name = header.name.lowercase(Locale.ROOT)
            name == "authorization" || name == "cookie" || "key" in name || "token" in name || "secret" in name
        }.map { it.value },
    )

    fun withoutSecrets(secrets: Collection<String>): AgentModelFailure {
        fun redact(text: String): String = secrets.filter { it.isNotBlank() }.distinct()
            .sortedByDescending { it.length }.fold(text) { value, secret -> value.replace(secret, "[redacted]") }
        val summary = redact(message.orEmpty())
        val diagnostic = redact(details)
        return if (summary == message && diagnostic == details) this else copy(summary, diagnostic)
    }

    private fun withResponse(
        providerId: String,
        status: Int?,
        error: JSONObject?,
        response: JSONObject? = null,
        body: String = "",
    ): AgentModelFailure {
        if (providerId != MapleBrand.PROVIDER_ID) {
            return copy(message.orEmpty(), responseDetails(status, error, response, body))
        }
        // 先完成协议分类，再替换展示内容；重试、切换密钥及充值入口都沿用原判断。
        val presentation = MapleInferenceErrors.describe(this, status, error, response, body)
        return copy(presentation.summary, redactDetails(presentation.details), showErrorCode = false)
    }

    private fun copy(
        summary: String,
        diagnostic: String,
        showErrorCode: Boolean = this.showErrorCode,
    ): AgentModelFailure = AgentModelFailure(
        code, retryable, summary, cause, retryAfterMs, balanceExhausted, keyQuotaExhausted, diagnostic, showErrorCode,
    )

    companion object {
        private val transientStatus = setOf(408, 429, 500, 502, 503, 504, 524, 529)
        private val permanentCodes = setOf(
            "insufficient_quota", "quota_exceeded", "billing_error", "usage_limit_reached",
            // 账户余额或密钥额度不足（Maple_AI 等 OpenAI 兼容服务的错误码）。
            "insufficient_user_quota", "pre_consume_token_quota_failed",
        )

        /** 模型服务暂时繁忙，稍后即可恢复。 */
        private val serviceBusyCodes = setOf(
            "get_channel_failed", "channel:no_available_key",
        )

        /** 模型服务这次没能完成请求，属于一次性故障。 */
        private val serviceFailedCodes = setOf(
            "do_request_failed", "bad_response_status_code", "bad_response", "bad_response_body",
            "read_response_body_failed", "empty_response", "channel:response_time_exceeded",
        )

        /** 模型服务按策略拒绝本次请求，重试不会改变结果。 */
        private val requestRejectedCodes = setOf(
            "access_denied", "prompt_blocked", "sensitive_words_detected", "request_rejected", "response_rejected",
        )

        private val transientCodes = setOf(
            "rate_limit_exceeded", "rate_limit_error", "overloaded_error", "server_error",
            "api_error", "internal_error", "provider_unavailable", "service_unavailable",
            "RESOURCE_EXHAUSTED", "UNAVAILABLE", "INTERNAL", "DEADLINE_EXCEEDED",
        ) + serviceBusyCodes + serviceFailedCodes

        private val invalidApiKeyReasons = setOf("API_KEY_INVALID", "API_KEY_EXPIRED")

        /** Retry-After 最多遵守一分钟，避免一次失败把运行挂起过久。 */
        const val MAX_RETRY_AFTER_MS = 60_000L

        fun http(
            status: Int,
            body: String,
            includeParameterDetails: Boolean = false,
            retryAfter: String? = null,
            providerId: String = "",
        ): AgentModelFailure {
            val response = try {
                JSONObject(body)
            } catch (_: org.json.JSONException) {
                null
            }
            val error = response?.optJSONObject("error") ?: response?.takeIf {
                listOf("code", "message", "status", "details").any(it::has)
            }
            return classifyHttp(status, body, error, includeParameterDetails, retryAfter)
                .withResponse(providerId, status, error, response, body)
        }

        private fun classifyHttp(
            status: Int,
            body: String,
            error: JSONObject?,
            includeParameterDetails: Boolean,
            retryAfter: String?,
        ): AgentModelFailure {
            if (isCyberBlock(error)) return cyberBlocked(null)
            // 保留 HTTP_<状态码>：多 Key 轮换按它判断。
            quotaKind(status, error)?.let { return quotaFailure(it, "HTTP_$status") }
            authenticationFailure(error)?.let { return it }
            if (isContextOverflow(error)) return AgentModelFailure(
                "CONTEXT_OVERFLOW",
                false,
                AppStrings.get(R.string.model_err_context_overflow, "模型上下文超过容量限制。"),
            )
            val permanent = isPermanent(error, body)
            if (status == 400 && includeParameterDetails && !permanent) {
                ProviderParameterDiagnostics.describe(error)?.let { details ->
                    return AgentModelFailure(
                        "HTTP_400",
                        false,
                        AppStrings.get(
                            R.string.model_err_http_400_details,
                            "模型请求参数无效（HTTP 400；%1\$s），请检查模型配置。",
                            details,
                        ),
                    )
                }
            }
            val waitMs = parseRetryAfter(retryAfter)
            if (!permanent) serviceFailure(status, error, waitMs)?.let { return it }
            return AgentModelFailure(
                code = "HTTP_$status",
                retryable = status in transientStatus && !permanent,
                message = if (permanent) {
                    AppStrings.get(
                        R.string.model_err_http_quota,
                        "模型接口额度或计费受限（HTTP %1\$d），请检查服务商账户。",
                        status,
                    )
                } else when (status) {
                    400 -> AppStrings.get(R.string.model_err_http_400, "模型请求参数无效（HTTP 400），请检查模型配置。")
                    401 -> AppStrings.get(R.string.model_err_http_401, "模型接口认证失败（HTTP 401），请检查 API Key。")
                    403 -> AppStrings.get(R.string.model_err_http_403, "模型接口拒绝访问（HTTP 403），请检查账户与模型权限。")
                    404 -> AppStrings.get(R.string.model_err_http_404, "模型接口或模型不存在（HTTP 404），请检查接口地址与模型名称。")
                    429 -> AppStrings.get(R.string.model_err_http_429, "模型接口暂时限流（HTTP 429）。")
                    else -> AppStrings.get(R.string.model_err_http_other, "模型接口返回 HTTP %1\$d", status)
                },
                retryAfterMs = waitMs,
            )
        }

        /** 额度类失败的性质，见 [quotaKind]。 */
        internal enum class QuotaKind { Balance, KeyQuota }

        /**
         * 区分账户余额不足与 API Key 自身额度用完：前者充值（或换用 Maple_AI）即可继续，
         * 后者充值到账也不一定解除这个 Key 的限额。只认下面这些明确的信号，
         * 限流、权限不足等其他 401/403/429 不归入，避免把不同问题都引导成充值。
         *
         * - Maple_AI 两类都返回 403 + `INSUFFICIENT_BALANCE`（type 为 `insufficient_quota`），
         *   Key 预扣不足时说明文字是 `token quota insufficient`，据此区分；说明文字只用于判断，不进入文案。
         * - Key 在鉴权阶段已耗尽：401 + `insufficient_quota`（type 为 `authentication_error`）。
         * - 兼容 `insufficient_user_quota`（账户）、`pre_consume_token_quota_failed`（Key）、
         *   `insufficient_quota`（账户）与 HTTP 402；错误码不区分大小写。
         * - 流式错误没有 HTTP 状态（[status] 为 null）：Chat Completions 传 `error` 对象，
         *   Responses 的 `error` 事件传事件本身（顶层 `code`）。
         * - Claude 原生 /v1/messages 的 `permission_error` 通过 `INSUFFICIENT_BALANCE` 分类。
         * - Gemini 保留数值 403，从 Maple_AI 的标准 ErrorInfo 读取余额标记；普通权限和限流沿用原分类。
         */
        internal fun quotaKind(status: Int?, error: JSONObject?): QuotaKind? {
            val code = error?.wireString("code").orEmpty()
            val type = error?.wireString("type").orEmpty()
            val message = error?.optString("message").orEmpty()
            return when {
                code == "insufficient_quota" && (status == HTTP_UNAUTHORIZED || type == "authentication_error") ->
                    QuotaKind.KeyQuota
                code in keyQuotaCodes -> QuotaKind.KeyQuota
                code in balanceCodes || (code.isEmpty() && type in balanceCodes) || isGeminiBalanceError(status, error) ->
                    if (keyQuotaMessage.containsMatchIn(message)) QuotaKind.KeyQuota else QuotaKind.Balance
                status == HTTP_PAYMENT_REQUIRED || code == HTTP_PAYMENT_REQUIRED.toString() -> QuotaKind.Balance
                code.isEmpty() && creditBalanceMessage.containsMatchIn(message) -> QuotaKind.Balance
                else -> null
            }
        }

        private fun isGeminiBalanceError(status: Int?, error: JSONObject?): Boolean {
            if (error == null || (status != null && status != 403) || error.wireString("code") != "403" ||
                error.wireString("status") != "permission_denied"
            ) return false
            val details = error.optJSONArray("details") ?: return false
            return (0 until details.length()).any { index ->
                val detail = details.optJSONObject(index) ?: return@any false
                detail.optString("@type") == "type.googleapis.com/google.rpc.ErrorInfo" &&
                    detail.wireString("reason") == "insufficient_balance" && detail.wireString("domain") == "mapleai.dev"
            }
        }

        private fun quotaFailure(kind: QuotaKind, code: String): AgentModelFailure {
            val balance = kind == QuotaKind.Balance
            return AgentModelFailure(
                code = code,
                retryable = false,
                message = if (balance) {
                    AppStrings.get(R.string.maple_balance_err_balance, "模型服务余额不足，充值后点重试即可继续。")
                } else {
                    AppStrings.get(R.string.maple_balance_err_key_quota, "当前 API Key 的额度已用完，调高这个 Key 的额度或换一个 Key 后重试。")
                },
                balanceExhausted = balance,
                keyQuotaExhausted = !balance,
            )
        }

        /** 错误码统一成小写比较；JSON null 视为没有。 */
        private fun JSONObject.wireString(key: String): String =
            opt(key)?.takeUnless { it == JSONObject.NULL }?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()

        private val balanceCodes = setOf("insufficient_balance", "insufficient_user_quota", "insufficient_quota")
        private val keyQuotaCodes = setOf("pre_consume_token_quota_failed")
        private val keyQuotaMessage = Regex("(?i)token quota|令牌额度|令牌額度")

        /** Anthropic 官方接口的余额不足说明（400 + invalid_request_error，没有错误码）。 */
        private val creditBalanceMessage = Regex("(?i)credit balance is too low")

        private const val HTTP_UNAUTHORIZED = 401

        /** HTTP 402：服务商要求付费，按余额不足处理。 */
        private const val HTTP_PAYMENT_REQUIRED = 402

        /**
         * OpenAI 兼容服务（Maple_AI 等）用 `error.code` 标出失败性质。只认固定白名单里的错误码，
         * 换成本地摘要；原始错误码与服务端说明由独立诊断字段保留。
         */
        private fun serviceFailure(status: Int, error: JSONObject?, waitMs: Long?): AgentModelFailure? {
            val code = error?.optString("code").orEmpty()
            if (code.isEmpty()) return null
            val serverSide = status >= 500 || status in transientStatus
            return when (code) {
                "model_not_found" -> AgentModelFailure(
                    "MODEL_NOT_AVAILABLE",
                    false,
                    AppStrings.get(
                        R.string.model_err_model_unavailable,
                        "当前密钥或分组下没有这个模型，请换一个模型或切换分组。",
                    ),
                )
                in serviceBusyCodes -> AgentModelFailure(
                    "MODEL_SERVICE_BUSY",
                    serverSide,
                    AppStrings.get(R.string.model_err_service_busy, "模型服务暂时繁忙。"),
                    retryAfterMs = waitMs,
                )
                in serviceFailedCodes -> AgentModelFailure(
                    "MODEL_SERVICE_FAILED",
                    serverSide,
                    AppStrings.get(R.string.model_err_service_failed, "模型服务这次没有完成请求。"),
                    retryAfterMs = waitMs,
                )
                in requestRejectedCodes -> AgentModelFailure(
                    "MODEL_REQUEST_REJECTED",
                    false,
                    AppStrings.get(R.string.model_err_request_rejected, "模型服务拒绝了这次请求。"),
                )
                else -> null
            }
        }

        /**
         * 服务商的网络安全（Cyber）策略拦截了提示词。重试只会重复触发，并可能让服务商封禁当前对话，
         * 所以一律不重试。
         */
        fun cyberBlocked(explanation: String?): AgentModelFailure = AgentModelFailure(
            CYBER_BLOCKED,
            false,
            if (explanation.isNullOrBlank()) {
                AppStrings.get(R.string.model_err_cyber_blocked, "提示词触发服务商 Cyber，当前对话或已被封禁。")
            } else {
                AppStrings.get(
                    R.string.model_err_cyber_blocked_detail,
                    "提示词触发服务商 Cyber，当前对话或已被封禁。服务商说明：%1\$s",
                    explanation.trim(),
                )
            },
        )

        const val CYBER_BLOCKED = "PROVIDER_CYBER_BLOCKED"

        /** 拒答详情（stop_details）里的类别为 cyber。 */
        fun isCyberCategory(stopDetails: JSONObject?): Boolean =
            stopDetails?.optString("category").orEmpty().contains("cyber", ignoreCase = true)

        /** 错误体的 code / type / 类别带 cyber，或说明文字明确指向网络安全策略。 */
        internal fun isCyberBlock(error: JSONObject?): Boolean {
            if (error == null) return false
            val ids = listOf(
                error.optString("code"),
                error.optString("type"),
                error.optString("category"),
                error.optJSONObject("metadata")?.optString("error_type").orEmpty(),
            )
            if (ids.any { it.contains("cyber", ignoreCase = true) }) return true
            return cyberMessage.containsMatchIn(error.optString("message"))
        }

        private val cyberMessage = Regex(
            """(?i)\bcyber(security)?\b[^.]{0,80}\b(policy|policies|flagged|high-risk|safeguard|violation)\b|\b(flagged|policy)\b[^.]{0,80}\bcyber""",
        )

        /** Retry-After 支持秒数与 HTTP 日期两种写法；无法解析或不为正时忽略。 */
        internal fun parseRetryAfter(value: String?, nowMs: Long = System.currentTimeMillis()): Long? {
            val text = value?.trim().orEmpty()
            if (text.isEmpty()) return null
            val waitMs = text.toLongOrNull()?.let { it * 1_000 } ?: try {
                ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - nowMs
            } catch (_: DateTimeParseException) {
                return null
            }
            return waitMs.takeIf { it > 0 }?.coerceAtMost(MAX_RETRY_AFTER_MS)
        }

        fun stream(error: JSONObject, message: String, providerId: String = ""): AgentModelFailure =
            classifyStream(error, message).withResponse(providerId, null, error)

        private fun classifyStream(error: JSONObject, message: String): AgentModelFailure {
            if (isCyberBlock(error)) return cyberBlocked(null)
            quotaKind(null, error)?.let { return quotaFailure(it, "PROVIDER_STREAM_ERROR") }
            authenticationFailure(error)?.let { return it }
            if (isContextOverflow(error)) return AgentModelFailure(
                "CONTEXT_OVERFLOW",
                false,
                AppStrings.get(R.string.model_err_context_overflow, "模型上下文超过容量限制。"),
            )
            val codes = listOf(
                error.optString("code"),
                error.optString("type"),
                error.optString("status"),
                error.optJSONObject("metadata")?.optString("error_type").orEmpty(),
            )
            val permanent = isPermanent(error, error.optString("message"))
            return AgentModelFailure(
                code = "PROVIDER_STREAM_ERROR",
                retryable = !permanent &&
                    codes.any { it in transientCodes || it.toIntOrNull() in transientStatus },
                message = message,
            )
        }

        fun incompleteStream(message: String) = AgentModelFailure("STREAM_INCOMPLETE", true, message)

        fun transport(failure: Exception): AgentModelFailure? = when (failure) {
            is AgentModelFailure -> failure
            is InterruptedIOException -> AgentModelFailure(
                "MODEL_TIMEOUT",
                true,
                AppStrings.get(
                    R.string.model_err_timeout,
                    "模型请求等待超时（连接或写入超时，或读取响应等待超过 %1\$d 分钟）。",
                    AgentHttpClient.MODEL_READ_TIMEOUT_MS / 60_000,
                ),
                failure,
                details = transportDetails(failure),
            )
            // 证书与握手协商失败重试无用；握手或读写途中被断开属于网络抖动，可以重试。
            is SSLHandshakeException, is SSLPeerUnverifiedException, is SSLProtocolException ->
                if (isConnectionDrop(failure) && !isCertificateFailure(failure)) connectionFailure(failure) else null
            is SSLException -> if (isCertificateFailure(failure)) null else connectionFailure(failure)
            // OkHttp 用 ProtocolException 报告分块响应流中途断开（常见于移动网络与 CDN），其余协议错误不重试。
            is ProtocolException ->
                if (failure.message.orEmpty().contains("unexpected end of stream", ignoreCase = true)) {
                    connectionFailure(failure)
                } else null
            is IOException -> connectionFailure(failure)
            else -> null
        }

        private fun connectionFailure(failure: Exception) = AgentModelFailure(
            "MODEL_CONNECTION_FAILED",
            true,
            AppStrings.get(
                R.string.model_err_with_cause,
                "%1\$s（%2\$s）",
                AppStrings.get(
                    R.string.model_err_connection_failed,
                    "模型连接中断或暂时无法建立，请检查网络与服务商状态。",
                ),
                causeLabel(failure),
            ),
            failure,
            details = transportDetails(failure),
        )

        private fun responseDetails(
            status: Int?,
            error: JSONObject?,
            response: JSONObject? = null,
            body: String = "",
        ): String {
            // 只展示错误对象，不把同一响应中无关的消息、请求或模型内容带入卡片。
            val returned = if (error != null) {
                JSONObject(error.toString()).apply {
                    for (key in listOf("request_id", "requestId")) {
                        if (!has(key) && response?.isNull(key) == false) put(key, response.opt(key))
                    }
                }.toString(2)
            } else {
                response?.opt("error")?.takeUnless { it == JSONObject.NULL }?.toString() ?: body
            }
            return listOfNotNull(
                status?.let { "HTTP $it" },
                returned.trim().takeIf { it.isNotEmpty() }?.let {
                    AppStrings.get(R.string.model_error_response, "返回信息：\n%1\$s", redactDetails(it))
                },
            ).joinToString("\n\n")
        }

        private fun transportDetails(failure: Throwable): String = AppStrings.get(
            R.string.model_error_cause,
            "异常详情：\n%1\$s",
            redactDetails(causes(failure).map {
                "${it.javaClass.simpleName}: ${it.message.orEmpty()}".trimEnd(' ', ':')
            }.distinct().joinToString("\n")),
        )

        private fun redactDetails(value: String): String {
            val masked = credentialValue.replace(bearerValue.replace(apiKeyValue.replace(value, "[redacted]")) {
                "${it.groupValues[1]} [redacted]"
            }) {
                val quote = it.value.drop(it.groupValues[1].length).firstOrNull()
                    ?.takeIf { char -> char == '"' || char == '\'' }?.toString().orEmpty()
                "${it.groupValues[1]}$quote[redacted]$quote"
            }
            return if (masked.length > MAX_DETAIL_CHARS) masked.take(MAX_DETAIL_CHARS) + "…" else masked
        }

        private const val MAX_DETAIL_CHARS = 16_384
        private val apiKeyValue = Regex("""\b(?:sk-[A-Za-z0-9_-]{8,}|AIza[A-Za-z0-9_-]{20,})\b""")
        private val bearerValue = Regex("""(?i)\b(Bearer|Basic)\s+[A-Za-z0-9._~+/=-]+""")
        private val credentialValue = Regex(
            """(?i)((?:["']?(?:api[_-]?key|x-api-key|authorization|access[_-]?token|refresh[_-]?token|client[_-]?secret|password)["']?)\s*[:=]\s*)(?:"[^"\r\n]*"|'[^'\r\n]*'|[^\s,;}\]"']+)""",
        )

        /** 只给出异常类别，不带异常原文（原文可能含请求地址以外的内容）。 */
        private fun causeLabel(failure: Exception): String = when {
            failure is UnknownHostException -> AppStrings.get(R.string.model_err_cause_dns, "域名解析失败")
            failure is ConnectException || failure is NoRouteToHostException ->
                AppStrings.get(R.string.model_err_cause_connect, "无法连到服务器")
            failure is SSLException -> AppStrings.get(R.string.model_err_cause_tls, "加密连接中断")
            failure is ProtocolException || failure is EOFException ->
                AppStrings.get(R.string.model_err_cause_stream_cut, "响应流中途断开")
            failure is SocketException || failure.javaClass.simpleName == "StreamResetException" ->
                AppStrings.get(R.string.model_err_cause_reset, "连接被重置")
            else -> failure.javaClass.simpleName
        }

        private fun causes(failure: Throwable): Sequence<Throwable> =
            generateSequence(failure) { it.cause?.takeIf { cause -> cause !== it } }.take(8)

        private fun isCertificateFailure(failure: Throwable): Boolean =
            causes(failure).any { it is CertificateException || it is SSLPeerUnverifiedException }

        private fun isConnectionDrop(failure: Throwable): Boolean = causes(failure).drop(1).any {
            it is SocketException || it is EOFException || it is InterruptedIOException
        } || failure.message.orEmpty().let { message ->
            connectionDropHints.any { message.contains(it, ignoreCase = true) }
        }

        private val connectionDropHints = listOf(
            "connection reset", "broken pipe", "connection closed", "connection abort",
            "handshake aborted", "read error", "write error", "remote host terminated",
        )

        private fun isContextOverflow(error: JSONObject?): Boolean {
            if (error == null) return false
            if (listOf(error.optString("code"), error.optString("type")).any {
                it in setOf("context_length_exceeded", "context_window_exceeded", "prompt_too_long", "input_too_long")
            }) return true
            val message = error.optString("message").lowercase()
            return message.contains("maximum context length") || message.contains("prompt is too long") ||
                message.contains("exceeds the context window") || message.contains("too many tokens") ||
                message.contains("request payload size exceeds") ||
                ((message.contains("input token count") || message.contains("total token count") ||
                    message.contains("prompt token")) && message.contains("exceed")) ||
                (message.contains("exceeds the maximum") && message.contains("input tokens"))
        }

        private fun authenticationFailure(error: JSONObject?): AgentModelFailure? {
            if (error == null) return null
            val details = error.optJSONArray("details")
            val invalidKey = (0 until (details?.length() ?: 0)).any { index ->
                details?.optJSONObject(index)?.optString("reason") in invalidApiKeyReasons
            }
            return if (invalidKey || error.optString("status") == "UNAUTHENTICATED") {
                AgentModelFailure(
                    "PROVIDER_AUTH_FAILED",
                    false,
                    AppStrings.get(R.string.model_err_auth_failed, "模型接口认证失败，请检查 API Key。"),
                )
            } else null
        }

        private fun isPermanent(error: JSONObject?, body: String): Boolean =
            error?.optString("code") in permanentCodes || error?.optString("type") in permanentCodes ||
                listOf("insufficient_quota", "quota exceeded", "out of budget", "billing", "usage limit")
                    .any { body.contains(it, ignoreCase = true) }
    }
}
