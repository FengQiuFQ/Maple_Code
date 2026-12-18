package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import org.json.JSONObject
import java.util.Locale

/** 只转换 Maple_AI 的公开错误，不根据服务端文案决定重试或充值。 */
internal object MapleInferenceErrors {
    data class Presentation(val summary: String, val details: String)

    fun describe(
        failure: AgentModelFailure,
        status: Int?,
        error: JSONObject?,
        response: JSONObject?,
        body: String,
    ): Presentation {
        val code = error?.text("code").orEmpty()
        val raw = error?.text("message") ?: response?.text("error") ?: body.trim().takeIf {
            response == null && !it.startsWith('<') && !it.startsWith('{') && !it.startsWith('[')
        }.orEmpty()
        val suffix = requestIdSuffix.find(raw)
        val requestId = error?.text("request_id") ?: error?.text("requestId") ?: response?.text("request_id")
            ?: response?.text("requestId") ?: suffix?.groupValues?.get(1)
        val message = raw.substring(0, suffix?.range?.first ?: raw.length).trimEnd().replace(policyCodeSuffix, "").trim()
        val fixed = fixedMessages[message.substringBefore(": ")]
        val detail = if (fixed != null) message.substringAfter(": ", "") else message
        val protocolStatus = status ?: (error?.opt("code") as? Number)?.toInt()
        val summary = when {
            failure.balanceExhausted || failure.keyQuotaExhausted || failure.code == AgentModelFailure.CYBER_BLOCKED ||
                failure.code == "CONTEXT_OVERFLOW" || failure.code == "PROVIDER_AUTH_FAILED" -> failure.message.orEmpty()
            else -> reason(code) ?: reason(fixed) ?: reason(message) ?: reason(protocolStatus?.toString())
                ?: reason(error?.text("status")) ?: reason(error?.text("type"))
                ?: AppStrings.get(R.string.model_err_service_failed, "模型服务这次没有完成请求。")
        }
        val details = listOfNotNull(
            status?.let { "HTTP $it" },
            ProviderParameterDiagnostics.describe(error, includeCode = false),
            detail.takeIf { it.isNotBlank() && it != summary && it != code && !machineCode.matches(it) },
            requestId?.let { AppStrings.get(R.string.maple_inference_request_id, "请求 ID：%1\$s", it) },
        ).joinToString("\n")
        return Presentation(summary, details)
    }

    private fun JSONObject.text(name: String): String? =
        (opt(name) as? String)?.trim()?.takeIf { it.isNotEmpty() }

    fun usageReason(value: String): String? {
        val text = value.trim()
        return when (text.uppercase(Locale.ROOT)) {
            "INSUFFICIENT_BALANCE", "INSUFFICIENT BALANCE", "INSUFFICIENT_USER_QUOTA" ->
                AppStrings.get(R.string.maple_balance_dialog_title_other, "当前服务商余额不足")
            "PRE_CONSUME_TOKEN_QUOTA_FAILED", "TOKEN QUOTA INSUFFICIENT" ->
                AppStrings.get(R.string.maple_balance_err_key_quota, "当前 API Key 的额度已用完，调高这个 Key 的额度或换一个 Key 后重试。")
            else -> reason(fixedMessages[text] ?: text)
        }
    }

