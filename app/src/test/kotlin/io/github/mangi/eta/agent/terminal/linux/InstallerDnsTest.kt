package io.github.mangi.eta.agent.terminal.linux

import android.net.ConnectivityManager
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class InstallerDnsTest {
    @Test
    fun installerClientUsesCurrentNetworkResolver() {
        val client = VerifiedArtifactDownloader.defaultHttpClient(RuntimeEnvironment.getApplication())
        assertTrue(client.dns is ActiveNetworkInstallerDns)
    }

    @Test
    fun missingActiveNetworkFallsBackToSystemDns() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context.getSystemService(ConnectivityManager::class.java)).apply {
            setActiveNetworkInfo(null)
            clearAllNetworks()
        }
        val dns = ActiveNetworkInstallerDns(context)
        assertTrue(dns.lookup("localhost").any { it.isLoopbackAddress })
    }
}
