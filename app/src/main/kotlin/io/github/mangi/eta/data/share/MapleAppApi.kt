package io.github.mangi.eta.data.share

import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleAccountMessages
import io.github.mangi.eta.data.account.MapleApiException
import io.github.mangi.eta.data.account.MapleFailureKind
import io.github.mangi.eta.data.account.MapleSessionIdentity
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

    /** 服务端返回了失败：[status] 为 HTTP 状态码，[message] 为服务端原文或本地归类。 */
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
            return MapleAppResult.Failure(null, failure.message ?: failure.javaClass.simpleName)
        }
        return interpret(response, decode)
    }

    internal fun <T> interpret(response: MapleAppHttpResponse, decode: (JsonElement?) -> T): MapleAppResult<T> {
        val envelope = runCatching { json.parseToJsonElement(response.body) as? JsonObject }.getOrNull()
        val message = (envelope?.get("message") as? JsonPrimitive)?.contentOrNull.orEmpty()
        val data = envelope?.get("data")
        val code = (envelope?.get("code") as? JsonPrimitive)?.contentOrNull
        if (response.status in setOf(404, 405, 501)) return MapleAppResult.Unavailable(message.ifBlank { null })
        if (response.status !in 200..299) {
            return MapleAppResult.Failure(response.status, message.ifBlank { MapleAccountMessages.http(response.status) }, data, code)
        }
        if (envelope == null) return MapleAppResult.Failure(response.status, MapleAccountMessages.invalidResponse(response.status))
        val success = (envelope["success"] as? JsonPrimitive)?.booleanOrNull ?: false
        if (!success) return MapleAppResult.Failure(response.status, message.ifBlank { MapleAccountMessages.requestFailed() }, data, code)
        return runCatching { MapleAppResult.Success(decode(data)) }
            .getOrElse { MapleAppResult.Failure(response.status, it.message ?: it.javaClass.simpleName) }
    }
}
