package io.github.mangi.eta.data.account

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.share.MapleAppHttpResponse
import java.security.GeneralSecurityException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

internal sealed interface MapleTokenEnsureResult {
    data class Ready(val token: MapleRemoteToken) : MapleTokenEnsureResult
    data object ProofRequired : MapleTokenEnsureResult
    class Recoverable(val requestBody: String, val reason: String) : MapleTokenEnsureResult {
        override fun toString() = "Recoverable(redacted)"
    }
}

/** 操作摘要由服务端签发；本机只保留本次提交需要的内容，不保留验证口令。 */
internal class MapleTokenChallenge(
    val requestBody: String,
    val operation: JsonObject,
    val methods: List<String>,
    val passwordEncrypted: Boolean,
    val originalBody: String? = null,
) {
    override fun toString(): String = "MapleTokenChallenge(redacted)"
}

/** 应用绑定密钥与 token.create 验证共用同一份原始请求体。 */
internal class MapleAppTokenClient(private val api: MapleAccountApi) {
    suspend fun ensure(
        credentials: MapleCredentials,
        requestBody: String,
        proof: String? = null,
    ): MapleTokenEnsureResult {
        val response = api.appRequest(
            credentials,
            "POST",
            "/api/app/token/ensure",
            requestBody,
            proof?.let { mapOf("X-Security-Proof" to it) }.orEmpty(),
        )
        val root = MapleAccountWire.root(response.body)
        if (root != null && !MapleAccountWire.succeeded(root)) {
            val code = root.text("code")
            if (code == "SECURITY_PROOF_REQUIRED") return MapleTokenEnsureResult.ProofRequired
            val reason = MapleAccountMessages.bindingError(code)
            if (reason != null) {
                val id = (root["data"] as? JsonObject)?.get("recovery_id") as? JsonPrimitive
                if (proof == null && response.status == 409 && (code == "token_deleted" || code == "token_credential_changed") &&
                    id != null && id.isString && RECOVERY_ID.matches(id.content)
                ) {
                    val original = MapleAccountWire.root(requestBody) ?: throw invalidResponse()
                    return MapleTokenEnsureResult.Recoverable(JsonObject(original + ("recovery_id" to id)).toString(), reason)
                }
                throw MapleApiException(MapleFailureKind.Rejected, reason, response.status, bindingError = code)
            }
        }
        val data = data(response)
        val token = MapleAccountWire.token(data)
            ?: throw invalidResponse(response.status)
        if (!token.isUsable(System.currentTimeMillis() / 1000L) || token.plainKey == null) {
            throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.keyUnusable(), response.status)
        }
        return MapleTokenEnsureResult.Ready(token)
    }

    suspend fun complete(credentials: MapleCredentials, challenge: MapleTokenChallenge, proof: String): MapleRemoteToken {
        val result = try {
            ensure(credentials, challenge.requestBody, proof)
        } catch (failure: MapleApiException) {
            val original = challenge.originalBody ?: throw failure
            if (failure.kind != MapleFailureKind.Network && failure.bindingError != "token_recovery_stale") throw failure
            // 一次性请求可能已经成功。只查普通绑定，绝不重放恢复请求或再次发起验证。
            ensure(credentials, original) as? MapleTokenEnsureResult.Ready ?: throw failure
        }
        return (result as? MapleTokenEnsureResult.Ready)?.token
            ?: throw MapleApiException(MapleFailureKind.Rejected, MapleAccountMessages.verificationUnsupported())
    }

    suspend fun prepare(credentials: MapleCredentials, requestBody: String, originalBody: String? = null): MapleTokenChallenge {
        val prepared = data(api.appRequest(credentials, "POST", "/api/token/prepare-create", requestBody))
        val operation = prepared["operation"] as? JsonObject ?: throw invalidResponse()
        if (operation.text("scope") != TOKEN_SCOPE || operation["context"] !is JsonObject) throw invalidResponse()
        val methods = data(api.appRequest(credentials, "GET", "/api/verify/methods?scope=$TOKEN_SCOPE", null))
        val available = (methods["methods"] as? JsonArray).orEmpty().mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            item.text("method")?.takeIf { it in AVAILABLE_METHODS && item.flag("available") }
        }.distinct()
        if (available.isEmpty()) throw MapleApiException(MapleFailureKind.Rejected, unavailableVerification())
        return MapleTokenChallenge(requestBody, operation, available, methods.flag("password_encryption_enabled"), originalBody)
    }

    suspend fun verify(
        credentials: MapleCredentials,
        challenge: MapleTokenChallenge,
        method: String,
        value: String,
    ): String {
        if (method !in challenge.methods || method !in SUPPORTED_METHODS || challenge.operation.text("scope") != TOKEN_SCOPE) {
            throw MapleApiException(MapleFailureKind.Rejected, unavailableVerification())
        }
        val key = if (method == "password" && challenge.passwordEncrypted) {
            api.loginKey() ?: throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.loginEncryption())
        } else null
        val sealed = key?.let {
            try {
                MaplePasswordSeal.seal(value, it)
            } catch (_: GeneralSecurityException) {
                throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.loginEncryption())
            } catch (_: IllegalArgumentException) {
                throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.loginEncryption())
            }
        }
        val body = buildJsonObject {
            put("method", method)
            put("scope", TOKEN_SCOPE)
            put("context", challenge.operation.getValue("context"))
            if (method == "2fa") put("code", value)
            else if (key != null && sealed != null) {
                put("encryption_key_id", key.keyId)
                put("password_encrypted", sealed)
            } else put("password", value)
        }.toString()
        val verified = data(api.appRequest(credentials, "POST", "/api/verify", body))
        return verified.text("proof_token")?.takeIf { it.isNotBlank() } ?: throw invalidResponse()
    }

    private fun data(response: MapleAppHttpResponse): JsonObject {
        val root = MapleAccountWire.root(response.body)
        if (response.status !in 200..299 || root == null || !MapleAccountWire.succeeded(root)) {
            val kind = when {
                response.status == 401 -> MapleFailureKind.Unauthorized
                response.status in 400..499 || root != null && response.status in 200..299 -> MapleFailureKind.Rejected
                else -> MapleFailureKind.Server
            }
            throw MapleApiException(
                kind,
                MapleAccountMessages.bindingError(root?.text("code")) ?: MapleAccountWire.message(root) ?: when {
                    root == null && response.status in 200..299 -> MapleAccountMessages.invalidResponse(response.status)
                    response.status in 200..299 -> MapleAccountMessages.requestFailed()
                    else -> MapleAccountMessages.http(response.status)
                },
                response.status,
            )
        }
        return root["data"] as? JsonObject ?: throw invalidResponse(response.status)
    }

    private fun invalidResponse(status: Int = 200) =
        MapleApiException(MapleFailureKind.Server, MapleAccountMessages.invalidResponse(status), status)

    private fun unavailableVerification() = AppStrings.get(
        R.string.maple_account_token_verification_unavailable,
        "该账户当前没有可用的验证方式。请在 %s 账户安全设置中配置后重试",
        MapleBrand.SERVICE_NAME,
    )

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.flag(name: String): Boolean = (this[name] as? JsonPrimitive)?.booleanOrNull == true

    private companion object {
        const val TOKEN_SCOPE = "token.create"
        val RECOVERY_ID = Regex("[a-f0-9]{64}")
        val SUPPORTED_METHODS = setOf("password", "2fa")
        val AVAILABLE_METHODS = SUPPORTED_METHODS + "passkey"
    }
}
