package io.github.mangi.eta.data.library

import androidx.annotation.StringRes
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.provider.AgentHttpClient
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** GitHub 请求失败；message 是给用户看的本地文案，带上 GitHub 返回的原因。 */
internal class GitHubException(val status: Int, message: String) : IOException(message)

/**
 * 社区库访问 GitHub 的 HTTP 层：REST 接口（api.github.com）、原始文件（raw.githubusercontent.com）
 * 与设备授权（github.com/login）。协程取消时取消请求；响应有大小上限。
 */
internal class GitHubHttp(baseClient: OkHttpClient = AgentHttpClient.client) {
    private val client = baseClient.newBuilder()
        .callTimeout(60, TimeUnit.SECONDS)
        .build()
    private val publicClient = client.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun apiJson(
        method: String,
        path: String,
        token: String?,
        body: JsonElement? = null,
        maxBytes: Long = JSON_MAX_BYTES,
    ): JsonElement? {
        val bytes = api(method, path, token, body, JSON_ACCEPT, maxBytes)
        if (bytes.isEmpty()) return null
        return LibraryJson.parseToJsonElement(bytes.toString(Charsets.UTF_8))
    }

    /** 仓库里的文件原文（contents 接口的 raw 格式）。 */
    suspend fun apiRaw(path: String, token: String?, maxBytes: Long): ByteArray =
        api("GET", path, token, null, RAW_ACCEPT, maxBytes)

    /** 只为公开文件构建 GET 请求。账户令牌只发送至官方 contents 接口。 */
    suspend fun publicFile(url: String, token: String?, maxBytes: Long): ByteArray {
        val builder = Request.Builder().url(url).get().header("User-Agent", MapleBrand.USER_AGENT)
        if (url.startsWith("$API_BASE/")) {
            builder.header("Accept", RAW_ACCEPT).header("X-GitHub-Api-Version", API_VERSION)
            if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        }
        return execute(builder.build(), publicClient) { response ->
            if (!response.isSuccessful) throw failure(response.code, response.headers, "")
            readLimited(response, maxBytes)
        }
    }

    /** github.com/login 下的表单接口（设备授权）；返回 JSON 对象，HTTP 错误也按 JSON 解析。 */
    suspend fun loginForm(url: String, form: Map<String, String>): JsonObject {
        val body = FormBody.Builder().apply { form.forEach { (key, value) -> add(key, value) } }.build()
        val request = Request.Builder()
            .url(url)
            .post(body)
            .header("Accept", "application/json")
            .header("User-Agent", MapleBrand.USER_AGENT)
            .build()
        return execute(request) { response ->
            val text = readLimited(response, JSON_MAX_BYTES).toString(Charsets.UTF_8)
            val parsed = runCatching { LibraryJson.parseToJsonElement(text).jsonObject }.getOrNull()
            if (parsed == null) throw failure(response.code, response.headers, text)
            parsed
        }
    }

    private suspend fun api(
        method: String,
        path: String,
        token: String?,
        body: JsonElement?,
        accept: String,
        maxBytes: Long,
    ): ByteArray {
        val url = if (path.startsWith("https://")) path else "$API_BASE$path"
        val requestBody = body?.toString()?.toRequestBody(JSON_MEDIA)
            ?: if (method == "GET" || method == "DELETE") null else ByteArray(0).toRequestBody(null)
        val builder = Request.Builder()
            .url(url)
            .method(method, requestBody)
            .header("Accept", accept)
            .header("X-GitHub-Api-Version", API_VERSION)
            .header("User-Agent", MapleBrand.USER_AGENT)
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        return execute(builder.build()) { response ->
            val bytes = readLimited(response, maxBytes)
            if (!response.isSuccessful) throw failure(response.code, response.headers, bytes.toString(Charsets.UTF_8))
            bytes
        }
    }

    private suspend fun <T> execute(request: Request, transport: OkHttpClient = client, block: (Response) -> T): T = withContext(Dispatchers.IO) {
        coroutineScope {
            val call = transport.newCall(request)
            val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
            try {
                call.execute().use(block)
            } catch (error: GitHubException) {
                throw error
            } catch (error: LibraryFormatException) {
                throw error
            } catch (error: IOException) {
                currentCoroutineContext().ensureActive()
                throw GitHubException(
                    0,
                    text(R.string.maple_library_err_network, "无法连接 GitHub：%1\$s", error.message ?: error.javaClass.simpleName),
                )
            } finally {
                watcher.cancel()
            }
        }
    }

    private fun readLimited(response: Response, maxBytes: Long): ByteArray {
        val source = response.body.source()
        source.request(maxBytes + 1)
        if (source.buffer.size > maxBytes) {
            throw GitHubException(
                response.code,
                text(R.string.maple_library_err_too_large, "GitHub 返回的内容超过 %1\$d KB", (maxBytes / 1024).toInt()),
            )
        }
        return source.readByteArray()
    }

    private fun failure(code: Int, headers: Headers, body: String): GitHubException {
        val serverMessage = runCatching {
            LibraryJson.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()?.take(300)
        val rateLimited = (code == 403 || code == 429) && headers["x-ratelimit-remaining"] == "0"
        val message = when {
            code == 401 -> text(R.string.maple_library_err_unauthorized, "GitHub 登录已失效，请重新连接 GitHub 账号")
            rateLimited -> {
                val reset = headers["x-ratelimit-reset"]?.toLongOrNull()
                val minutes = reset?.let { max(1L, (it * 1000 - System.currentTimeMillis()) / 60_000 + 1) } ?: 60L
                text(
                    R.string.maple_library_err_rate_limited,
                    "GitHub 接口调用次数已用完，约 %1\$d 分钟后恢复；连接 GitHub 账号后额度更高",
                    minutes.toInt(),
                )
            }
            code == 404 -> text(R.string.maple_library_err_not_found, "GitHub 上找不到这个内容（HTTP 404）")
            else -> text(
                R.string.maple_library_err_http,
                "GitHub 返回错误（HTTP %1\$d）：%2\$s",
                code,
                serverMessage ?: body.take(200).ifBlank { "-" },
            )
        }
        return GitHubException(code, message)
    }

    companion object {
        const val API_BASE = "https://api.github.com"
        const val LOGIN_BASE = "https://github.com/login"
        private const val API_VERSION = "2022-11-28"
        private const val JSON_ACCEPT = "application/vnd.github+json"
        private const val RAW_ACCEPT = "application/vnd.github.raw"
        private const val JSON_MAX_BYTES = 4L * 1024 * 1024
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun encodePath(path: String): String = path.split('/').joinToString("/") { segment ->
            java.net.URLEncoder.encode(segment, Charsets.UTF_8).replace("+", "%20")
        }

        fun encodeQuery(value: String): String = java.net.URLEncoder.encode(value, Charsets.UTF_8)
    }
}

private fun text(@StringRes resId: Int, fallback: String, vararg args: Any): String = AppStrings.get(resId, fallback, *args)
