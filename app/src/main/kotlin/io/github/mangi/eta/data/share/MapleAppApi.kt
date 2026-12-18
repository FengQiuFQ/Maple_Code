package io.github.mangi.eta.data.share

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.account.MapleAccountMessages
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleApiException
import io.github.mangi.eta.data.account.MapleFailureKind
import io.github.mangi.eta.data.account.MapleServiceErrors
import io.github.mangi.eta.data.account.MapleSessionIdentity
import io.github.mangi.eta.data.sync.SyncErrors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * 用登录会话调用 Maple_AI 应用接口（`/api/app/...`）的入口。
 *
 * 会话凭据只在账户层，这里不接触明文：实际发请求的实现由账户层提供并在启动时注册到 [MapleAppApi.transport]。
 * 没有注册实现时，所有调用返回 [MapleAppResult.Unavailable]，界面据此显示“服务端尚未提供”。
 */
fun interface MapleAppTransport {
    /** [path] 以 `/api/app/` 开头；返回 HTTP 状态码与原始响应体。 */
    suspend fun request(method: String, path: String, jsonBody: String?, expectedIdentity: MapleSessionIdentity?): MapleAppHttpResponse
}

data class MapleAppHttpResponse(val status: Int, val body: String)

sealed interface MapleAppResult<out T> {
    data class Success<T>(val value: T) : MapleAppResult<T>

    /** [message] 用于展示；[code] 和 [data] 保留原值，供同步冲突和游标恢复处理。 */
    data class Failure(val status: Int?, val message: String, val data: JsonElement? = null, val code: String? = null) : MapleAppResult<Nothing>

    /** 还没有登录 Maple_AI。 */
    data object SignedOut : MapleAppResult<Nothing>

    /** 当前版本没有可用的应用接口入口，或服务端不提供该接口（404 / 405 / 501）。 */
    data class Unavailable(val reason: String?) : MapleAppResult<Nothing>
}

object MapleAppApi {
    @Volatile
    var transport: MapleAppTransport? = null

    internal val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** 发请求并拆开 `{success, message, data}` 外壳；[decode] 把 data 转成结果。 */
    suspend fun <T> call(
        method: String,
        path: String,
        jsonBody: String? = null,
        expectedIdentity: MapleSessionIdentity? = null,
        decode: (JsonElement?) -> T,
    ): MapleAppResult<T> {
        val identity = expectedIdentity ?: MapleAccountRepository.sessionIdentity.value ?: return MapleAppResult.SignedOut
        if (MapleAccountRepository.sessionIdentity.value != identity) return MapleAppResult.SignedOut
        val current = transport ?: return MapleAppResult.Unavailable(null)
        val response = try {
            current.request(method, path, jsonBody, identity)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (failure is MapleApiException && failure.kind == MapleFailureKind.Unauthorized) return MapleAppResult.SignedOut
            return MapleAppResult.Failure(null, MapleServiceErrors.describe(null, failure.message))
        }
        return interpret(response, path, decode)
    }

    internal fun <T> interpret(
        response: MapleAppHttpResponse,
        path: String = "",
        decode: (JsonElement?) -> T,
    ): MapleAppResult<T> {
        val envelope = runCatching { json.parseToJsonElement(response.body) as? JsonObject }.getOrNull()
        val message = (envelope?.get("message") as? JsonPrimitive)?.contentOrNull.orEmpty()
        val data = envelope?.get("data")
        val code = (envelope?.get("code") as? JsonPrimitive)?.contentOrNull
        if (response.status in 200..299 && envelope == null) {
            return MapleAppResult.Failure(response.status, MapleAccountMessages.invalidResponse(response.status))
        }
        val success = (envelope?.get("success") as? JsonPrimitive)?.booleanOrNull == true
        if (response.status !in 200..299 || !success) {
            val key = (code?.takeIf { it.isNotBlank() } ?: message).trim().lowercase()
            val isShare = path == "/api/app/share" || path.startsWith("/api/app/share/")
            val local = if (isShare) shareMessage(key) else SyncErrors.translate(key)
            val reason = local ?: MapleServiceErrors.describe(code, message, response.status)
            if (response.status in setOf(404, 405, 501)) {
                return MapleAppResult.Unavailable(reason.takeIf { key.isNotEmpty() })
            }
            return MapleAppResult.Failure(response.status, reason, data, code)
        }
        return runCatching { MapleAppResult.Success(decode(data)) }
            .getOrElse { MapleAppResult.Failure(response.status, MapleAccountMessages.invalidResponse(response.status)) }
    }

    private fun shareMessage(key: String): String? = when (key) {
        "invalid_request", "invalid conversation share", "invalid request body" ->
            AppStrings.get(R.string.data_share_invalid_request, "分享的会话格式有误，请重新选择消息")
        "request_too_large" ->
            AppStrings.get(R.string.data_share_request_too_large, "分享内容超过 1 MiB，请减少所选消息")
        "share_limit_reached", "too many conversation shares; try again in one minute" ->
            AppStrings.get(R.string.data_share_rate_limit, "创建分享链接过于频繁，请 1 分钟后重试")
        "share_count_limit", "remove an existing conversation share before creating another" ->
            AppStrings.get(R.string.data_share_count_limit, "分享链接已达 100 条上限，请先撤回已有链接")
        "share_unavailable", "share is no longer available" ->
            AppStrings.get(R.string.data_share_link_gone, "此分享链接已失效")
        "app_content_failed" -> AppStrings.get(R.string.data_share_service_error, "分享服务暂时不可用，请稍后重试")
        else -> null
    }
}
