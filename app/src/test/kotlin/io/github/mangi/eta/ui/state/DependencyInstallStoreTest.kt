package io.github.mangi.eta.ui.state

import android.app.Application
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.linux.InstallLogSink
import java.io.File
import java.io.FileFilter
import java.util.Collections
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
@Config(sdk = [36], application = Application::class)
class DependencyInstallStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var context: Application
    private lateinit var scope: CoroutineScope
    private lateinit var logDirectory: File
    private val installers = HashMap<DependencyTargetId, FakeInstaller>()
    private val executed: MutableList<DependencyTargetId> = Collections.synchronizedList(mutableListOf())

    private val base = DependencyTargetId(LinuxDistribution.ALPINE, DependencyTarget.BASE)
    private val tools = DependencyTargetId(LinuxDistribution.ALPINE, DependencyTarget.BASE_TOOLS)

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        logDirectory = temporaryFolder.newFolder("logs")
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun store(
        foregroundAvailable: Boolean = true,
        maxLogLines: Int = 3_000,
    ) = DependencyInstallStore(
        context = context,
        scope = scope,
        installerFor = { id -> synchronized(installers) { installers.getOrPut(id) { FakeInstaller(id) } } },
        foreground = { launchScope, block -> if (foregroundAvailable) launchScope.launch { block() } else null },
        logDirectory = logDirectory,
        publishIntervalMillis = 20,
        maxLogLines = maxLogLines,
        clock = { 0L },
    )

    private fun installer(id: DependencyTargetId): FakeInstaller =
        synchronized(installers) { installers.getOrPut(id) { FakeInstaller(id) } }

    @Test
    fun constructionDoesNotProbeOrInstallAnyEnvironment() {
        val store = store()

        assertTrue(store.states.value.isEmpty())
        assertTrue(installers.isEmpty())
        assertTrue(executed.isEmpty())
    }

    @Test
    fun concurrentPreparationWaitersShareOneInstallationAndReturnOnlyAfterVerification() = runBlocking {
        val store = store()
        val rea = DependencyTargetId(LinuxDistribution.ALPINE, DependencyTarget.REA)
        val gate = CompletableDeferred<Unit>()
        installer(rea).behavior = { _, _ -> gate.await(); DependencyInstallOutcome.Succeeded("6.10.1") }
        val first = async { store.prepareAndAwait(rea) }
        val second = async { store.prepareAndAwait(rea) }
        eventually { store.state(rea) as? DependencyInstallState.Installing }

        assertFalse(first.isCompleted)
        assertFalse(second.isCompleted)
        assertEquals(1, executed.count { it == rea })
        gate.complete(Unit)
        assertEquals(DependencyInstallState.Installed("6.10.1"), first.await())
        assertEquals(first.await(), second.await())
        assertEquals(1, executed.count { it == rea })
    }

    @Test
    fun preparationSharesAnAlreadyQueuedManualInstallation() = runBlocking {
        val store = store()
        val rea = DependencyTargetId(LinuxDistribution.ALPINE, DependencyTarget.REA)
        val gate = CompletableDeferred<Unit>()
        installer(rea).behavior = { _, _ -> gate.await(); DependencyInstallOutcome.Succeeded(null) }
        store.installWithDependencies(rea)
        eventually { store.state(rea) as? DependencyInstallState.Installing }
        val result = async { store.prepareAndAwait(rea) }

        gate.complete(Unit)
        assertEquals(DependencyInstallState.Installed(null), result.await())
        assertEquals(1, executed.count { it == rea })
        assertEquals(4, executed.size)
    }

    @Test
    fun preparationFailureRetainsItsReasonAndANewCallRetries() = runBlocking {
        val store = store()
        val rea = DependencyTargetId(LinuxDistribution.ALPINE, DependencyTarget.REA)
        installer(rea).behavior = { _, _ -> DependencyInstallOutcome.Failed(DependencyInstallStage.DOWNLOADING, "HTTP 403") }

        val failure = runCatching { store.prepareAndAwait(rea) }.exceptionOrNull()
        assertEquals("HTTP 403", failure?.message)
        assertTrue(store.logText(rea).contains("HTTP 403"))
        installer(rea).behavior = { _, _ -> DependencyInstallOutcome.Succeeded("6.10.1") }
        assertEquals(DependencyInstallState.Installed("6.10.1"), store.prepareAndAwait(rea))
        assertEquals(2, executed.count { it == rea })
    }

    @Test
    fun cancellingAWaiterDoesNotCancelSharedPreparation() = runBlocking {
        val store = store()
        val rea = DependencyTargetId(LinuxDistribution.ALPINE, DependencyTarget.REA)
        val gate = CompletableDeferred<Unit>()
        installer(rea).behavior = { _, _ -> gate.await(); DependencyInstallOutcome.Succeeded(null) }
        val waiter = async { store.prepareAndAwait(rea) }
        eventually { store.state(rea) as? DependencyInstallState.Installing }

        waiter.cancelAndJoin()
        assertTrue(store.state(rea).isPending)
        gate.complete(Unit)
        assertEquals(DependencyInstallState.Installed(null), store.prepareAndAwait(rea))
        assertEquals(1, executed.count { it == rea })
    }

    @Test
    fun foregroundDenialFinishesPreparationWithARealFailure() = runBlocking {
        val store = store(foregroundAvailable = false)
        val rea = DependencyTargetId(LinuxDistribution.ALPINE, DependencyTarget.REA)
        val failure = withTimeout(3_000) { runCatching { store.prepareAndAwait(rea) }.exceptionOrNull() }

        assertEquals(context.getString(R.string.capability_background_failed), failure?.message)
        assertTrue(store.state(rea) is DependencyInstallState.Failed)
        assertFalse(store.busy)
        assertTrue(executed.isEmpty())
    }

    @Test
    fun cancellationBeforeDrainStartsDoesNotLeavePreparationWaiting() = runBlocking {
        val store = DependencyInstallStore(
            context = context,
            scope = scope,
            installerFor = ::installer,
            foreground = { launchScope, block -> launchScope.launch(start = CoroutineStart.LAZY) { block() }.apply { cancel() } },
            logDirectory = logDirectory,
        )
        val rea = DependencyTargetId(LinuxDistribution.ALPINE, DependencyTarget.REA)
        val failure = withTimeout(3_000) { runCatching { store.prepareAndAwait(rea) }.exceptionOrNull() }

        assertEquals(context.getString(R.string.maple_dependencies_reason_stopped), failure?.message)
        assertTrue(store.state(rea) is DependencyInstallState.Failed)
        assertFalse(store.busy)
        assertTrue(executed.isEmpty())
    }

    @Test
    fun prepareReaQueuesOnlyRequiredTargets() = runBlocking {
        val store = store()
        val node = DependencyTargetId(LinuxDistribution.ALPINE, DependencyTarget.NODE)
        val rea = DependencyTargetId(LinuxDistribution.ALPINE, DependencyTarget.REA)
        val expected = listOf(base, tools, node, rea)

        assertEquals(expected, store.installWithDependencies(rea))

        eventually { store.state(rea) as? DependencyInstallState.Installed }
        assertEquals(expected, executed.toList())
    }

    @Test
    fun prepareReaSkipsReadyAndPendingDependencies() = runBlocking {
        val store = store()
        val node = DependencyTargetId(LinuxDistribution.ALPINE, DependencyTarget.NODE)
        val rea = DependencyTargetId(LinuxDistribution.ALPINE, DependencyTarget.REA)
        installer(base).ready = true
        installer(tools).ready = true
        store.refreshNow(listOf(base, tools))
        val gate = CompletableDeferred<Unit>()
        installer(node).behavior = { _, _ ->
            gate.await()
            DependencyInstallOutcome.Succeeded(null)
        }
        assertTrue(store.install(node))
        assertEquals(listOf(rea), store.installWithDependencies(rea))
        assertTrue(store.installWithDependencies(rea).isEmpty())

        gate.complete(Unit)
        eventually { store.state(rea) as? DependencyInstallState.Installed }
        assertEquals(listOf(node, rea), executed.toList())
    }

    @Test
    fun prepareReaCanRestoreRegistrationWithoutReinstallingDependencies() = runBlocking {
        val store = store()
        val node = DependencyTargetId(LinuxDistribution.ALPINE, DependencyTarget.NODE)
        val rea = DependencyTargetId(LinuxDistribution.ALPINE, DependencyTarget.REA)
        val targets = listOf(base, tools, node, rea)
        targets.forEach { installer(it).ready = true }
        store.refreshNow(targets)

        assertTrue(store.installWithDependencies(rea).isEmpty())
        assertEquals(listOf(rea), store.installWithDependencies(rea, reinstall = true))

        eventually { if (executed.toList() == listOf(rea) && !store.busy) Unit else null }
        assertEquals(listOf(rea), executed.toList())
    }

    @Test
    fun restoredLogsWaitForTheIoDispatcher() {
        File(logDirectory, "${base.value}.log").writeText("123\tprevious output\n")
        var scans = 0
        val observedDirectory = object : File(logDirectory.path) {
            override fun listFiles(filter: FileFilter?): Array<File>? {
                scans++
                return super.listFiles(filter)
            }
        }
        val ioTasks = ArrayDeque<Runnable>()
        val ioDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                ioTasks.addLast(block)
            }
        }
        val store = DependencyInstallStore(
            context = context,
            scope = scope,
            installerFor = ::installer,
            foreground = { _, _ -> null },
            logDirectory = observedDirectory,
            ioDispatcher = ioDispatcher,
        )

        assertEquals(0, scans)
        assertTrue(store.logsAvailable.value.isEmpty())
        assertEquals(1, ioTasks.size)

        ioTasks.removeFirst().run()

        assertEquals(1, scans)
        assertEquals(setOf(base.value), store.logsAvailable.value)
    }

    @Test
    fun successfulInstallReportsRealProgressThenInstalled(): Unit = runBlocking {
        val store = store()
        val gate = CompletableDeferred<Unit>()
        installer(base).behavior = { log, progress ->
            log.line("GET https://mirror.invalid/rootfs.tar.gz")
            progress(DependencyInstallProgress(DependencyInstallStage.DOWNLOADING, 1_024, 4_096))
            gate.await()
            DependencyInstallOutcome.Succeeded("3.22")
        }

        assertTrue(store.install(base))
        val installing = eventually {
            (store.state(base) as? DependencyInstallState.Installing)
                ?.takeIf { it.stage == DependencyInstallStage.DOWNLOADING }
        }
        assertEquals(DependencyInstallState.Installing(DependencyInstallStage.DOWNLOADING, 1_024, 4_096), installing)
        assertEquals(0.25f, installing.fraction)
        assertEquals(base, store.activeId.value)

        gate.complete(Unit)
        assertEquals(DependencyInstallState.Installed("3.22"), eventually { store.state(base) as? DependencyInstallState.Installed })
        eventually { if (store.activeId.value == null && !store.busy) Unit else null }
        val log = store.logText(base)
        assertTrue(log.contains("GET https://mirror.invalid/rootfs.tar.gz"))
        assertTrue(log.contains(context.getString(R.string.maple_dependencies_log_start, base.value)))
        assertTrue(base.value in store.logsAvailable.value)
        eventually { File(logDirectory, "${base.value}.log").takeIf { it.isFile && it.readText().contains("rootfs.tar.gz") } }
        return@runBlocking
    }

    @Test
    fun failureKeepsTheRealReason() = runBlocking {
        val store = store()
        val reason = "HTTP 404 · mirror.invalid"
        installer(base).behavior = { _, _ -> DependencyInstallOutcome.Failed(DependencyInstallStage.DOWNLOADING, reason) }

        store.install(base)

        val failed = eventually { store.state(base) as? DependencyInstallState.Failed }
        assertEquals(DependencyInstallState.Failed(DependencyInstallStage.DOWNLOADING, reason), failed)
        assertTrue(store.logText(base).contains(reason))
    }

    @Test
    fun successWithoutAReadyInstallationBecomesVerificationFailure() = runBlocking {
        val store = store()
        installer(base).becomesReadyOnSuccess = false
        installer(base).behavior = { _, _ -> DependencyInstallOutcome.Succeeded("3.24") }

        store.install(base)

        val reason = context.getString(
            R.string.maple_dependencies_reason_not_ready,
            context.getString(base.target.titleRes),
        )
        assertEquals(
            DependencyInstallState.Failed(DependencyInstallStage.VERIFYING, reason),
            eventually { store.state(base) as? DependencyInstallState.Failed },
        )
        assertTrue(store.logText(base).contains(reason))
    }

    @Test
    fun successfulInstallationUsesTheVersionFromItsReadinessProbe() = runBlocking {
        val store = store()
        installer(base).probeOverride = { DependencyProbe.Ready("3.24.1") }
        installer(base).behavior = { _, _ -> DependencyInstallOutcome.Succeeded(null) }

        store.install(base)

        assertEquals(
            DependencyInstallState.Installed("3.24.1"),
            eventually { store.state(base) as? DependencyInstallState.Installed },
        )
    }

    @Test
    fun unexpectedExceptionBecomesFailureWithTypeAndMessage() = runBlocking {
        val store = store()
        installer(base).behavior = { _, progress ->
            progress(DependencyInstallProgress(DependencyInstallStage.EXTRACTING))
            error("boom")
        }

        store.install(base)

        val failed = eventually { store.state(base) as? DependencyInstallState.Failed }
        assertEquals(DependencyInstallStage.EXTRACTING, failed.stage)
        assertTrue(failed.reason.contains("IllegalStateException: boom"))
    }

    @Test
    fun retryAppendsAfterSeparatorAndKeepsPreviousAttempt() = runBlocking {
        val store = store()
        installer(base).behavior = { log, _ ->
            log.line("first attempt output")
            DependencyInstallOutcome.Failed(DependencyInstallStage.INSTALLING_PACKAGES, "exit 1")
        }
        store.install(base)
        eventually { store.state(base) as? DependencyInstallState.Failed }

        installer(base).behavior = { log, _ ->
            log.line("second attempt output")
            DependencyInstallOutcome.Succeeded(null)
        }
        assertTrue(store.retry(base))

        eventually { store.state(base) as? DependencyInstallState.Installed }
        val lines = store.logText(base).lines()
        val first = lines.indexOf("first attempt output")
        val separator = lines.indexOfFirst { it.startsWith("────") }
        val retryHeader = lines.indexOf(context.getString(R.string.maple_dependencies_log_retry, base.value))
        val second = lines.indexOf("second attempt output")
        assertTrue(first in 0 until separator)
        assertTrue(separator < retryHeader)
        assertTrue(retryHeader < second)
    }

    @Test
    fun refreshFollowsExternalChangesAndKeepsFailureReason() = runBlocking {
        val store = store()
        store.refreshNow(listOf(base))
        assertEquals(DependencyInstallState.NotInstalled, store.state(base))

        installer(base).ready = true
        installer(base).version = "3.22"
        store.refreshNow(listOf(base))
        assertEquals(DependencyInstallState.Installed("3.22"), store.state(base))

        // 用户在终端里删掉了环境：完成标记消失，状态回到未安装。
        installer(base).ready = false
        store.refreshNow(listOf(base))
        assertEquals(DependencyInstallState.NotInstalled, store.state(base))

        installer(base).behavior = { _, _ -> DependencyInstallOutcome.Failed(DependencyInstallStage.CHECKING, "no space") }
        store.install(base)
        eventually { store.state(base) as? DependencyInstallState.Failed }
        store.refreshNow(listOf(base))
        assertEquals(DependencyInstallState.Failed(DependencyInstallStage.CHECKING, "no space"), store.state(base))
    }

    @Test
    fun logIsBoundedInMemoryAndKeepsTheNewestLines() = runBlocking {
        val store = store(maxLogLines = 8)
        installer(base).behavior = { log, _ ->
            repeat(50) { index -> log.line("line $index") }
            DependencyInstallOutcome.Succeeded(null)
        }

        store.install(base)
        eventually { store.state(base) as? DependencyInstallState.Installed }

        val lines = store.logText(base).lines()
        assertEquals(8, lines.size)
        assertTrue(lines.contains("line 49"))
        assertFalse(lines.contains("line 0"))
        val snapshot = eventually { store.log(base).value?.takeIf { it.lines.size == 8 } }
        assertEquals(lines, snapshot.lines.map { it.text })
    }

    @Test
    fun installsRunOneAtATimeWithVisibleQueue() = runBlocking {
        val store = store()
        val gate = CompletableDeferred<Unit>()
        installer(base).behavior = { _, _ ->
            gate.await()
            DependencyInstallOutcome.Succeeded(null)
        }
        installer(tools).behavior = { _, _ -> DependencyInstallOutcome.Succeeded(null) }

        assertTrue(store.install(base))
        eventually { store.state(base) as? DependencyInstallState.Installing }
        assertTrue(store.install(tools))
        assertEquals(DependencyInstallState.Queued, store.state(tools))
        assertFalse(store.install(base))
        assertFalse(store.install(tools))

        gate.complete(Unit)
        eventually { store.state(tools) as? DependencyInstallState.Installed }
        assertEquals(listOf(base, tools), executed.toList())
    }

    @Test
    fun nodeArchivePrefetchOverlapsBasePreparationAndIsSharedByWaiters() = runBlocking {
        val store = store()
        val debianBase = DependencyTargetId(LinuxDistribution.DEBIAN, DependencyTarget.BASE)
        val node = DependencyTargetId(LinuxDistribution.DEBIAN, DependencyTarget.NODE)
        val prefetched = CompletableDeferred<Unit>()
        val baseStarted = CompletableDeferred<Unit>()
        val released = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var prefetchCalls = 0
        installer(node).prefetchBehavior = { log ->
            prefetchCalls++
            log.line("node archive: sha256 verified")
            prefetched.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                released.complete(Unit)
            }
        }
        installer(debianBase).behavior = { _, _ ->
            baseStarted.complete(Unit)
            gate.await()
            DependencyInstallOutcome.Succeeded(null)
        }
        val first = async { store.prepareAndAwait(node) }
        val second = async { store.prepareAndAwait(node) }

        withTimeout(5_000) { prefetched.await(); baseStarted.await() }
        assertEquals(DependencyInstallState.Queued, store.state(node))
        assertTrue(store.state(debianBase) is DependencyInstallState.Installing)
        assertEquals(listOf(debianBase), executed.toList())
        assertEquals(1, prefetchCalls)
        assertFalse(first.isCompleted)
        gate.complete(Unit)

        assertEquals(DependencyInstallState.Installed(null), withTimeout(5_000) { first.await() })
        assertEquals(first.await(), second.await())
        withTimeout(5_000) { released.await() }
        assertEquals(1, executed.count { it == node })
        assertTrue(store.logText(node).contains("node archive: sha256 verified"))
    }

    @Test
    fun failedPrefetchFallsBackToTheQueuedNodeInstaller() = runBlocking<Unit> {
        val store = store()
        val debianBase = DependencyTargetId(LinuxDistribution.DEBIAN, DependencyTarget.BASE)
        val node = DependencyTargetId(LinuxDistribution.DEBIAN, DependencyTarget.NODE)
        val prefetched = CompletableDeferred<Unit>()
        installer(node).prefetchBehavior = {
            prefetched.complete(Unit)
            error("prefetch HTTP 503")
        }
        installer(debianBase).behavior = { _, _ -> prefetched.await(); DependencyInstallOutcome.Succeeded(null) }

        store.installWithDependencies(node)

        eventually { store.state(node) as? DependencyInstallState.Installed }
        assertEquals(1, executed.count { it == node })
        eventually { Unit.takeIf { store.logText(node).contains("prefetch HTTP 503") } }
    }

    @Test
    fun stoppingTheQueueAlsoStopsNodePrefetch() = runBlocking {
        val store = store()
        val debianBase = DependencyTargetId(LinuxDistribution.DEBIAN, DependencyTarget.BASE)
        val node = DependencyTargetId(LinuxDistribution.DEBIAN, DependencyTarget.NODE)
        val prefetched = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        installer(node).prefetchBehavior = {
            prefetched.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                stopped.complete(Unit)
            }
        }
        installer(debianBase).behavior = { _, _ -> awaitCancellation() }
        store.installWithDependencies(node)
        withTimeout(5_000) { prefetched.await() }

        scope.cancel()

        withTimeout(5_000) { stopped.await() }
        eventually { store.state(node) as? DependencyInstallState.Failed }
        assertFalse(executed.contains(node))
    }

    @Test
    fun foregroundDenialDoesNotStartNodePrefetch() = runBlocking {
        val store = store(foregroundAvailable = false)
        val node = DependencyTargetId(LinuxDistribution.DEBIAN, DependencyTarget.NODE)
        var prefetchCalls = 0
        installer(node).prefetchBehavior = { prefetchCalls++ }

        store.installWithDependencies(node)

        eventually { store.state(node) as? DependencyInstallState.Failed }
        assertEquals(0, prefetchCalls)
    }

    @Test
    fun withoutForegroundOnlyTargetsThatNeedItFail() = runBlocking<Unit> {
        val store = store(foregroundAvailable = false)
        val independent = DependencyTargetId(LinuxDistribution.DEBIAN, DependencyTarget.BASE)
        installer(base).requiresForeground = true
        installer(independent).requiresForeground = false
        installer(independent).behavior = { _, _ -> DependencyInstallOutcome.Succeeded(null) }

        store.install(base)
        val failed = eventually { store.state(base) as? DependencyInstallState.Failed }
        assertEquals(context.getString(R.string.capability_background_failed), failed.reason)

        store.install(independent)
        val installed = eventually { store.state(independent) as? DependencyInstallState.Installed }
        assertEquals(null, installed.version)
    }

    @Test
    fun installAllQueuesAvailableTargetsInDependencyOrder() = runBlocking {
        val store = store()
        installer(base).ready = true
        store.refreshNow(listOf(base))

        val queued = store.installAll(LinuxDistribution.ALPINE)

        val expected = DependencyTarget.installOrder(LinuxDistribution.ALPINE)
            .filter { it != DependencyTarget.BASE }
            .map { DependencyTargetId(LinuxDistribution.ALPINE, it) }
        assertEquals(expected, queued)
        // Alpine 仓库没有 Android 构建工具，不进入队列。
        assertFalse(DependencyTargetId(LinuxDistribution.ALPINE, DependencyTarget.ANDROID_BUILD) in queued)
        eventually { if (queued.all { store.state(it) is DependencyInstallState.Installed }) Unit else null }
        assertEquals(expected, executed.toList())
        // 全部装好后再点一次不会重复排队。
        eventually { if (!store.busy) Unit else null }
        assertTrue(store.installAll(LinuxDistribution.ALPINE).isEmpty())
    }

    @Test
    fun failedPrerequisiteEndsDependentsWithTheRealReasonWithoutRunningThem() = runBlocking {
        val store = store()
        installer(base).behavior = { _, _ -> DependencyInstallOutcome.Failed(DependencyInstallStage.DOWNLOADING, "HTTP 503 · mirror.invalid") }

        val queued = store.installAll(LinuxDistribution.ALPINE)
        eventually { if (queued.none { store.state(it).isPending }) Unit else null }

        assertEquals(listOf(base), executed.toList())
        val toolsFailure = store.state(tools) as DependencyInstallState.Failed
        assertEquals(
            context.getString(
                R.string.maple_dependencies_reason_requires_failed,
                context.getString(R.string.maple_dependencies_target_base),
            ),
            toolsFailure.reason,
        )
        val git = DependencyTargetId(LinuxDistribution.ALPINE, DependencyTarget.GIT)
        val gitReason = context.getString(
            R.string.maple_dependencies_reason_requires_failed,
            context.getString(R.string.maple_dependencies_target_base_tools),
        )
        assertEquals(gitReason, (store.state(git) as DependencyInstallState.Failed).reason)
        assertTrue(store.logText(git).contains(gitReason))

        // 修好前置后再次“全部安装”：失败过的目标按重试处理，依次装好。
        installer(base).behavior = { _, _ -> DependencyInstallOutcome.Succeeded("3.24") }
        eventually { if (!store.busy) Unit else null }
        assertEquals(queued, store.installAll(LinuxDistribution.ALPINE))
        eventually { if (queued.all { store.state(it) is DependencyInstallState.Installed }) Unit else null }
        assertTrue(store.logText(base).contains(context.getString(R.string.maple_dependencies_log_retry, base.value)))
    }

    @Test
    fun partialInstallStaysFailedAndRetryCleansUpBeforeMarkingInstalled() = runBlocking {
        val store = store()
        // 与真实安装器相同的约定：先解到暂存目录，完成标记最后写入，换到正式位置后才算就绪。
        val environment = temporaryFolder.newFolder("environment")
        val rootfs = File(environment, "rootfs")
        val staging = File(environment, "rootfs.installing")
        val marker = File(rootfs, ".eta-environment-ready")
        installer(base).probeOverride = { if (marker.isFile) DependencyProbe.Ready("3.24") else DependencyProbe.Missing }
        installer(base).behavior = { log, progress ->
            staging.mkdirs()
            repeat(40) { index -> File(staging, "file-$index").writeText("x") }
            progress(DependencyInstallProgress(DependencyInstallStage.EXTRACTING, extractedEntries = 40))
            log.line("write failed: No space left on device")
            DependencyInstallOutcome.Failed(DependencyInstallStage.EXTRACTING, "No space left on device")
        }

        store.install(base)
        val failed = eventually { store.state(base) as? DependencyInstallState.Failed }
        assertEquals(DependencyInstallStage.EXTRACTING, failed.stage)
        assertTrue(staging.isDirectory)
        assertFalse(marker.exists())
        // 半截的暂存目录不会被探测成“已安装”。
        store.refreshNow(listOf(base))
        assertEquals(failed, store.state(base))

        val sawEntries = CompletableDeferred<Long>()
        installer(base).behavior = { log, progress ->
            if (staging.exists()) {
                log.line("remove unfinished ${staging.name}")
                assertTrue(staging.deleteRecursively())
            }
            staging.mkdirs()
            repeat(60) { index -> File(staging, "file-$index").writeText("x") }
            progress(DependencyInstallProgress(DependencyInstallStage.EXTRACTING, extractedEntries = 60))
            sawEntries.await()
            File(staging, marker.name).writeText("version=3.24\n")
            assertTrue(staging.renameTo(rootfs))
            DependencyInstallOutcome.Succeeded("3.24")
        }
        assertTrue(store.retry(base))
        val extracting = eventually { (store.state(base) as? DependencyInstallState.Installing)?.takeIf { it.extractedEntries == 60L } }
        assertEquals(DependencyInstallStage.EXTRACTING, extracting.stage)
        sawEntries.complete(60)

        assertEquals(DependencyInstallState.Installed("3.24"), eventually { store.state(base) as? DependencyInstallState.Installed })
        assertFalse(staging.exists())
        assertTrue(marker.isFile)
        assertEquals(60, rootfs.listFiles { file -> file.name.startsWith("file-") }!!.size)
        store.refreshNow(listOf(base))
        assertEquals(DependencyInstallState.Installed("3.24"), store.state(base))
        val log = store.logText(base)
        assertTrue(log.indexOf("No space left on device") < log.indexOf("remove unfinished rootfs.installing"))
    }

    @Test
    fun packageManagerOutputDrivesTheCurrentPackage() = runBlocking {
        val store = store()
        val gate = CompletableDeferred<Unit>()
        installer(tools).behavior = { log, progress ->
            progress(DependencyInstallProgress(DependencyInstallStage.INSTALLING_PACKAGES))
            log.line("(3/12) Installing curl (8.14.1-r0)")
            gate.await()
            DependencyInstallOutcome.Succeeded(null)
        }

        store.install(tools)
        val installing = eventually { (store.state(tools) as? DependencyInstallState.Installing)?.takeIf { it.currentPackage != null } }
        assertEquals("curl", installing.currentPackage)
        assertEquals(3, installing.packageIndex)
        assertEquals(12, installing.packageTotal)
        assertEquals(0L, installing.startedAtMillis)

        gate.complete(Unit)
        eventually { store.state(tools) as? DependencyInstallState.Installed }
        Unit
    }

    @Test
    fun targetIdsAreStableStrings() {
        assertEquals("debian-base-tools", DependencyTargetId(LinuxDistribution.DEBIAN, DependencyTarget.BASE_TOOLS).value)
        assertEquals(tools, DependencyTargetId.parse("alpine-base-tools"))
        assertEquals(null, DependencyTargetId.parse("alpine-unknown"))
        assertEquals(
            DependencyTargetId.all(),
            DependencyTargetId.all().map { DependencyTargetId.parse(it.value) },
        )
    }

    private suspend fun <T : Any> eventually(read: () -> T?): T = withTimeout(5_000) {
        var value = read()
        while (value == null) {
            delay(10)
            value = read()
        }
        value
    }

    private inner class FakeInstaller(private val id: DependencyTargetId) : DependencyInstaller {
        @Volatile var ready = false
        @Volatile var version: String? = null
        @Volatile var becomesReadyOnSuccess = true
        @Volatile override var requiresForeground = true
        @Volatile var probeOverride: (() -> DependencyProbe)? = null
        @Volatile var prefetchBehavior: suspend (InstallLogSink) -> Unit = {}
        @Volatile var behavior: suspend (InstallLogSink, suspend (DependencyInstallProgress) -> Unit) -> DependencyInstallOutcome =
            { _, _ -> DependencyInstallOutcome.Succeeded(null) }

        override fun probe(): DependencyProbe =
            probeOverride?.invoke() ?: if (ready) DependencyProbe.Ready(version) else DependencyProbe.Missing

        override suspend fun prefetch(log: InstallLogSink) = prefetchBehavior(log)

        override suspend fun install(
            log: InstallLogSink,
            onProgress: suspend (DependencyInstallProgress) -> Unit,
        ): DependencyInstallOutcome {
            executed += id
            val outcome = behavior(log, onProgress)
            if (outcome is DependencyInstallOutcome.Succeeded && becomesReadyOnSuccess) {
                ready = true
                version = outcome.version
            }
            return outcome
        }
    }
}
