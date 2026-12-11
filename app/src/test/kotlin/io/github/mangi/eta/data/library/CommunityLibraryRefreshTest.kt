package io.github.mangi.eta.data.library

import android.app.Application
import android.os.Looper
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class CommunityLibraryRefreshTest {
    @Test
    fun refreshClaimsBusyBeforeCacheReadAndCoalescesRepeatedRequests() {
        Fixture().use { fixture ->
            fixture.gate = CountDownLatch(1)
            fixture.store.refreshIndex(LibraryKind.Prompts)
            fixture.store.refreshIndex(LibraryKind.Prompts)
            assertTrue(fixture.index().isBusy())
            fixture.await { fixture.calls.get() > 0 }
            fixture.gate?.countDown()
            fixture.await { fixture.index() is LibraryLoad.Ready && !fixture.index().isBusy() }
            assertEquals(1, fixture.calls.get())
        }
    }

    @Test
    fun cachedListStaysVisibleUntilFreshPinnedEntryReplacesItAndCanRefreshAgain() {
        Fixture(cached = true).use { fixture ->
            fixture.gate = CountDownLatch(1)
            fixture.store.refreshIndex(LibraryKind.Prompts)
            fixture.await { fixture.index().valueOrNull != null && fixture.calls.get() > 0 }
            assertEquals(listOf("official/existing"), fixture.index().valueOrNull!!.items.map { it.id })
            assertTrue(fixture.index().isBusy())

            fixture.gate?.countDown()
            fixture.await { fixture.index() is LibraryLoad.Ready && !fixture.index().isBusy() }
            val fresh = fixture.index().valueOrNull!!
            assertEquals(listOf("anonymous/new", "official/existing"), fresh.items.map { it.id })
            assertEquals("匿名", fresh.items.first().author)

            fixture.gate = null
            fixture.store.refreshIndex(LibraryKind.Prompts)
            fixture.await { fixture.calls.get() == 2 && !fixture.index().isBusy() }
            assertEquals(fresh.items, fixture.index().valueOrNull!!.items)
        }
    }

    @Test
    fun failedRefreshKeepsCachedItemsAndRetryReplacesThem() {
        Fixture(cached = true).use { fixture ->
            fixture.fail = true
            fixture.store.refreshIndex(LibraryKind.Prompts)
            fixture.await { (fixture.index() as? LibraryLoad.Ready)?.error != null }
            assertEquals("official/existing", fixture.index().valueOrNull!!.items.single().id)
            assertFalse(fixture.index().isBusy())
            assertNotNull((fixture.index() as LibraryLoad.Ready).error)

            fixture.fail = false
            fixture.store.refreshIndex(LibraryKind.Prompts)
            fixture.await { fixture.index().valueOrNull?.items?.size == 2 && !fixture.index().isBusy() }
            assertEquals(null, (fixture.index() as LibraryLoad.Ready).error)
        }
    }

    private class Fixture(cached: Boolean = false) : AutoCloseable {
        private val context = RuntimeEnvironment.getApplication()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val calls = AtomicInteger()
        @Volatile var gate: CountDownLatch? = null
        @Volatile var fail = false
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            gate?.let { check(it.await(5, TimeUnit.SECONDS)) }
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(if (fail) 503 else 200)
                .message("fixture")
                .body((if (fail) "{}" else freshIndex).toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val store: CommunityLibraryStore

        init {
            val file = File(context.filesDir, "library/index_prompts.json")
            file.parentFile!!.mkdirs()
            if (cached) file.writeText(cachedIndex) else file.delete()
            store = CommunityLibraryStore(context, GitHubHttp(client), scope)
        }

        fun index() = store.state.value.prompts.index

        fun await(condition: () -> Boolean) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (!condition() && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
            assertTrue("Library refresh reached the expected state", condition())
        }

        override fun close() {
            gate?.countDown()
            scope.cancel()
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    companion object {
        private const val EXISTING = """{"id":"official/existing","author":"official","slug":"existing","name":"Existing","path":"prompts/official/existing.md"}"""
        private const val NEW = """{"id":"anonymous/new","author":"匿名","slug":"new","name":"New","path":"prompts/anonymous/new.md","pinned":true}"""
        private const val cachedIndex = """{"schema":1,"kind":"prompts","commit":"old","count":1,"items":[$EXISTING]}"""
        private const val freshIndex = """{"schema":1,"kind":"prompts","commit":"new","count":2,"items":[$NEW,$EXISTING]}"""
    }
}
