package io.github.mangi.eta.data.lore

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.util.AtomicFile
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], shadows = [AndroidAtomicFileRenameShadow::class])
class ContextExtensionsRepositoryTest {
    @get:Rule val temporaryFolder = TemporaryFolder()
    private lateinit var context: Context
    private lateinit var file: File

    @Before
    fun setUp() {
        resetRepository()
        context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = temporaryFolder.root
        }
        file = File(temporaryFolder.root, "context_extensions/extensions.json")
        check(file.parentFile!!.mkdirs())
    }

    @After
    fun tearDown() = resetRepository()

    @Test
    fun `原子文件失败保留原文且成功提交替换原文`() {
        file.writeText("original")
        val atomicFile = AtomicFile(file)
        val failed = atomicFile.startWrite()
        failed.write("discarded".toByteArray())
        atomicFile.failWrite(failed)
        assertEquals("original", file.readText())

        val committed = atomicFile.startWrite()
        committed.write("committed".toByteArray())
        atomicFile.finishWrite(committed)
        assertEquals("committed", file.readText())
        assertFalse(File("${file.path}.new").exists())
    }

    @Test
    fun `首帧前运行时快照仍主动加载持久数据`() {
        val persisted = sample("saved")
        writeData(persisted)
        ContextExtensionsRepository.init(context)
        assertEquals(ContextExtensionsData(), ContextExtensionsRepository.snapshot())

        val observed = observeFile()
        assertEquals(persisted, ContextExtensionsRepository.snapshotBlocking(context))
        assertEquals(persisted, ContextExtensionsRepository.snapshot())
        assertEquals(1, observed.reads.get())
    }

    @Test
    fun `并行预热只读一次并继续向原有订阅者发布`() = runBlocking {
        val persisted = sample("saved")
        writeData(persisted)
        ContextExtensionsRepository.init(context)
        val observed = observeFile()
        val states = async(start = CoroutineStart.UNDISPATCHED) {
            ContextExtensionsRepository.state.take(2).toList()
        }

        List(8) { async(Dispatchers.IO) { ContextExtensionsRepository.preload() } }.awaitAll()

        assertEquals(listOf(ContextExtensionsData(), persisted), withTimeout(10_000) { states.await() })
        assertEquals(1, observed.reads.get())
    }

    @Test
    fun `首次预热与更新并行时保留磁盘已有的世界书`() = runBlocking {
        writeData(sample("saved"))
        ContextExtensionsRepository.init(context)
        val readStarted = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        val observed = observeFile(beforeRead = {
            readStarted.countDown()
            check(releaseRead.await(10, TimeUnit.SECONDS))
        })
        val preload = async(Dispatchers.IO) { ContextExtensionsRepository.preload() }
        try {
            assertTrue(readStarted.await(10, TimeUnit.SECONDS))
            val update = async(Dispatchers.IO) {
                ContextExtensionsRepository.upsertBook(LoreBook(id = "new", name = "new"))
            }
            releaseRead.countDown()
            preload.await()
            val updated = update.await().getOrThrow()

            assertEquals(listOf("saved", "new"), updated.books.map { it.id })
            assertEquals(updated, readData())
            assertEquals(updated, ContextExtensionsRepository.snapshot())
            assertEquals(1, observed.reads.get())
        } finally {
            releaseRead.countDown()
        }
    }

    @Test
    fun `首帧前导入完成后预热不再读取旧数据`() = runBlocking {
        writeData(sample("old"))
        ContextExtensionsRepository.init(context)
        val observed = observeFile()
        val imported = sample("imported")

        ContextExtensionsRepository.replaceAll(imported).getOrThrow()
        ContextExtensionsRepository.preload()

        assertEquals(imported, ContextExtensionsRepository.snapshotBlocking(context))
        assertEquals(imported, readData())
        assertEquals(0, observed.reads.get())
    }

    @Test
    fun `导入已开始时首次预热等待原子写入完成`() = runBlocking {
        writeData(sample("old"))
        ContextExtensionsRepository.init(context)
        val writeStarted = CountDownLatch(1)
        val releaseWrite = CountDownLatch(1)
        val observed = observeFile(beforeWrite = {
            writeStarted.countDown()
            check(releaseWrite.await(10, TimeUnit.SECONDS))
        })
        val imported = sample("imported")
        val replace = async(Dispatchers.IO) { ContextExtensionsRepository.replaceAll(imported) }
        try {
            assertTrue(writeStarted.await(10, TimeUnit.SECONDS))
            val preload = async(Dispatchers.IO) { ContextExtensionsRepository.preload() }
            releaseWrite.countDown()
            replace.await().getOrThrow()
            preload.await()

            assertEquals(imported, ContextExtensionsRepository.snapshot())
            assertEquals(imported, readData())
            assertEquals(0, observed.reads.get())
        } finally {
            releaseWrite.countDown()
        }
    }

    @Test
    fun `加载失败保留原文件并支持原有重试流程`() = runBlocking {
        val broken = "{broken"
        file.writeText(broken)
        ContextExtensionsRepository.init(context)

        ContextExtensionsRepository.preload()
        assertNotNull(ContextExtensionsRepository.loadError.value)
        assertTrue(ContextExtensionsRepository.upsertBook(LoreBook(id = "new", name = "new")).isFailure)
        assertEquals(broken, file.readText())

        val repaired = sample("repaired")
        writeData(repaired)
        ContextExtensionsRepository.reload()

        assertNull(ContextExtensionsRepository.loadError.value)
        assertEquals(repaired, ContextExtensionsRepository.snapshot())
        assertTrue(ContextExtensionsRepository.upsertBook(LoreBook(id = "new", name = "new")).isSuccess)
        assertEquals(listOf("repaired", "new"), readData().books.map { it.id })
    }

    private fun sample(id: String) = ContextExtensionsData(
        books = listOf(LoreBook(id = id, name = id)),
        regexRules = listOf(RegexRule(id = id, pattern = "saved", replacement = "shown")),
        quickMessages = listOf(QuickMessage(id = id, title = id, content = "message")),
    )

    private fun writeData(data: ContextExtensionsData) {
        file.writeText(ContextExtensionsRepository.json.encodeToString(ContextExtensionsData.serializer(), data))
    }

    private fun readData(): ContextExtensionsData =
        ContextExtensionsRepository.json.decodeFromString(ContextExtensionsData.serializer(), file.readText())

    private fun observeFile(
        beforeRead: () -> Unit = {},
        beforeWrite: () -> Unit = {},
    ): ObservedAtomicFile = ObservedAtomicFile(file, beforeRead, beforeWrite).also {
        repositoryField("atomicFile").set(ContextExtensionsRepository, it)
    }

    private class ObservedAtomicFile(
        file: File,
        private val beforeRead: () -> Unit,
        private val beforeWrite: () -> Unit,
    ) : AtomicFile(file) {
        val reads = AtomicInteger()

        override fun readFully(): ByteArray {
            reads.incrementAndGet()
            beforeRead()
            return super.readFully()
        }

        override fun startWrite(): FileOutputStream {
            beforeWrite()
            return super.startWrite()
        }
    }

    private fun repositoryField(name: String) =
        ContextExtensionsRepository::class.java.getDeclaredField(name).apply { isAccessible = true }

    @Suppress("UNCHECKED_CAST")
    private fun resetRepository() {
        repositoryField("atomicFile").set(ContextExtensionsRepository, null)
        repositoryField("loaded").setBoolean(ContextExtensionsRepository, false)
        (repositoryField("mutableState").get(ContextExtensionsRepository) as MutableStateFlow<ContextExtensionsData>)
            .value = ContextExtensionsData()
        (repositoryField("mutableLoadError").get(ContextExtensionsRepository) as MutableStateFlow<String?>).value = null
    }
}

/** Android 的 rename 替换现有文件；Windows 宿主的 File.renameTo 会失败，保留其余平台实现。 */
@Implements(AtomicFile::class)
class AndroidAtomicFileRenameShadow {
    companion object {
        @JvmStatic
        @Implementation
        fun rename(source: File, target: File) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