    private fun reason(raw: String?): String? = when (raw?.uppercase(Locale.ROOT)) {
        "INVALID_API_KEY", "AUTHENTICATION_ERROR", "UNAUTHENTICATED", "401" ->
            AppStrings.get(R.string.maple_inference_invalid_key, "当前 API Key 无效，请重新同步密钥或检查手动填写的密钥。")
        "API_KEY_REQUIRED" -> AppStrings.get(R.string.maple_inference_missing_key, "请求缺少 API Key，请先同步或填写密钥。")
        "TOKEN_DISABLED" -> AppStrings.get(R.string.maple_inference_key_disabled, "当前 API Key 已停用，请在控制台启用或换用其他密钥。")
        "TOKEN_EXPIRED" -> AppStrings.get(R.string.maple_inference_key_expired, "当前 API Key 已过期，请更新有效期或换用其他密钥。")
        "ACCESS_DENIED", "PERMISSION_ERROR", "PERMISSION_DENIED", "403" ->
            AppStrings.get(R.string.maple_inference_access_denied, "请求被拒绝，请检查账户、密钥和模型的访问权限。")
        "MODEL_NOT_FOUND", "NOT_FOUND_ERROR", "NOT_FOUND", "404" ->
            AppStrings.get(R.string.model_err_model_unavailable, "当前密钥或分组下没有这个模型，请换一个模型或切换分组。")
        "MODEL_UNAVAILABLE" -> AppStrings.get(R.string.maple_inference_model_unavailable, "当前模型暂时不可用，请稍后重试或切换模型。")
        "INVALID_REQUEST", "INVALID_REQUEST_ERROR", "INVALID_ARGUMENT", "FAILED_PRECONDITION", "400", "422" ->
            AppStrings.get(R.string.maple_inference_invalid_request, "模型请求无效，请检查输入和模型参数。")
        "ABORTED", "409" -> AppStrings.get(R.string.maple_inference_aborted, "请求与当前状态冲突，请重新提交。")
        "UNIMPLEMENTED", "501" -> AppStrings.get(R.string.maple_inference_unsupported, "模型服务不支持此操作。")
        "REQUEST_TOO_LARGE", "413" -> AppStrings.get(R.string.maple_inference_request_too_large, "请求内容过大，请缩短输入或减少附件。")
        "CONTENT_BLOCKED", "PROMPT_BLOCKED", "SENSITIVE_WORDS_DETECTED" ->
            AppStrings.get(R.string.maple_inference_content_blocked, "请求被内容策略拦截。")
        "REQUEST_REJECTED" -> AppStrings.get(R.string.model_err_request_rejected, "模型服务拒绝了这次请求。")
        "RESPONSE_REJECTED" -> AppStrings.get(R.string.maple_inference_response_rejected, "模型回复被服务端拦截。")
        "REQUEST_PLUGIN_FAILED" -> AppStrings.get(R.string.maple_inference_plugin_failed, "服务端处理请求时插件出错。")
        "RATE_LIMITED", "RATE_LIMIT_ERROR", "RATE_LIMIT_EXCEEDED", "RESOURCE_EXHAUSTED", "429" ->
            AppStrings.get(R.string.maple_inference_rate_limited, "请求已达到频率限制，请稍后重试。")
        "UPSTREAM_UNAVAILABLE", "PROVIDER_UNAVAILABLE", "SERVICE_UNAVAILABLE", "UNAVAILABLE", "503" ->
            AppStrings.get(R.string.maple_inference_unavailable, "模型服务暂时不可用，请稍后重试。")
        "UPSTREAM_ERROR", "API_ERROR", "502" -> AppStrings.get(R.string.maple_inference_upstream_error, "模型服务返回错误，请稍后重试。")
        "UPSTREAM_TIMEOUT", "DEADLINE_EXCEEDED", "408", "504", "524" ->
            AppStrings.get(R.string.maple_inference_timeout, "模型服务响应超时，请稍后重试。")
        "GET_CHANNEL_FAILED", "CHANNEL:NO_AVAILABLE_KEY", "OVERLOADED", "OVERLOADED_ERROR", "529" ->
            AppStrings.get(R.string.model_err_service_busy, "模型服务暂时繁忙。")
        "DO_REQUEST_FAILED", "BAD_RESPONSE_STATUS_CODE", "BAD_RESPONSE", "BAD_RESPONSE_BODY", "READ_RESPONSE_BODY_FAILED",
        "EMPTY_RESPONSE", "CHANNEL:RESPONSE_TIME_EXCEEDED" ->
            AppStrings.get(R.string.model_err_service_failed, "模型服务这次没有完成请求。")
        "INTERNAL_ERROR", "INTERNAL", "500" -> AppStrings.get(R.string.maple_inference_internal, "模型服务发生内部错误，请稍后重试。")
        else -> null
    }

    // 原生协议可能只返回共用 type/status。只匹配网关的固定句子，保留冒号后的参数说明。
    private val fixedMessages = mapOf(
        "Invalid API key" to "INVALID_API_KEY",
        "API key is required in the Authorization header (Bearer scheme), x-api-key header, or x-goog-api-key header" to "API_KEY_REQUIRED",
        "Access denied" to "ACCESS_DENIED",
        "Insufficient balance" to "INSUFFICIENT_BALANCE",
        "token quota insufficient" to "INSUFFICIENT_BALANCE",
        "The requested model does not exist or is not available to this key" to "MODEL_NOT_FOUND",
        "The requested model is temporarily unavailable, please retry later" to "MODEL_UNAVAILABLE",
        "The request is invalid" to "INVALID_REQUEST",
        "The request is too large" to "REQUEST_TOO_LARGE",
        "The request was blocked by the content policy" to "CONTENT_BLOCKED",
        "Too many requests, please retry later" to "RATE_LIMITED",
        "The service is temporarily unavailable, please retry later" to "UPSTREAM_UNAVAILABLE",
        "The model service returned an error, please retry later" to "UPSTREAM_ERROR",
        "The model service timed out, please retry later" to "UPSTREAM_TIMEOUT",
        "The service is overloaded, please retry later" to "OVERLOADED",
        "Internal server error" to "INTERNAL_ERROR",
    )
    private val requestIdSuffix = Regex("""(?i)\(request id: ([A-Za-z0-9._:-]{1,160})\)$""")
    private val policyCodeSuffix = Regex("""(?i)\(code: [A-Za-z0-9._:-]+\)$""")
    private val machineCode = Regex("""[A-Z0-9]+|[A-Za-z0-9]+[._:-][A-Za-z0-9._:-]+""")
}
