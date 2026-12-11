package io.github.mangi.eta.ui.state

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.agent.terminal.TerminalEnvironment
import io.github.mangi.eta.agent.terminal.linux.LinuxEnvironmentPaths
import io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository
import java.io.File
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class TerminalEnvironmentLoadingTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private lateinit var context: Context
    private val pathReadThreads = Collections.synchronizedList(mutableListOf<Thread>())
    private var previousSelection: LinuxDistribution? = null
    private var previousBackends = emptyMap<LinuxDistribution, LinuxExecutionBackend>()

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val files = temporaryFolder.newFolder("files")
        context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File {
                pathReadThreads += Thread.currentThread()
                return files
            }
        }
        val selection = LinuxEnvironmentSettingsRepository::class.java.getDeclaredField("cachedSelection").apply {
            isAccessible = true
        }
        previousSelection = selection.get(LinuxEnvironmentSettingsRepository) as LinuxDistribution?
        selection.set(LinuxEnvironmentSettingsRepository, null)
        previousBackends = backendCache().toMap()
        backendCache().clear()
    }

    @After
    fun tearDown() {
        scope.cancel()
        LinuxEnvironmentSettingsRepository::class.java.getDeclaredField("cachedSelection").apply {
            isAccessible = true
        }.set(LinuxEnvironmentSettingsRepository, previousSelection)
        backendCache().clear()
        backendCache().putAll(previousBackends)
    }

    @Test
    fun constructorsOnlyObtainTheDaemonRecordPathWithoutProbingLinux() {
        UserTerminalStore(context, scope)
        ConsoleStore(context, scope)

        assertEquals(1, pathReadThreads.size)
    }

    @Test
    fun firstFrameCacheReadsDoNotProbeMissingLinuxConfiguration() {
        assertNull(LinuxEnvironmentSettingsRepository.cachedSelectionForUi())
        assertNull(LinuxEnvironmentSettingsRepository.cachedBackendForUi(LinuxDistribution.DEBIAN))
        assertNull(LinuxEnvironmentSettingsRepository.cachedBackendForUi(LinuxDistribution.ALPINE))
        assertTrue(pathReadThreads.isEmpty())
    }

    @Test
    fun firstRefreshSelectsInstalledLinuxAndQueriesFilesOffTheCaller() = runBlocking {
        val rootfs = LinuxEnvironmentPaths.rootfsDir(context, LinuxDistribution.DEBIAN, LinuxExecutionBackend.CHROOT)
        assertTrue(rootfs.mkdirs())
        val ready = File(rootfs, LinuxEnvironmentPaths.READY_MARKER).apply { writeText("ready") }
        val terminal = UserTerminalStore(context, scope)
        val console = ConsoleStore(context, scope)
        pathReadThreads.clear()
        val caller = Thread.currentThread()

        terminal.refreshLinuxReady()
        console.refreshLinuxEnvironment()

        assertEquals(TerminalEnvironment.DEBIAN, terminal.uiState.value.environment)
        assertTrue(terminal.uiState.value.linuxReady)
        assertEquals(TerminalEnvironment.DEBIAN, console.uiState.value.environment)
        assertTrue(pathReadThreads.isNotEmpty())
        assertTrue(pathReadThreads.all { it !== caller })

        terminal.switchEnvironment(TerminalEnvironment.ANDROID)
        console.switchEnvironment(TerminalEnvironment.ANDROID)
        assertTrue(ready.delete())
        terminal.refreshLinuxReady()
        console.refreshLinuxEnvironment()

        assertEquals(TerminalEnvironment.ANDROID, terminal.uiState.value.environment)
        assertFalse(terminal.uiState.value.linuxReady)
        assertEquals(TerminalEnvironment.ANDROID, console.uiState.value.environment)
    }

    @Test
    fun firstRefreshSelectsAndroidWhenLinuxIsMissing() = runBlocking {
        val terminal = UserTerminalStore(context, scope)
        val console = ConsoleStore(context, scope)

        terminal.refreshLinuxReady()
        console.refreshLinuxEnvironment()

        assertEquals(TerminalEnvironment.ANDROID, terminal.uiState.value.environment)
        assertEquals(TerminalEnvironment.DEBIAN, terminal.uiState.value.linuxEnvironment)
        assertFalse(terminal.uiState.value.linuxReady)
        assertEquals(TerminalEnvironment.ANDROID, console.uiState.value.environment)
    }

    @Suppress("UNCHECKED_CAST")
    private fun backendCache(): MutableMap<LinuxDistribution, LinuxExecutionBackend> =
        LinuxEnvironmentSettingsRepository::class.java.getDeclaredField("cachedBackends").apply {
            isAccessible = true
        }.get(LinuxEnvironmentSettingsRepository) as MutableMap<LinuxDistribution, LinuxExecutionBackend>
}
