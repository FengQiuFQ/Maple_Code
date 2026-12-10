package io.github.mangi.eta.ui.theme

import android.app.Application
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class ThemeFileCacheTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun compositionLookupsNeverInspectTheFile() = runBlocking {
        val source = temporaryFolder.newFile().apply { writeText("wallpaper") }
        val file = StatGuardFile(source.path)
        val cache = ThemeFileCache<Unit, String>(maxSize = 4) { asset, _ -> asset.readText() }

        assertNull(cache.cached(file, Unit))
        assertNull(ThemeBitmaps.cached(file, 720))
        assertNull(ThemeLuminance.cached(file, null))
        assertNull(ThemeFonts.cached(file))

        file.allowStat = true
        val loaded = cache.load(file, Unit)
        file.allowStat = false
        repeat(20) { assertSame(loaded, cache.cached(file, Unit)) }
        assertFalse(file.statOnCallingThread)
    }

    @Test
    fun simultaneousRequestsForTheSameSizeShareTheirDecode() = runBlocking {
        val file = temporaryFolder.newFile().apply { writeText("image") }
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val callers = CountDownLatch(8)
        val decodes = AtomicInteger()
        val bitmap = Any()
        val cache = ThemeFileCache<Int, Any>(maxSize = 4) { _, _ ->
            decodes.incrementAndGet()
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            bitmap
        }
        val first = async(Dispatchers.Default) { cache.load(file, 720) }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val others = List(8) {
                async(start = CoroutineStart.UNDISPATCHED) {
                    cache.load(ArrivingFile(file.path, callers), 720)
                }
            }
            assertTrue(callers.await(5, TimeUnit.SECONDS))
            release.countDown()
            (others + first).awaitAll().forEach { assertSame(bitmap, it) }
            assertEquals(1, decodes.get())
        } finally {
            release.countDown()
        }
    }

    @Test
    fun differentSizesCanDecodeInParallel() = runBlocking {
        val file = temporaryFolder.newFile().apply { writeText("image") }
        val bothDecoding = CyclicBarrier(2)
        val cache = ThemeFileCache<Int, String>(maxSize = 4) { _, size ->
            bothDecoding.await(5, TimeUnit.SECONDS)
            "image-$size"
        }

        val small = async(Dispatchers.Default) { cache.load(file, 64) }
        val large = async(Dispatchers.Default) { cache.load(file, 720) }
        assertEquals("image-64", small.await())
        assertEquals("image-720", large.await())
    }

    @Test
    fun cancellingTheFirstCallerKeepsOtherReadersAndTheCacheIntact() = runBlocking {
        val file = temporaryFolder.newFile().apply { writeText("image") }
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val arrived = CountDownLatch(1)
        val bitmap = Any()
        val cache = ThemeFileCache<Unit, Any>(maxSize = 4) { _, _ ->
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            bitmap
        }
        val first = async(Dispatchers.Default) { cache.load(file, Unit) }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val other = async(start = CoroutineStart.UNDISPATCHED) {
                cache.load(ArrivingFile(file.path, arrived), Unit)
            }
            assertTrue(arrived.await(5, TimeUnit.SECONDS))
            first.cancel()
            release.countDown()

            assertSame(bitmap, other.await())
            first.join()
            assertTrue(first.isCancelled)
            assertSame(bitmap, cache.cached(file, Unit))
        } finally {
            release.countDown()
        }
    }

    @Test
    fun fileChangesDeletionAndRecoveryAreCheckedByTheAsyncLoad() = runBlocking {
        val file = temporaryFolder.newFile().apply { writeText("old") }
        val cache = ThemeFileCache<Unit, String>(maxSize = 4) { asset, _ ->
            asset.takeIf { it.isFile }?.readText()
        }

        assertEquals("old", cache.load(file, Unit))
        file.writeText("replacement")
        assertEquals("replacement", cache.load(file, Unit))
        assertTrue(file.delete())
        assertNull(cache.load(file, Unit))
        assertNull(cache.cached(file, Unit))
        file.writeText("recovered")
        assertEquals("recovered", cache.load(file, Unit))
    }

    @Test
    fun installVersionRefreshesContentEvenWhenTheFilesystemMetadataMatches() = runBlocking {
        val file = temporaryFolder.newFile().apply { writeText("old") }
        val cache = ThemeFileCache<Unit, String>(maxSize = 4) { asset, _ -> asset.readText() }
        assertEquals("old", cache.load(file, Unit, contentVersion = 1L))
        val modified = file.lastModified()
        file.writeText("new")
        assertTrue(file.setLastModified(modified))

        assertNull(cache.cached(file, Unit, contentVersion = 2L))
        assertEquals("new", cache.load(file, Unit, contentVersion = 2L))
        cache.evict(file.parentFile!!)
        assertNull(cache.cached(file, Unit, contentVersion = 1L))
        assertNull(cache.cached(file, Unit, contentVersion = 2L))
    }

    @Test
    fun evictionPreventsLateDecodeFromReplacingTheReinstalledResource() = runBlocking {
        val file = temporaryFolder.newFile().apply { writeText("image") }
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val decodes = AtomicInteger()
        val cache = ThemeFileCache<Unit, String>(maxSize = 4) { _, _ ->
            if (decodes.incrementAndGet() == 1) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                "before-delete"
            } else {
                "reinstalled"
            }
        }
        val old = async(Dispatchers.Default) { cache.load(file, Unit) }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            cache.evict(file.parentFile!!)
            assertEquals("reinstalled", cache.load(file, Unit))
            release.countDown()
            assertNull(old.await())
            assertEquals("reinstalled", cache.cached(file, Unit))
        } finally {
            release.countDown()
        }
    }

    @Test
    fun evictionOnlyAffectsTheRequestedDirectory() = runBlocking {
        val root = temporaryFolder.newFolder()
        val first = File(root, "theme/assets/wallpaper").apply { parentFile!!.mkdirs(); writeText("first") }
        val sibling = File(root, "theme-extra/assets/wallpaper").apply { parentFile!!.mkdirs(); writeText("sibling") }
        val cache = ThemeFileCache<Unit, String>(maxSize = 4) { asset, _ -> asset.readText() }
        cache.load(first, Unit)
        val kept = cache.load(sibling, Unit)

        cache.evict(File(root, "theme"))

        assertNull(cache.cached(first, Unit))
        assertSame(kept, cache.cached(sibling, Unit))
    }

    @Test
    fun failedDecodeDoesNotPreventRetryingTheSameFile() = runBlocking {
        val file = temporaryFolder.newFile().apply { writeText("image") }
        val decodes = AtomicInteger()
        val cache = ThemeFileCache<Unit, String>(maxSize = 4) { _, _ ->
            check(decodes.incrementAndGet() > 1) { "temporary decoder failure" }
            "recovered"
        }

        assertNull(cache.load(file, Unit))
        assertEquals("recovered", cache.load(file, Unit))
    }

    private class ArrivingFile(path: String, private val arrived: CountDownLatch) : File(path) {
        override fun getAbsolutePath(): String = super.getAbsolutePath().also { arrived.countDown() }
    }

    private class StatGuardFile(path: String) : File(path) {
        private val callingThread = Thread.currentThread()
        @Volatile var allowStat = false
        @Volatile var statOnCallingThread = false

        override fun isFile(): Boolean = stat { super.isFile() }
        override fun lastModified(): Long = stat { super.lastModified() }
        override fun length(): Long = stat { super.length() }

        private fun <T> stat(block: () -> T): T {
            check(allowStat) { "Composition performed a file stat" }
            if (Thread.currentThread() === callingThread) statOnCallingThread = true
            return block()
        }
    }
}
