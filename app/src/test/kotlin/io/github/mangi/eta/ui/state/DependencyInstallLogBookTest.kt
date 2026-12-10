package io.github.mangi.eta.ui.state

import java.io.File
import java.io.FileFilter
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DependencyInstallLogBookTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun creatingTheLogBookDoesNotScanTheDirectory() {
        val directory = temporaryFolder.newFolder("logs")
        File(directory, "existing.log").writeText("123\tprevious output\n")
        File(directory, "empty.log").writeText("")
        var scans = 0
        val observedDirectory = object : File(directory.path) {
            override fun listFiles(filter: FileFilter?): Array<File>? {
                scans++
                return super.listFiles(filter)
            }
        }

        val book = DependencyInstallLogBook(observedDirectory)
        book.observe("existing")

        assertEquals(0, scans)
        assertTrue(book.available.value.isEmpty())

        book.restoreAvailable()

        assertEquals(1, scans)
        assertEquals(setOf("existing"), book.available.value)
        assertEquals("previous output", book.snapshot("existing").value?.lines?.single()?.text)
    }

    @Test
    fun restoringAvailabilityKeepsOutputAppendedDuringTheScan() {
        val directory = temporaryFolder.newFolder("logs")
        File(directory, "existing.log").writeText("123\tprevious output\n")
        val scanned = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val observedDirectory = object : File(directory.path) {
            override fun listFiles(filter: FileFilter?): Array<File>? {
                val files = super.listFiles(filter)
                scanned.countDown()
                check(resume.await(5, TimeUnit.SECONDS))
                return files
            }
        }
        val book = DependencyInstallLogBook(observedDirectory)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val restoration = executor.submit { book.restoreAvailable() }
            assertTrue(scanned.await(5, TimeUnit.SECONDS))
            book.append("installing", "new output")
            resume.countDown()
            restoration.get(5, TimeUnit.SECONDS)

            assertEquals(setOf("existing", "installing"), book.available.value)
            assertEquals("new output", book.text("installing"))
        } finally {
            resume.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun observingExistingOrNewLogsDoesNotWaitForSlowDiskWrites() {
        val directory = temporaryFolder.newFolder("slow-logs")
        val writing = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val observedDirectory = object : File(directory.path) {
            override fun mkdirs(): Boolean {
                writing.countDown()
                check(resume.await(5, TimeUnit.SECONDS))
                return super.mkdirs()
            }
        }
        val book = DependencyInstallLogBook(observedDirectory)
        book.append("installing", "first\nsecond")
        val original = book.observe("installing")
        val executor = Executors.newFixedThreadPool(2)
        try {
            val publication = executor.submit { book.publish() }
            assertTrue(writing.await(5, TimeUnit.SECONDS))

            val (existing, created) = executor.submit(Callable {
                book.observe("installing") to book.observe("another")
            }).get(1, TimeUnit.SECONDS)

            assertSame(original, existing)
            assertSame(created, book.observe("another"))
            assertEquals(listOf("first", "second"), existing.value?.lines?.map { it.text })
            assertEquals(null, created.value)

            resume.countDown()
            publication.get(5, TimeUnit.SECONDS)
            book.append("installing", "third")
            book.publish()
            assertEquals(listOf("first", "second", "third"), original.value?.lines?.map { it.text })
            assertSame(original, book.snapshot("installing"))
        } finally {
            resume.countDown()
            executor.shutdownNow()
        }
    }

}
