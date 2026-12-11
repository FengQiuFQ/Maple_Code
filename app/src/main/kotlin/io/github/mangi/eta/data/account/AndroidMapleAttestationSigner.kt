package io.github.mangi.eta.data.account

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.suspendCancellableCoroutine

/** KeyMint 调用不占主线程；超时后丢弃结果，工作线程结束时删除本轮临时密钥。 */
internal object AndroidMapleAttestationSigner {
    private val busy = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "maple-device-attestation").apply { isDaemon = true }
    }

    suspend fun sign(challenge: ByteArray, message: ByteArray): MapleAttestationMaterial? = suspendCancellableCoroutine { waiting ->
        // 一次只允许一个硬件调用，防止尚未返回的 KeyMint 请求累积。
        if (!busy.compareAndSet(false, true)) {
            waiting.resumeWith(Result.success(null))
            return@suspendCancellableCoroutine
        }
        worker.execute {
            val alias = "maple_code_attestation_${UUID.randomUUID()}"
            var store: KeyStore? = null
            val result = try {
                if (!waiting.isActive) null else {
                    store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                    val generator = KeyPairGenerator.getInstance("EC", "AndroidKeyStore")
                    generator.initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .setAttestationChallenge(challenge)
                        .setUserAuthenticationRequired(false)
                        .build())
                    val pair = generator.generateKeyPair()
                    val info = KeyFactory.getInstance("EC", "AndroidKeyStore").getKeySpec(pair.private, KeyInfo::class.java)
                    require(info.securityLevel in setOf(KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT, KeyProperties.SECURITY_LEVEL_STRONGBOX))
                    val chain = requireNotNull(store.getCertificateChain(alias))
                    require(chain.size in 2..8 && chain.first().publicKey.encoded.contentEquals(pair.public.encoded))
                    if (!waiting.isActive) null else {
                        val signature = Signature.getInstance("SHA256withECDSA").run {
                            initSign(pair.private)
                            update(message)
                            sign()
                        }
                        val base64 = Base64.getEncoder()
                        MapleAttestationMaterial(chain.map { base64.encodeToString(it.encoded) }, base64.encodeToString(signature))
                    }
                }
            } catch (_: Exception) {
                null
            } finally {
                runCatching { store?.deleteEntry(alias) }
                busy.set(false)
            }
            waiting.resumeWith(Result.success(result))
        }
    }
}
