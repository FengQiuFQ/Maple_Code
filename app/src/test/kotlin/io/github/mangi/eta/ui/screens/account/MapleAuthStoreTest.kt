package io.github.mangi.eta.ui.screens.account

import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.account.MapleFailureKind
import io.github.mangi.eta.data.account.MapleHumanVerification
import io.github.mangi.eta.data.account.MapleHumanVerificationRequest
import io.github.mangi.eta.data.account.MapleHumanVerificationScope
import io.github.mangi.eta.data.account.MapleHumanVerificationTokens
import io.github.mangi.eta.data.account.MapleOAuthRequest
import io.github.mangi.eta.data.account.MapleRegisterRequest
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleServiceStatus
import io.github.mangi.eta.data.account.MapleSignInResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapleAuthStoreTest {
    @Test
    fun emailSuccessMessageAppearsOnlyAfterTheSendActuallySucceeds() = fixture {
        sendCodeResult = MapleResult.Failure(MapleFailureKind.Server, "Mail delivery failed")
        store.sendCode("maple@example.invalid")
        assertNull(store.codeSentTo)
        verify(challenge())
        assertNull(store.codeSentTo)
        assertEquals("Mail delivery failed", store.codeError)
        assertEquals(0, store.cooldownSeconds)
        sendCodeResult = MapleResult.Success(Unit)
        store.sendCode("maple@example.invalid")
        assertNull(store.codeSentTo)
        verify(challenge())
        assertEquals("maple@example.invalid", store.codeSentTo)
    }

    @Test
    fun registrationPreservesLeadingZeroesAndRejectsNonNumericCodesBeforeVerification() = fixture {
        listOf("12ab34", "１２３４５６", "12345", "1234567").forEach { code ->
            store.register(registration.copy(verificationCode = code), "password", "Mismatch") {}
            assertTrue(registrations.isEmpty())
            assertNull(store.humanVerification)
            assertNotNull(store.registerError)
        }
        store.register(registration.copy(verificationCode = "001234"), "password", "Mismatch") {}
        verify(challenge())
        assertEquals("001234", registrations.single().first.verificationCode)
    }
    @Test
    fun signInReadsFreshStatusAndConsumesProofOnce() = fixture {
        store.signIn(" maple ", "password")
        val request = challenge()
        assertEquals(MapleHumanVerificationScope.Login, request.scope)
        assertEquals(listOf(true), statusReads)
        assertTrue(store.busy)
        store.signIn("other", "other-password")
        assertTrue(signIns.isEmpty())

        verify(request)
        verify(request)
        assertEquals(1, signIns.size)
        assertEquals("maple", signIns.single().first)
        assertEquals(MapleHumanVerificationTokens("proof"), signIns.single().second)
        assertNull(store.humanVerification)
        assertFalse(store.busy)
    }

    @Test
    fun wrongOriginFrameNonceAndScopeDoNotSubmit() = fixture {
        store.signIn("maple", "password")
        val request = challenge()
        store.receiveHumanVerification(request, "https://example.invalid", true, message(request))
        store.receiveHumanVerification(request, MapleBrand.ACCOUNT_BASE_URL, false, message(request))
        store.receiveHumanVerification(request, MapleBrand.ACCOUNT_BASE_URL, true, message(request.copy(nonce = "wrong")))
        store.receiveHumanVerification(
            request, MapleBrand.ACCOUNT_BASE_URL, true, message(request.copy(scope = MapleHumanVerificationScope.Email)),
        )
        assertTrue(signIns.isEmpty())
        assertEquals(request, store.humanVerification)
        verify(request)
        assertEquals(1, signIns.size)
    }

    @Test
    fun cancellationInvalidatesLateReceipt() = fixture {
        store.signIn("maple", "password")
        val request = challenge()
        store.cancelNativeAction()
        verify(request)
        assertTrue(signIns.isEmpty())
        assertNull(store.humanVerification)
        assertFalse(store.busy)
    }

    @Test
    fun tabSwitchInvalidatesPendingOperation() = fixture {
        store.signIn("maple", "password")
        val request = challenge()
        store.selectTab(MapleAuthTab.Register)
        verify(request)
        assertEquals(MapleAuthTab.Register, store.tab)
        assertTrue(signIns.isEmpty())
        assertFalse(store.busy)
    }

    @Test
    fun invalidRegistrationFieldsNeverStartVerificationOrSubmit() = fixture {
        for ((input, expected) in listOf(
            registration.copy(username = " 　") to "请输入用户名",
            registration.copy(username = "枫".repeat(21)) to "用户名最多 20 个字符",
            registration.copy(password = "123456🍁") to "密码至少需要 8 个字符",
            registration.copy(password = "密".repeat(129)) to "密码最多 128 个字符",
        )) {
            store.register(input, input.password, "mismatch") { error("Registration was submitted") }
            assertEquals(expected, store.registerError)
            assertFalse(store.busy)
            assertNull(store.humanVerification)
            store.onAuthFieldsEdited()
            assertNull(store.registerError)
        }
        assertTrue(statusReads.isEmpty())
        assertTrue(deviceChecks.isEmpty())
        assertTrue(registrations.isEmpty())
    }

    @Test
    fun registrationCountsUnicodeCharactersAndLeavesPasswordWhitespaceIntact() = fixture {
        for ((name, password) in listOf(" 枫 " to " 123456 ", "🍁".repeat(20) to "🍁".repeat(128))) {
            val input = registration.copy(username = name, password = password)
            store.register(input, password, "mismatch") { assertEquals(name.trim(), it) }
            verify(challenge())
            assertEquals(input, registrations.last().first)
        }
        assertEquals(2, registrations.size)
    }

    @Test
    fun registrationPolicyDoesNotBlockExistingPasswordsOrEmailLogin() = fixture {
        store.signIn("longemailaddress@example.com", "short")
        verify(challenge())
        assertEquals("longemailaddress@example.com", signIns.single().first)
    }

    @Test
    fun passwordMismatchIsRejectedBeforeVerification() = fixture {
        store.register(registration, "different", "mismatch") { error("Registration was submitted") }
        assertEquals("mismatch", store.registerError)
        assertTrue(statusReads.isEmpty())
        assertTrue(registrations.isEmpty())
        assertNull(store.humanVerification)
    }

    @Test
    fun registrationUsesItsOwnProofThenReturnsToSignIn() = fixture {
        var registered: String? = null
        store.selectTab(MapleAuthTab.Register)
        store.register(registration, registration.password, "mismatch") { registered = it }
        val request = challenge()
        assertEquals(MapleHumanVerificationScope.Register, request.scope)
        verify(request)
        assertEquals(listOf(registration to MapleHumanVerificationTokens("proof")), registrations)
        assertEquals("maple", registered)
        assertEquals(MapleAuthTab.SignIn, store.tab)
        assertTrue(signIns.isEmpty())
    }

    @Test
    fun emailVerificationBlocksConcurrentActionsAndStartsRealCooldown() = fixture {
        store.sendCode(" maple@example.invalid ")
        val request = challenge()
        assertEquals(MapleHumanVerificationScope.Email, request.scope)
        store.signIn("maple", "password")
        store.sendCode("other@example.invalid")
        assertTrue(signIns.isEmpty())
        verify(request)
        assertEquals(listOf("maple@example.invalid" to MapleHumanVerificationTokens("proof")), sentCodes)
        assertEquals("maple@example.invalid", store.codeSentTo)
        assertEquals(60, store.cooldownSeconds)
        store.sendCode("maple@example.invalid")
        assertEquals(1, sentCodes.size)
    }

    @Test
    fun retryCreatesNewNonceWithoutReplayingOriginalRequest() = fixture {
        store.signIn("maple", "password")
        val old = challenge()
        store.failHumanVerification(old, MapleHumanVerificationFailure.Loading("HTTP 503"))
        store.retryHumanVerification()
        val fresh = challenge()
        assertNotEquals(old.nonce, fresh.nonce)
        assertEquals(listOf(true, true), statusReads)
        verify(old)
        assertTrue(signIns.isEmpty())
        verify(fresh)
        assertEquals(1, signIns.size)
    }

    @Test
    fun expiredProofDoesNotSubmitAndRetryRequiresNewReceipt() = fixture {
        store.signIn("maple", "password")
        val old = challenge()
        now += MapleHumanVerification.MAX_AGE_MILLIS
        verify(old)
        assertEquals(MapleHumanVerificationFailure.Expired, store.humanVerificationFailure)
        assertTrue(signIns.isEmpty())
        store.retryHumanVerification()
        val fresh = challenge()
        assertNull(store.humanVerificationFailure)
        verify(fresh)
        assertEquals(1, signIns.size)
    }

    @Test
    fun failedApiIsNotReplayedAndNextAttemptNeedsNewProof() = fixture {
        signInResult = MapleSignInResult.Failure(MapleFailureKind.Network, "Connection closed")
        store.signIn("maple", "password")
        val old = challenge()
        verify(old)
        assertEquals("Connection closed", store.signInError)
        assertEquals(1, signIns.size)
        store.retryHumanVerification()
        assertEquals(1, signIns.size)
        store.signIn("maple", "password")
        val fresh = challenge()
        assertNotEquals(old.nonce, fresh.nonce)
        verify(old)
        assertEquals(1, signIns.size)
        verify(fresh)
        assertEquals(2, signIns.size)
    }

    @Test
    fun statusFailureDoesNotSubmitAndShowsReturnedReason() = fixture {
        serviceResult = MapleResult.Failure(MapleFailureKind.Network, "Service offline")
        store.signIn("maple", "password")
        assertEquals("Service offline", store.signInError)
        assertTrue(signIns.isEmpty())
        assertFalse(store.busy)
        assertNull(store.humanVerification)
    }

    @Test
    fun verificationDisabledUsesOriginalNativeSubmission() = fixture {
        serviceResult = MapleResult.Success(MapleServiceStatus.Default)
        store.signIn("maple", "password")
        assertEquals(listOf("maple" to null), signIns)
        assertNull(store.humanVerification)
        assertEquals(listOf(true), statusReads)
        assertTrue(deviceChecks.isEmpty())
    }

    @Test
    fun deviceProofSkipsWebViewAndEachActionGetsItsOwnProof() = fixture {
        serviceResult = MapleResult.Success(requiredStatus.copy(androidAttestationEnabled = true))
        deviceProof = { MapleHumanVerificationTokens(attestationToken = "device-proof-${deviceChecks.size}") }
        store.signIn("maple", "password")
        store.sendCode("maple@example.invalid")
        store.register(registration, registration.password, "mismatch") {}
        store.startOAuth("github")

        assertEquals(listOf(MapleHumanVerificationScope.Login, MapleHumanVerificationScope.Email,
            MapleHumanVerificationScope.Register, MapleHumanVerificationScope.Login), deviceChecks)
        assertEquals("device-proof-1", signIns.single().second?.attestationToken)
        assertEquals("device-proof-2", sentCodes.single().second?.attestationToken)
        assertEquals("device-proof-3", registrations.single().second?.attestationToken)
        assertEquals("device-proof-4", oauthCalls.single().second?.attestationToken)
        assertNull(store.humanVerification)
        assertFalse(store.humanVerificationVisible)
        assertFalse(store.busy)
        assertEquals(listOf(true, true, true, true), statusReads)
    }

    @Test
    fun deviceFailureFallsBackSilentlyUntilTheProviderRequestsInteraction() = fixture {
        serviceResult = MapleResult.Success(requiredStatus.copy(androidAttestationEnabled = true))
        store.signIn("maple", "password")
        val request = challenge()
        assertEquals(listOf(MapleHumanVerificationScope.Login), deviceChecks)
        assertTrue(request.background)
        assertFalse(store.humanVerificationVisible)
        interact(request)
        interact(request)
        assertTrue(store.humanVerificationVisible)
        assertEquals(request, store.humanVerification)
        assertTrue(signIns.isEmpty())
        verify(request)
        assertEquals(MapleHumanVerificationTokens("proof"), signIns.single().second)
        assertFalse(store.humanVerificationVisible)
    }

    @Test
    fun webVerificationWithoutInteractionCanCompleteInBackground() = fixture {
        serviceResult = MapleResult.Success(requiredStatus.copy(androidAttestationEnabled = true))
        store.signIn("maple", "password")
        assertEquals(listOf(MapleHumanVerificationScope.Login), deviceChecks)
        assertFalse(store.humanVerificationVisible)
        verify(challenge())
        assertEquals(1, signIns.size)
        assertFalse(store.humanVerificationVisible)
    }

    @Test
    fun failedBackgroundCheckShowsRetryAndNewRequestResetsInteraction() = fixture {
        serviceResult = MapleResult.Success(requiredStatus.copy(androidAttestationEnabled = true))
        store.signIn("maple", "password")
        val old = challenge()
        store.failHumanVerification(old, MapleHumanVerificationFailure.Rejected)
        assertTrue(store.humanVerificationVisible)
        store.retryHumanVerification()
        val fresh = challenge()
        assertNotEquals(old, fresh)
        assertFalse(store.humanVerificationVisible)
        interact(old)
        assertFalse(store.humanVerificationVisible)
        interact(fresh)
        assertTrue(store.humanVerificationVisible)
        store.cancelNativeAction()
        interact(fresh)
        assertFalse(store.humanVerificationVisible)
        assertTrue(signIns.isEmpty())
    }

    @Test
    fun legacyConfigurationKeepsVerificationVisibleWithoutTheInteractionExtension() = fixture {
        store.signIn("maple", "password")
        val request = challenge()
        assertFalse(request.background)
        assertTrue(store.humanVerificationVisible)
        assertTrue(deviceChecks.isEmpty())
        store.failHumanVerification(request, MapleHumanVerificationFailure.Rejected)
        store.retryHumanVerification()
        assertFalse(challenge().background)
        assertTrue(store.humanVerificationVisible)
    }

    @Test
    fun retryMayUseNewDeviceProofWithoutReplayingAccountOperation() = fixture {
        serviceResult = MapleResult.Success(requiredStatus.copy(androidAttestationEnabled = true))
        store.signIn("maple", "password")
        val old = challenge()
        store.failHumanVerification(old, MapleHumanVerificationFailure.Rejected)
        deviceProof = { MapleHumanVerificationTokens(attestationToken = "fresh-device-proof") }
        store.retryHumanVerification()
        verify(old)
        assertEquals(2, deviceChecks.size)
        assertEquals("fresh-device-proof", signIns.single().second?.attestationToken)
        assertNull(store.humanVerification)
    }

    @Test
    fun deviceFailureWithoutConfiguredFallbackNeverSubmitsUnverifiedAction() = fixture {
        serviceResult = MapleResult.Success(MapleServiceStatus.Default.copy(androidAttestationEnabled = true))
        store.signIn("maple", "password")
        assertEquals(listOf(MapleHumanVerificationScope.Login), deviceChecks)
        assertTrue(signIns.isEmpty())
        assertNotNull(store.signInError)
        assertFalse(store.busy)
        assertNull(store.humanVerification)
    }

    @Test
    fun fieldEditAndPageCancellationDiscardLateHardwareProof() = fixture {
        serviceResult = MapleResult.Success(requiredStatus.copy(androidAttestationEnabled = true))
        val reply = CompletableDeferred<MapleHumanVerificationTokens?>()
        deviceProof = { withContext(NonCancellable) { reply.await() } }
        store.signIn("maple", "password")
        assertTrue(store.busy)
        store.cancelNativeAction()
        reply.complete(MapleHumanVerificationTokens(attestationToken = "late"))
        assertTrue(signIns.isEmpty())
        assertNull(store.humanVerification)
        assertFalse(store.busy)
    }

    @Test
    fun tabSwitchDuringHardwareCheckCancelsTheOldForm() = fixture {
        serviceResult = MapleResult.Success(requiredStatus.copy(androidAttestationEnabled = true))
        val reply = CompletableDeferred<MapleHumanVerificationTokens?>()
        deviceProof = { withContext(NonCancellable) { reply.await() } }
        store.signIn("maple", "password")
        store.selectTab(MapleAuthTab.Register)
        reply.complete(null)
        assertEquals(MapleAuthTab.Register, store.tab)
        assertTrue(signIns.isEmpty())
        assertNull(store.humanVerification)
        assertFalse(store.busy)
    }

    @Test
    fun oauthCancellationDuringHardwareCheckDiscardsLateProof() = fixture {
        serviceResult = MapleResult.Success(requiredStatus.copy(androidAttestationEnabled = true))
        val reply = CompletableDeferred<MapleHumanVerificationTokens?>()
        deviceProof = { withContext(NonCancellable) { reply.await() } }
        store.startOAuth("github")
        store.cancelOAuth()
        reply.complete(MapleHumanVerificationTokens(attestationToken = "late"))
        assertEquals(MapleOAuthPhase.Cancelled, store.oauth)
        assertTrue(oauthCalls.isEmpty())
        assertNull(store.humanVerification)
        assertFalse(store.busy)
    }

    @Test
    fun cancelDuringStatusRefreshPreventsChallengeAndSubmission() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val status = CompletableDeferred<MapleResult<MapleServiceStatus>>()
        var submitted = false
        val store = MapleAuthStore(
            scope = scope,
            readStatus = { status.await() },
            signInRequest = { _, _, _ -> submitted = true; MapleSignInResult.Success },
        )
        try {
            store.signIn("maple", "password")
            assertTrue(store.busy)
            store.cancelNativeAction()
            status.complete(MapleResult.Success(requiredStatus))
            assertNull(store.humanVerification)
            assertFalse(submitted)
            assertFalse(store.busy)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun verificationPageDoesNotNavigateOutsideBoundPage() = fixture {
        store.signIn("maple", "password")
        val request = challenge()
        val url = MapleHumanVerification.verificationUrl(request)
        assertTrue(isHumanVerificationPage(request, url))
        assertFalse(isHumanVerificationPage(request, "https://example.invalid/app/human-check"))
        assertFalse(isHumanVerificationPage(request, "${MapleBrand.ACCOUNT_BASE_URL}/login"))
        assertFalse(isHumanVerificationPage(request, "$url&scope=register"))
        assertFalse(isHumanVerificationPage(request, "$url#other"))
        assertFalse(isHumanVerificationPage(request, url.replace("https://", "https://@")))
        assertFalse(isHumanVerificationPage(request, "intent://verification"))
    }

    @Test
    fun oauthWaitsForFreshLoginProofAndDispatchesStateOnlyOnce() = fixture {
        store.startOAuth("github")
        val request = challenge()
        assertEquals(MapleHumanVerificationScope.Login, request.scope)
        assertEquals(listOf(true), statusReads)
        assertEquals(MapleOAuthPhase.Starting, store.oauth)
        assertTrue(store.busy)
        store.startOAuth("github")
        store.signIn("maple", "password")
        assertTrue(oauthCalls.isEmpty())
        verify(request)
        verify(request)
        assertEquals(listOf("github" to MapleHumanVerificationTokens("proof")), oauthCalls)
        assertTrue(store.oauth is MapleOAuthPhase.Authorizing)
        assertTrue(signIns.isEmpty())
        assertNull(store.humanVerification)
        assertFalse(store.busy)
    }

    @Test
    fun oauthCancellationEndsStartingAndDiscardsLateReceipt() = fixture {
        store.startOAuth("github")
        val request = challenge()
        store.cancelOAuth()
        verify(request)
        assertEquals(MapleOAuthPhase.Cancelled, store.oauth)
        assertTrue(oauthCalls.isEmpty())
        assertNull(store.humanVerification)
        assertFalse(store.busy)
    }

    @Test
    fun oauthRetryAfterCancellationRequiresFreshNonceAndNewState() = fixture {
        store.startOAuth("github")
        val cancelled = challenge()
        store.cancelOAuth()
        store.startOAuth("github")
        val retry = challenge()
        assertNotEquals(cancelled.nonce, retry.nonce)
        verify(cancelled)
        assertTrue(oauthCalls.isEmpty())
        verify(retry)
        val firstState = (store.oauth as MapleOAuthPhase.Authorizing).request.state
        store.cancelOAuth()
        store.startOAuth("github")
        val another = challenge()
        assertNotEquals(retry.nonce, another.nonce)
        verify(another)
        val secondState = (store.oauth as MapleOAuthPhase.Authorizing).request.state
        assertNotEquals(firstState, secondState)
        assertEquals(2, oauthCalls.size)
    }

    @Test
    fun oauthHumanRetryRefreshesNonceWithoutDispatchingStateUntilVerified() = fixture {
        store.startOAuth("github")
        val old = challenge()
        store.failHumanVerification(old, MapleHumanVerificationFailure.Rejected)
        store.retryHumanVerification()
        val fresh = challenge()
        assertNotEquals(old.nonce, fresh.nonce)
        assertEquals(listOf(true, true), statusReads)
        verify(old)
        assertTrue(oauthCalls.isEmpty())
        verify(fresh)
        assertEquals(1, oauthCalls.size)
    }

    @Test
    fun oauthStatusFailureEndsWithReasonAndDoesNotCreateState() = fixture {
        serviceResult = MapleResult.Failure(MapleFailureKind.Network, "Service offline")
        store.startOAuth("github")
        assertEquals(MapleOAuthPhase.Failed("Service offline"), store.oauth)
        assertTrue(oauthCalls.isEmpty())
        assertFalse(store.busy)
        assertNull(store.humanVerification)
    }

    @Test
    fun oauthStateFailureDoesNotAutomaticallyReplayProof() = fixture {
        oauthFailure = MapleResult.Failure(MapleFailureKind.Network, "State request interrupted")
        store.startOAuth("github")
        val first = challenge()
        verify(first)
        assertEquals(MapleOAuthPhase.Failed("State request interrupted"), store.oauth)
        verify(first)
        store.retryHumanVerification()
        assertEquals(1, oauthCalls.size)
        store.startOAuth("github")
        val second = challenge()
        assertNotEquals(first.nonce, second.nonce)
        assertEquals(1, oauthCalls.size)
        verify(second)
        assertEquals(2, oauthCalls.size)
    }

    @Test
    fun oauthWithoutHumanCheckKeepsNativeStatePath() = fixture {
        serviceResult = MapleResult.Success(MapleServiceStatus.Default)
        store.startOAuth("github")
        assertEquals(listOf("github" to null), oauthCalls)
        assertTrue(store.oauth is MapleOAuthPhase.Authorizing)
        assertNull(store.humanVerification)
    }

    @Test
    fun oauthCancellationDuringStateRequestDiscardsLateResponse() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val reply = CompletableDeferred<MapleResult<MapleOAuthRequest>>()
        var requests = 0
        val store = MapleAuthStore(
            scope = scope,
            readStatus = { MapleResult.Success(MapleServiceStatus.Default) },
            oauthRequest = { _, _ ->
                requests++
                withContext(NonCancellable) { reply.await() }
            },
        )
        try {
            store.startOAuth("github")
            assertEquals(1, requests)
            store.cancelOAuth()
            reply.complete(MapleResult.Success(oauthResponse("github", "late")))
            assertEquals(MapleOAuthPhase.Cancelled, store.oauth)
            assertFalse(store.busy)
        } finally {
            scope.cancel()
        }
    }

    private class Fixture {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var now = 10_000L
        var serviceResult: MapleResult<MapleServiceStatus> = MapleResult.Success(requiredStatus)
        var signInResult: MapleSignInResult = MapleSignInResult.Success
        var sendCodeResult: MapleResult<Unit> = MapleResult.Success(Unit)
        val statusReads = mutableListOf<Boolean>()
        val signIns = mutableListOf<Pair<String, MapleHumanVerificationTokens?>>()
        val sentCodes = mutableListOf<Pair<String, MapleHumanVerificationTokens?>>()
        val registrations = mutableListOf<Pair<MapleRegisterRequest, MapleHumanVerificationTokens?>>()
        val oauthCalls = mutableListOf<Pair<String, MapleHumanVerificationTokens?>>()
        val deviceChecks = mutableListOf<MapleHumanVerificationScope>()
        var deviceProof: suspend (MapleHumanVerificationScope) -> MapleHumanVerificationTokens? = { null }
        var oauthFailure: MapleResult.Failure? = null
        val store = MapleAuthStore(
            scope = scope,
            clock = { now },
            readStatus = { force -> statusReads += force; serviceResult },
            signInRequest = { username, _, proof -> signIns += username to proof; signInResult },
            sendCodeRequest = { email, proof -> sentCodes += email to proof; sendCodeResult },
            registerRequest = { request, proof -> registrations += request to proof; MapleResult.Success(Unit) },
            oauthRequest = { providerId, proof ->
                oauthCalls += providerId to proof
                oauthFailure ?: MapleResult.Success(oauthResponse(providerId, "state-${oauthCalls.size}"))
            },
            verifyDeviceRequest = { action -> deviceChecks += action; deviceProof(action) },
        )

        fun challenge(): MapleHumanVerificationRequest {
            assertNotNull(store.humanVerification)
            return requireNotNull(store.humanVerification)
        }

        fun verify(request: MapleHumanVerificationRequest) {
            store.receiveHumanVerification(request, MapleBrand.ACCOUNT_BASE_URL, true, message(request))
        }

        fun interact(request: MapleHumanVerificationRequest) {
            store.receiveHumanVerification(request, MapleBrand.ACCOUNT_BASE_URL, true,
                """{"type":"maple.human.interaction","version":1,"nonce":"${request.nonce}","scope":"${request.scope.wireValue}"}""")
        }
    }

    companion object {
        private val requiredStatus = MapleServiceStatus.Default.copy(humanVerificationRequired = true, turnstileEnabled = true)
        private val registration = MapleRegisterRequest("maple", "password", "maple@example.invalid", "123456", "")

        private fun oauthResponse(providerId: String, state: String) = MapleOAuthRequest(
            providerId = providerId,
            providerName = "GitHub",
            authorizeUrl = "https://github.com/login/oauth/authorize?state=$state",
            state = state,
            callbackHosts = setOf("mapleai.dev"),
            callbackPath = "/oauth/$providerId",
            allowedHostSuffixes = setOf("github.com"),
            expiresAtSeconds = 1_000,
        )

        private fun fixture(block: Fixture.() -> Unit) {
            val fixture = Fixture()
            try {
                fixture.block()
            } finally {
                fixture.scope.cancel()
            }
        }

        private fun message(request: MapleHumanVerificationRequest): String =
            """{"type":"maple.human.verified","version":1,"nonce":"${request.nonce}","scope":"${request.scope.wireValue}","turnstile_token":"proof","cap_token":""}"""
    }
}
