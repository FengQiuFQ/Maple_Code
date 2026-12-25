package io.github.mangi.eta.agent.terminal.linux

import android.app.Application
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.model.FrameworkMethod
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.internal.bytecode.InstrumentationConfiguration
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream

@RunWith(PinnedLinuxToolInstallerTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PinnedLinuxToolInstallerPrefetchTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun installationConsumesTheVerifiedPrefetchWithoutDownloadingAgain() = runBlocking {
        val fixture = fixture()
        val cached = CompletableDeferred<Unit>()
        val prefetch = launch(Dispatchers.IO) {
            fixture.installer.prefetchNode(InstallLogSink { if (it.contains("sha256 verified")) cached.complete(Unit) })
        }
        try {
            withTimeout(5_000) { cached.await() }
            assertTrue(fixture.archive.isFile)
            assertNull(withContext(Dispatchers.IO) { fixture.install() })
            assertEquals(1, fixture.calls.get())
            assertEquals("node fixture\n", File(fixture.rootfs, "usr/local/bin/node").readText())
            assertFalse(fixture.archive.exists())
        } finally {
            prefetch.cancelAndJoin()
        }
    }

    @Test
    fun modifiedPrefetchIsCheckedAndDownloadedAgainBeforeActivation() = runBlocking {
        val fixture = fixture()
        val cached = CompletableDeferred<Unit>()
        val prefetch = launch(Dispatchers.IO) {
            fixture.installer.prefetchNode(InstallLogSink { if (it.contains("sha256 verified")) cached.complete(Unit) })
        }
        try {
            withTimeout(5_000) { cached.await() }
            fixture.archive.writeBytes(ByteArray(fixture.archive.length().toInt()))
            assertNull(withContext(Dispatchers.IO) { fixture.install() })
            assertEquals(2, fixture.calls.get())
            assertEquals("node fixture\n", File(fixture.rootfs, "usr/local/bin/node").readText())
        } finally {
            prefetch.cancelAndJoin()
        }
    }

    @Test
    fun failedPrefetchLeavesTheNormalInstallAbleToRetry() = runBlocking {
        val fixture = fixture(failFirst = true)
        withTimeout(5_000) { withContext(Dispatchers.IO) { fixture.installer.prefetchNode() } }
        assertFalse(fixture.archive.exists())

        assertNull(withContext(Dispatchers.IO) { fixture.install() })

        assertEquals(2, fixture.calls.get())
        assertFalse(fixture.archive.exists())
    }

    @Test
    fun cancellationRemovesAnUnconsumedVerifiedPrefetch() = runBlocking {
        val fixture = fixture()
        val cached = CompletableDeferred<Unit>()
        val prefetch = launch(Dispatchers.IO) {
            fixture.installer.prefetchNode(InstallLogSink { if (it.contains("sha256 verified")) cached.complete(Unit) })
        }
        try {
            withTimeout(5_000) { cached.await() }
            assertTrue(fixture.archive.isFile)
        } finally {
            prefetch.cancelAndJoin()
        }
        assertFalse(fixture.archive.exists())
        assertFalse(fixture.rootfs.exists())
    }

    private fun fixture(failFirst: Boolean = false): Fixture {
        val context = RuntimeEnvironment.getApplication()
        val bytes = ByteArrayOutputStream().apply {
            XZOutputStream(this, LZMA2Options()).use { xz ->
                TarArchiveOutputStream(xz).use { tar ->
                    listOf("node", "npm", "npx").forEach { command ->
                        val body = "$command fixture\n".toByteArray()
                        tar.putArchiveEntry(TarArchiveEntry("node/bin/$command").apply { size = body.size.toLong(); mode = 493 })
                        tar.write(body)
                        tar.closeArchiveEntry()
                    }
                }
            }
        }.toByteArray()
        val artifact = VerifiedArtifact(
            id = "node-fixture",
            version = "fixture",
            fileName = "${temporary.root.name}.tar.xz",
            url = "https://fixture.invalid/node.tar.xz",
            sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) },
            sizeBytes = bytes.size.toLong(),
        )
        val calls = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val status = if (calls.incrementAndGet() == 1 && failFirst) 503 else 200
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("fixture").body(bytes.toResponseBody()).build()
        }.build()
        val installer = PinnedLinuxToolInstaller(context, client) { _, _, _ -> artifact }
        val rootfs = object : File(temporary.root, "terminal-user/proot/debian/rootfs") {
            override fun getAbsolutePath(): String = super.getAbsolutePath().replace('\\', '/')
        }
        return Fixture(installer, File(context.cacheDir, "linux-installer/profiles/${artifact.fileName}.download"), rootfs, calls)
    }

    private class Fixture(
        val installer: PinnedLinuxToolInstaller,
        val archive: File,
        val rootfs: File,
        val calls: AtomicInteger,
    ) {
        suspend fun install(): InstallFailure? = installer.install(ManagedLinuxTool.NODE, LinuxDistribution.DEBIAN, rootfs) { _, _ -> }
    }
}

/** Android SDK 的旧版 compress 类不参与这些归档测试，统一使用应用声明的依赖版本。 */
class PinnedLinuxToolInstallerTestRunner(testClass: Class<*>) : RobolectricTestRunner(testClass) {
    override fun createClassLoaderConfig(method: FrameworkMethod): InstrumentationConfiguration =
        InstrumentationConfiguration.Builder(super.createClassLoaderConfig(method))
            // Robolectric's sandbox cache key includes excluded classes but not excluded packages.
            .doNotAcquireClass(TarArchiveEntry::class.java)
            .doNotAcquirePackage("org.apache.commons.compress.")
            .build()
}
