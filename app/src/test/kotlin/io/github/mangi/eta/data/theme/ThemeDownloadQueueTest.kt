package io.github.mangi.eta.data.theme

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import java.io.File
import java.util.ArrayDeque
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class ThemeDownloadQueueTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun cloudRestoreFindsANewVersionByRepositoryIdAndReusesIt() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var requests = 0
        try {
            val repo = service(scope, responseCode = { requests++; 200 }, catalog = """
                [{"id":"leaf","name":"Leaf","version":"2","download_url":"https://example.test/leaf.fpt"}]
            """.trimIndent())
            val installed = repo.ensureInstalled(ThemeSource.FINASU_ID, "old-key", "leaf")
            assertEquals("leaf", installed.manifest.storeEntryId)
            assertEquals(2, requests)
            assertEquals(installed, repo.ensureInstalled(ThemeSource.FINASU_ID, installed.id, "leaf"))
            assertEquals(2, requests)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun completedDownloadReleasesWorker() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val service = service(scope)
            val first = theme("first")
            val second = theme("second")

            service.download(first)
            assertEquals(listOf(first.key), service.installed.value.map { it.id })
            assertTrue(service.downloads.value.isEmpty())

            service.download(second)
            assertEquals(setOf(first.key, second.key), service.installed.value.map { it.id }.toSet())
            assertTrue("The next download must not be left queued behind a completed worker", service.downloads.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun failureCanRetryOnTheSameWorkerQueue() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var fail = true
        try {
            val service = service(scope, responseCode = { if (fail) 503 else 200 })
            val target = theme("retry")
            service.download(target)
            assertTrue(service.downloads.value[target.key] is ThemeDownloadState.Failed)

            fail = false
            service.dismissDownloadFailure(target.key)
            service.download(target)
            assertEquals(target.key, service.installed.value.single().id)
            assertTrue(service.downloads.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancelledInstallDoesNotStopNextDownload() {
        val dispatcher = QueuedDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val first = theme("cancelled")
        val next = theme("next")
        lateinit var service: DefaultThemeStoreService
        var cancelFirst = true
        val media = object : ThemeMediaProbe by FakeThemeMedia() {
            override fun isDecodableImage(file: File): Boolean {
                if (cancelFirst) {
                    cancelFirst = false
                    service.cancelDownload(first.key)
                }
                return true
            }
        }
        try {
            service = service(scope, media)
            service.download(first)
            service.download(next)
            dispatcher.runUntilIdle()

            assertFalse(service.installed.value.any { it.id == first.key })
            assertEquals(next.key, service.installed.value.single().id)
            assertTrue(service.downloads.value.isEmpty())

            service.download(theme("later"))
            dispatcher.runUntilIdle()
            assertEquals(setOf(next.key, "later"), service.installed.value.map { it.id }.toSet())
        } finally {
            scope.cancel()
            dispatcher.runUntilIdle()
        }
    }

    private fun service(
        scope: CoroutineScope,
        media: ThemeMediaProbe = FakeThemeMedia(),
        responseCode: () -> Int = { 200 },
        catalog: String? = null,
    ): DefaultThemeStoreService {
        val app = RuntimeEnvironment.getApplication() as Context
        val files = temporary.newFolder("f")
        val cache = temporary.newFolder("c")
        val context = object : ContextWrapper(app) {
            override fun getFilesDir(): File = files
            override fun getCacheDir(): File = cache
        }
        val bytes = ThemeTestPackages.fpt(
            ThemeTestPackages.zip(
                listOf(
                    "theme.json" to """{"isBackgroundEnabled":true,"meta_name":"Test"}""".toByteArray(),
                    "background.png" to ThemeTestPackages.PNG_BYTES,
                ),
            ),
        )
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(responseCode())
                .message("test")
                .body(if (catalog != null && chain.request().url.toString() == ThemeSources.FINASU_CATALOG) {
                    catalog.toResponseBody()
                } else bytes.toResponseBody())
                .build()
        }.build()
        return DefaultThemeStoreService(context, scope, media, networkClient = client)
    }

    private fun theme(key: String) = StoreTheme(
        key = key,
        sourceId = ThemeSource.FINASU_ID,
        id = key,
        name = key,
        author = "",
        version = "1",
        description = "",
        downloadUrls = listOf("https://example.test/$key.fpt"),
    )

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks.addLast(block)
        }

        fun runUntilIdle() {
            var count = 0
            while (tasks.isNotEmpty()) {
                check(++count < 1_000) { "Download queue did not become idle" }
                tasks.removeFirst().run()
            }
        }
    }
}
