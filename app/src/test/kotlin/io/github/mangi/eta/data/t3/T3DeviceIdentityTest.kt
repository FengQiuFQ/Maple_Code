package io.github.mangi.eta.data.t3

import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class T3DeviceIdentityTest {
    @Test fun canonicalIdentityMatchesReferenceDerivationExactly() {
        val id = StableDeviceIdentity.derive(listOf(IdentitySignal(IdentitySource.OAID, "ABC-12345678"))).id
        val expected = MessageDigest.getInstance("SHA-256")
            .digest("MapleDetect.DeviceIdentity.v1\u0000canonical\u0000oaid\u0000abc12345678".toByteArray()).take(16).toByteArray().toHex()
        assertEquals(expected, id)
        val account = T3DeviceIdentity.accountFor(id, "fixture-key")
        assertEquals(expected.take(8), account.user)
        assertEquals(16, account.password.length)
    }

    @Test fun oaidTakesPriorityOverDrmAndAndroidId() {
        val identity = StableDeviceIdentity.derive(listOf(
            IdentitySignal(IdentitySource.ANDROID_ID, "1234567890abcdef"),
            IdentitySignal(IdentitySource.DRM_ID, "00112233445566778899aabbccddeeff"),
            IdentitySignal(IdentitySource.OAID, "abcdef12345678"),
        ))
        assertEquals(IdentitySource.OAID, identity.matchedSource)
    }

    @Test fun zeroedOaidFallsBackToDrmAndGenericFingerprintNeverBecomesDeviceId() {
        val identity = StableDeviceIdentity.derive(listOf(
            IdentitySignal(IdentitySource.OAID, "00000000-0000-0000-0000-000000000000"),
            IdentitySignal(IdentitySource.DRM_ID, "00112233445566778899aabbccddeeff"),
        ))
        assertEquals(IdentitySource.DRM_ID, identity.matchedSource)
        assertThrows(IllegalStateException::class.java) {
            StableDeviceIdentity.derive(listOf(IdentitySignal(IdentitySource.BUILD_FINGERPRINT, "generic/phone/build")))
        }
    }

    @Test fun cachedIdentitySurvivesSignalChangesAndPasswordSurvivesReinstall() {
        val old = "0123456789abcdef0123456789abcdef"
        val identity = StableDeviceIdentity.derive(listOf(IdentitySignal(IdentitySource.ANDROID_ID, "abcdef1234567890")), StoredDeviceIdentity(old, emptySet(), "oaid"))
        assertEquals(old, identity.id)
        assertEquals(T3DeviceIdentity.accountFor(old, "fixture-key").password, T3DeviceIdentity.accountFor(old, "fixture-key").password)
        assertNotEquals(T3DeviceIdentity.accountFor(old, "fixture-key").password, T3DeviceIdentity.accountFor(old, "other-app").password)
    }
}
