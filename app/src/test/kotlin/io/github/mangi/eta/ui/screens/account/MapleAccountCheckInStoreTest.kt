package io.github.mangi.eta.ui.screens.account

import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.account.MapleCheckInStatus
import io.github.mangi.eta.data.account.MapleFailureKind
import io.github.mangi.eta.data.account.MapleHumanVerificationRequest
import io.github.mangi.eta.data.account.MapleHumanVerificationTokens
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleServiceStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test

class MapleAccountCheckInStoreTest {
    @Test
    fun checkInWaitsForItsOwnProofAndIgnoresDuplicateReceiptsAndClicks() = fixture {
        store.performCheckIn()
        store.performCheckIn()
        val request = requireNotNull(auth.humanVerification)
        assertEquals("checkin", request.scope.wireValue)
        assertTrue(submissions.isEmpty())
        receive(request, scope = "login")
        assertTrue(submissions.isEmpty())
        receive(request)
        receive(request)
        assertEquals(listOf(MapleHumanVerificationTokens("checkin-proof")), submissions)
        assertEquals(50L, store.checkInReward)
        assertEquals(1, statusReads)
        assertNull(auth.humanVerification)
        assertFalse(store.checkingIn)
    }

    @Test
    fun checkInUsesHardwareProofWithoutOpeningTheWebView() = fixture {
        service = service.copy(androidAttestationEnabled = true)
        deviceProof = MapleHumanVerificationTokens(attestationToken = "device-proof")
        store.performCheckIn()
        assertEquals(listOf(deviceProof), submissions)
        assertNull(auth.humanVerification)
    }

    @Test
    fun failedHardwareVerificationFallsBackToTheSameCheckInScope() = fixture {
        service = service.copy(androidAttestationEnabled = true)
        store.performCheckIn()
        val request = requireNotNull(auth.humanVerification)
        assertTrue(request.background)
        assertEquals("checkin", request.scope.wireValue)
        receive(request)
        assertEquals(1, submissions.size)
    }

    @Test
    fun cancellingVerificationDoesNotSubmitAndRejectsLateMessages() = fixture {
        store.performCheckIn()
        val request = requireNotNull(auth.humanVerification)
        store.cancelCheckIn()
        receive(request)
        assertTrue(submissions.isEmpty())
        assertFalse(store.checkingIn)
        assertNull(auth.humanVerification)
    }

    @Test
    fun resetDuringVerificationClearsTheOldAccountAndDiscardsItsProof() = fixture {
        store.performCheckIn()
        val request = requireNotNull(auth.humanVerification)
        store.reset()
        receive(request)
        assertTrue(submissions.isEmpty())
        assertEquals(MapleCheckInLoad.Idle, store.checkIn)
        assertNull(store.checkInReward)
    }

    @Test
    fun rejectedCheckInIsNotReplayedAndRetryObtainsFreshVerification() = fixture {
        result = MapleResult.Failure(MapleFailureKind.Rejected, "Verification expired")
        store.performCheckIn()
        val first = requireNotNull(auth.humanVerification)
        receive(first)
        assertEquals("Verification expired", store.checkInError)
        assertNull(store.checkInReward)
        assertEquals(1, submissions.size)
        assertEquals(0, statusReads)
        store.performCheckIn()
        val second = requireNotNull(auth.humanVerification)
        assertNotEquals(first.nonce, second.nonce)
        receive(first)
        assertEquals(1, submissions.size)
        receive(second)
        assertEquals(2, submissions.size)
    }

    private class Fixture {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var service = MapleServiceStatus.Default.copy(humanVerificationRequired = true, turnstileEnabled = true)
        var deviceProof: MapleHumanVerificationTokens? = null
        var result: MapleResult<Long> = MapleResult.Success(50L)
        val submissions = mutableListOf<MapleHumanVerificationTokens?>()
        var statusReads = 0
        val auth = MapleAuthStore(scope, readStatus = { MapleResult.Success(service) }, verifyDeviceRequest = { deviceProof })
        val store = MapleAccountOverviewStore(
            scope,
            verifyCheckIn = auth::verifyCheckIn,
            checkInRequest = { proof -> submissions += proof; result },
            readCheckIn = { statusReads++; MapleResult.Success(MapleCheckInStatus(true, 1, 50L)) },
        )

        fun receive(request: MapleHumanVerificationRequest, scope: String = request.scope.wireValue) {
            auth.receiveHumanVerification(request, MapleBrand.ACCOUNT_BASE_URL, true,
                """{"type":"maple.human.verified","version":1,"nonce":"${request.nonce}","scope":"$scope","turnstile_token":"checkin-proof","cap_token":""}""")
        }
    }

    private fun fixture(assertions: Fixture.() -> Unit) {
        val fixture = Fixture()
        try { fixture.assertions() } finally { fixture.scope.cancel() }
    }
}
