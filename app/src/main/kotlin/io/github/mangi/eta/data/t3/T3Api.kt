package io.github.mangi.eta.data.t3

import io.github.mangi.eta.BuildConfig
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

internal class T3Reply(val code: Int, val message: String, val json: JSONObject) {
    val successful: Boolean get() = code == 200
    val stateCode: String? get() = (json.opt("statecode") as? String)?.takeIf { it.matches(Regex("[0-9a-fA-F]{32}")) }
    override fun toString(): String = "T3Reply(code=$code)"
}

internal interface T3AccountApi {
    suspend fun register(account: T3Account): T3Reply
    suspend fun login(account: T3Account): T3Reply
    suspend fun heartbeat(account: T3Account, stateCode: String): T3Reply
    suspend fun modifyCore(account: T3Account, core: String): T3Reply
}

internal class T3Api(
    private val appKey: String = BuildConfig.T3_APP_KEY,
    publicKey: String = PUBLIC_KEY,
    private val servers: List<String> = SERVERS,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
    private val clock: () -> Long = System::currentTimeMillis,
) : T3AccountApi {
    private val protocol by lazy { T3Protocol(publicKey, appKey) }
    @Volatile private var preferredServer = 0

    override suspend fun register(account: T3Account): T3Reply = request(
        REGISTER, listOf("user" to account.user, "pass" to account.password, "email" to "${account.user}@maple.app"),
    )

    override suspend fun login(account: T3Account): T3Reply = request(
        LOGIN, listOf("user" to account.user, "pass" to account.password, "imei" to account.deviceId),
    )

    override suspend fun heartbeat(account: T3Account, stateCode: String): T3Reply = request(
        HEARTBEAT, listOf("user" to account.user, "pass" to account.password, "statecode" to stateCode),
    )

    override suspend fun modifyCore(account: T3Account, core: String): T3Reply = request(
        MODIFY_CORE, listOf("user" to account.user, "pass" to account.password, "core" to core),
    )

    suspend fun notice(): T3Reply = request(NOTICE)
    suspend fun update(version: String): T3Reply = request(UPDATE, listOf("ver" to version))
    /** 获取远程变量（用户模式）：用本机的 T3 账号读取后台变量，变量内容在 msg 里。 */
    suspend fun variable(account: T3Account, id: String, name: String): T3Reply = request(
        GET_VARIABLE,
        listOf("user" to account.user, "pass" to account.password, "valueid" to id, "valuename" to name),
    )

    internal suspend fun request(code: String, parameters: List<Pair<String, String>> = emptyList()): T3Reply =
        withContext(Dispatchers.IO) {
            if (appKey.isBlank()) throw IOException(AppStrings.get(R.string.maple_t3_configuration_missing, "验证服务尚未配置"))
            val start = preferredServer
            var failure: IOException? = null
            // Retry on a second SDK host; subsequent heartbeat cycles rotate through the full SDK list.
            repeat(minOf(2, servers.size)) { attempt ->
                val index = (start + attempt) % servers.size
                val encoded = protocol.encode(parameters, clock() / 1000)
                val body = FormBody.Builder().apply { encoded.forEach { (key, value) -> add(key, value) } }.build()
                val request = Request.Builder().url(servers[index].trimEnd('/') + "/$code")
                    .header("User-Agent", MapleBrand.USER_AGENT).post(body).build()
                try {
                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) throw IOException(
                            AppStrings.get(R.string.maple_t3_http_error, "验证服务请求失败（HTTP %1\$d）", response.code),
                        )
                        val source = response.body.source()
                        if (source.request(MAX_RESPONSE_BYTES + 1)) throw IOException(
                            AppStrings.get(R.string.maple_t3_invalid_response, "验证服务返回的数据格式错误"),
                        )
                        val json = try { protocol.decode(source.readUtf8()) } catch (error: Exception) {
                            throw IOException(AppStrings.get(R.string.maple_t3_invalid_response, "验证服务返回的数据格式错误"), error)
                        }
                        val value = json.opt("code")
                        val responseCode = when (value) {
                            is Int -> value
                            is String -> value.toIntOrNull()
                            else -> null
                        } ?: throw IOException(AppStrings.get(R.string.maple_t3_invalid_response, "验证服务返回的数据格式错误"))
                        preferredServer = index
                        return@withContext T3Reply(responseCode, json.optString("msg").trim(), json)
                    }
                } catch (error: IOException) {
                    failure = error
                }
            }
            preferredServer = (start + 2) % servers.size
            throw failure ?: IOException(AppStrings.get(R.string.maple_t3_connection_error, "验证服务连接失败"))
        }

    companion object {
        const val REGISTER = "911AF82DF1994465"
        const val LOGIN = "540CA1DD522806C0"
        const val HEARTBEAT = "6C2ED41EBBF8912D"
        const val NOTICE = "7C3EC93C0AB28CD9"
        const val UPDATE = "BBDDB70171964C56"
        const val MODIFY_CORE = "70502EE300E7A425"

        /**
         * “获取变量数据”（获取远程变量）接口的调用码，用户模式：user、pass、valueid、valuename 缺一不可，
         * 不带账号时 T3 返回“用户名参数格式不正确”。留空表示没有配置：不发请求，T3 更新一律按强制处理。
         */
        const val GET_VARIABLE = "AA7410BBDEFEC7EE"

        /** 强制更新开关：T3 后台远程变量 StrongUpdate（ID 4813），取值规则见 parseT3StrongUpdate。 */
        const val STRONG_UPDATE_VARIABLE_ID = "4813"
        const val STRONG_UPDATE_VARIABLE_NAME = "StrongUpdate"
        private const val MAX_RESPONSE_BYTES = 512L * 1024
        val SERVERS = listOf(
            "https://w.t3yanzheng.com", "https://w2.t3yanzheng.com", "https://w3.t3yanzheng.com",
            "https://w4.t3yanzheng.com", "https://w5.t3yanzheng.com", "https://w.t3data.net",
        )
        const val PUBLIC_KEY = """-----BEGIN PUBLIC KEY-----
MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQC9au9hbPOk2Qg9PXUpIXSfafy2
jlyQlpnPad/2UFdWF8x3X2L+giErbRbAb4XhPGd/wHNSWSf6zol55wnrxXhC0VaL
yKVswu1C4bvf7RBA8A2gQe2n/92QLkfNdqBewHyFZUn43Et4GtcahsVMivm4gbeo
Nd0xH6IT1VCuBXLJwQIDAQAB
-----END PUBLIC KEY-----"""
    }
}
