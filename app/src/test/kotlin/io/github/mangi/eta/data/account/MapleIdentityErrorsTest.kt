package io.github.mangi.eta.data.account

import io.github.mangi.eta.core.MapleBrand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapleIdentityErrorsTest {
    @Test
    fun humanCheckCodesAndLegacyProviderMessagesKeepTheSameActions() {
        val required = "请完成验证后重试本次操作。"
        val failed = "验证未完成，点击重试重新验证。"
        val unavailable = "验证服务暂未响应，请稍后重试。"
        assertEquals(required, MapleIdentityErrors.translate("  HUMAN_CHECK_REQUIRED  "))
        assertEquals(required, MapleIdentityErrors.translate("Turnstile token is empty"))
        assertEquals(required, MapleIdentityErrors.translate("Cap token is empty"))
        assertEquals(required, MapleIdentityErrors.translate("Turnstile token 为空"))
        assertEquals(failed, MapleIdentityErrors.translate("HUMAN_CHECK_FAILED"))
        assertEquals(failed, MapleIdentityErrors.translate("Turnstile verification failed, please refresh and try again!"))
        assertEquals(failed, MapleIdentityErrors.translate("CAP_VERIFICATION_FAILED"))
        assertEquals(unavailable, MapleIdentityErrors.translate("HUMAN_CHECK_UNAVAILABLE"))
        assertEquals(unavailable, MapleIdentityErrors.translate("Verification is temporarily unavailable"))
    }

    @Test
    fun deviceChecksHaveSeparateFailureOutageAndRateLimitMessages() {
        assertEquals("设备验证未通过，请重新验证", MapleIdentityErrors.translate("ATTESTATION_FAILED"))
        assertEquals("设备验证服务暂不可用，请稍后重试", MapleIdentityErrors.translate("ATTESTATION_UNAVAILABLE"))
        assertEquals("设备验证过于频繁，请稍后重试", MapleIdentityErrors.translate("ATTESTATION_RATE_LIMITED"))
    }

    @Test
    fun browserSignInAndKeyVerificationHaveSeparateTerminalStates() {
        assertTrue(MapleIdentityErrors.translate("APP_DEVICE_ACCESS_DENIED")!!.contains("登录已被拒绝"))
        assertTrue(MapleIdentityErrors.translate("APP_DEVICE_EXPIRED_TOKEN")!!.contains("登录已过期"))
        assertTrue(MapleIdentityErrors.translate("APP_TOKEN_PROOF_ACCESS_DENIED")!!.contains("验证已被拒绝"))
        assertTrue(MapleIdentityErrors.translate("APP_TOKEN_PROOF_EXPIRED_TOKEN")!!.contains("验证已过期"))
        assertTrue(MapleIdentityErrors.translate("APP_TOKEN_PROOF_CANCELLED")!!.contains("验证已取消"))
        assertEquals(MapleIdentityErrors.translate("APP_DEVICE_INVALID"), MapleIdentityErrors.translate("Device authorization is invalid or has expired."))
    }

    @Test
    fun deviceKeyCodesUseExistingBindingReasonsWithoutInferringDeletionFromLegacyText() {
        for (code in listOf(
            "token_credential_changed", "token_deleted", "token_recovery_stale", "token_disabled",
            "token_expired", "insufficient_quota", "token_limit_reached",
        )) {
            assertEquals(code, MapleAccountMessages.bindingError(code), MapleIdentityErrors.translate(" ${code.uppercase()} "))
        }
        assertEquals(MapleAccountMessages.bindingError("token_credential_changed"), MapleIdentityErrors.translate("API key changed; refresh before continuing"))
        val inactive = MapleIdentityErrors.translate("This device's API key is disabled, expired, exhausted or deleted")
        assertNotEquals(MapleAccountMessages.bindingError("token_deleted"), inactive)
        assertTrue(inactive!!.contains("控制台"))
        val unavailable = MapleIdentityErrors.translate("TOKEN_CREATE_VERIFICATION_UNAVAILABLE")!!
        assertTrue(unavailable.contains(MapleBrand.SERVICE_NAME))
        assertTrue(unavailable.contains("账户安全设置"))
    }

    @Test
    fun proofAndSecondFactorErrorsExplainWhatWentWrong() {
        assertTrue(MapleIdentityErrors.translate("SECURITY_PROOF_REQUIRED")!!.contains("验证身份"))
        assertEquals("身份验证已过期，请重新验证", MapleIdentityErrors.translate("SECURITY_PROOF_EXPIRED"))
        assertTrue(MapleIdentityErrors.translate("SECURITY_PROOF_CONSUMED")!!.contains("已使用"))
        assertTrue(MapleIdentityErrors.translate("SECURITY_PROOF_CONTEXT_MISMATCH")!!.contains("本次操作不符"))
        assertTrue(MapleIdentityErrors.translate("SECURITY_VERIFICATION_LOCKED")!!.contains("暂时锁定"))
        assertTrue(MapleIdentityErrors.translate("TWOFA_CODE_INVALID")!!.contains("验证码不正确"))
        assertTrue(MapleIdentityErrors.translate("twofa.code_invalid")!!.contains("备用码"))
        assertTrue(MapleIdentityErrors.translate("PASSKEY_RP_ID_UNAVAILABLE")!!.contains("原站点"))
        assertEquals("该账户尚未设置通行密钥", MapleIdentityErrors.translate("No Passkey is registered."))
    }

    @Test
    fun oauthHandlesProviderTemplatesRenderedMessagesAndLegacyCodes() {
        assertEquals(MapleAccountMessages.oauthStateMismatch(), MapleIdentityErrors.translate("State parameter is empty or mismatched"))
        assertEquals(MapleAccountMessages.oauthUnavailable("GitHub"), MapleIdentityErrors.translate("GitHub login and registration has not been enabled by administrator"))
        val expected = "未能获取第三方登录凭证，请重新授权"
        for (provider in listOf("GitHub", "Discord", "{{provider}}", "{{.Provider}}")) {
            assertEquals(expected, MapleIdentityErrors.translate("Failed to get token from $provider, please check settings"))
        }
        assertEquals(expected, MapleIdentityErrors.translate("oauth.token_failed"))
        assertTrue(MapleIdentityErrors.translate("OAUTH_ACCOUNT_MISMATCH")!!.contains("不一致"))
    }

    @Test
    fun progressAndUnrelatedMessagesAreNotIdentityFailures() {
        for (prefix in listOf("", "APP_DEVICE_", "APP_TOKEN_PROOF_")) {
            assertNull(MapleIdentityErrors.translate("${prefix}AUTHORIZATION_PENDING"))
            assertNull(MapleIdentityErrors.translate("${prefix}SLOW_DOWN"))
        }
        assertNull(MapleIdentityErrors.translate(" "))
        assertNull(MapleIdentityErrors.translate("SECURITY_PROOF_NEW_REASON"))
        assertNull(MapleIdentityErrors.translate("Never translate this fragment: token_deleted"))
        assertNull(MapleIdentityErrors.translate("其他服务端提示"))
    }
}
