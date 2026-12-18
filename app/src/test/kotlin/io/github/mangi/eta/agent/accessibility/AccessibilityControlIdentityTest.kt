package io.github.mangi.eta.agent.accessibility

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.os.Process
import io.github.mangi.eta.BuildConfig
import org.robolectric.Shadows.shadowOf
import io.github.mangi.eta.hook.system.isAccessibilityControlRequestValid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 34], application = Application::class)
class AccessibilityControlIdentityTest {
    @Test
    fun immutableCreatorProofAuthenticatesTheAppWithoutTrustingAnIntentUidExtra() {
        val context = RuntimeEnvironment.getApplication()
        val proof = AccessibilityProtectionProtocol.callerIdentity(context)
        shadowOf(proof).setCreatorPackage(BuildConfig.APPLICATION_ID)
        shadowOf(proof).setCreatorUid(Process.myUid())
        val request = Intent(AccessibilityProtectionProtocol.ACTION_SET)
            .putExtra(AccessibilityProtectionProtocol.EXTRA_CALLER_IDENTITY, proof)
        try {
            val uid = AccessibilityProtectionProtocol.legacyCallerUid(request)
            assertEquals(Process.myUid(), uid)
            assertTrue(isAccessibilityControlRequestValid(true, AccessibilityProtectionProtocol.VERSION, uid, Process.myUid()))
            assertFalse(isAccessibilityControlRequestValid(true, AccessibilityProtectionProtocol.VERSION, uid, Process.myUid() + 1))
            assertFalse(isAccessibilityControlRequestValid(false, AccessibilityProtectionProtocol.VERSION, uid, Process.myUid()))
        } finally {
            proof.cancel()
        }
    }

    @Test
    fun missingOrMutableProofDoesNotAuthorizeAControlRequest() {
        val context = RuntimeEnvironment.getApplication()
        val mutable = PendingIntent.getBroadcast(context, 19,
            Intent("mutable-proof").setPackage(context.packageName), PendingIntent.FLAG_MUTABLE)
        shadowOf(mutable).setCreatorPackage(BuildConfig.APPLICATION_ID)
        shadowOf(mutable).setCreatorUid(Process.myUid())
        try {
            assertEquals(-1, AccessibilityProtectionProtocol.legacyCallerUid(Intent().putExtra("uid", Process.myUid())))
            assertEquals(-1, AccessibilityProtectionProtocol.legacyCallerUid(Intent()
                .putExtra(AccessibilityProtectionProtocol.EXTRA_CALLER_IDENTITY, mutable)))
        } finally {
            mutable.cancel()
        }
    }

    @Test
    fun proofIssuedToAnotherPackageIsRejectedEvenWithTheClaimedUid() {
        val context = RuntimeEnvironment.getApplication()
        val proof = PendingIntent.getBroadcast(context, 20,
            Intent("foreign-proof").setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE)
        shadowOf(proof).setCreatorPackage("fixture.other")
        shadowOf(proof).setCreatorUid(Process.myUid())
        try {
            assertEquals(-1, AccessibilityProtectionProtocol.legacyCallerUid(Intent()
                .putExtra(AccessibilityProtectionProtocol.EXTRA_CALLER_IDENTITY, proof)))
        } finally {
            proof.cancel()
        }
    }
}
