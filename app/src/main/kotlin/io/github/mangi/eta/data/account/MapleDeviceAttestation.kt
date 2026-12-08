package io.github.mangi.eta.data.account

import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

internal data class MapleAttestationMaterial(val certificateChain: List<String>, val signature: String) {
    override fun toString(): String = "MapleAttestationMaterial(redacted)"
}

/** 一次挑战只换取当前动作的单次凭证；设备证据由服务端校验，失败交还既有验证流程。 */
internal class MapleDeviceAttestation(
    private val api: MapleAccountApi,
    private val signer: suspend (ByteArray, ByteArray) -> MapleAttestationMaterial? = AndroidMapleAttestationSigner::sign,
    private val clock: () -> Long = System::currentTimeMillis,
    private val nonceFactory: () -> String = {
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })
    },
    private val timeoutMillis: Long = 4_000L,
) {
    suspend fun verify(scope: MapleHumanVerificationScope): MapleHumanVerificationTokens? = try {
        withTimeoutOrNull(timeoutMillis) {
            val nonce = nonceFactory().also { decodeChallenge(it) }
            val challenge = api.attestationChallenge(scope, nonce)
            validate(challenge, scope, nonce)
            val id = challenge.text("challenge_id").also { decodeChallenge(it) }
            val encoded = challenge.text("challenge")
            val bytes = decodeChallenge(encoded)
            val message = "maple-code-attestation-v1\n$id\n${scope.wireValue}\n$nonce\n$encoded".toByteArray(Charsets.UTF_8)
            val material = signer(bytes, message) ?: return@withTimeoutOrNull null
            currentCoroutineContext().ensureActive()
            validate(challenge, scope, nonce)
            require(material.certificateChain.size in 2..8)
            material.certificateChain.forEach { validateBase64(it, 8_192) }
            validateBase64(material.signature, 80)
            val evidence = buildJsonObject {
                put("version", 1)
                put("challenge_id", id)
                put("scope", scope.wireValue)
                put("client_nonce", nonce)
                put("certificate_chain", JsonArray(material.certificateChain.map(::JsonPrimitive)))
                put("signature", material.signature)
            }
            require(evidence.toString().toByteArray(Charsets.UTF_8).size <= 64 * 1_024)
            val proof = api.verifyAttestation(evidence)
            currentCoroutineContext().ensureActive()
            validate(proof, scope, nonce)
            MapleHumanVerificationTokens(attestationToken = proof.text("token").also { decodeChallenge(it) })
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private fun validate(data: JsonObject, scope: MapleHumanVerificationScope, nonce: String) {
        val version = data["version"] as? JsonPrimitive
        require(version != null && !version.isString && version.longOrNull == 1L)
        require(data.text("scope") == scope.wireValue && data.text("client_nonce") == nonce)
        val expiry = (data["expires_at"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        val now = clock() / 1_000
        require(expiry != null && expiry > now && expiry - now <= 120)
    }

    private fun JsonObject.text(name: String): String =
        requireNotNull((this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content)

    private fun decodeChallenge(value: String): ByteArray {
        require(NONCE_PATTERN.matches(value))
        return Base64.getUrlDecoder().decode(value).also {
            require(it.size == 32 && Base64.getUrlEncoder().withoutPadding().encodeToString(it) == value)
        }
    }

    private fun validateBase64(value: String, maxBytes: Int) {
        require(value.length in 1..((maxBytes + 2) / 3 * 4))
        val bytes = Base64.getDecoder().decode(value)
        require(bytes.isNotEmpty() && bytes.size <= maxBytes && Base64.getEncoder().encodeToString(bytes) == value)
    }

    private companion object {
        val NONCE_PATTERN = Regex("[A-Za-z0-9_-]{43}")
    }
}
