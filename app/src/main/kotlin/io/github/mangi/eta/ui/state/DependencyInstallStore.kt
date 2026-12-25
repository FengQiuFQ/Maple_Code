package io.github.mangi.eta.ui.state

import android.content.Context
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.mcp.McpStdioProcessPool
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.linux.InstallLogSink
import io.github.mangi.eta.ui.app.launchForegroundExecution
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 取得前台执行资格后启动 [block]；取不到资格时不启动并返回 null。 */
internal fun interface DependencyForegroundLauncher {
    fun launch(scope: CoroutineScope, block: suspend () -> Unit): Job?
}

/**
 * Linux 环境与依赖安装的 App 级状态所有者。
 *
 * - 安装在自己的 SupervisorJob 作用域里运行，离开页面、旋转屏幕都不中断，状态和日志也不丢；
 *   进程被杀后状态由 [refresh] 按安装器写下的完成标记重新得出，日志从文件恢复。
 * - 同一时间只运行一个安装：后来的请求进入队列并显示“等待中”，按提交顺序执行。
 *   多个安装共用 apk/apt 与同一个 rootfs，并行只会互相锁住或写坏包数据库。
 * - 整个队列持有一份前台执行资格（通知可停止），而不是每个目标各取一次：
 *   排队中的目标开始时 App 可能已在后台，那时系统不允许再启动前台服务。
 */
internal class DependencyInstallStore(
    context: Context,
    private val scope: CoroutineScope,
    private val installerFor: (DependencyTargetId) -> DependencyInstaller,
    private val foreground: DependencyForegroundLauncher,
    logDirectory: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val publishIntervalMillis: Long = PUBLISH_INTERVAL_MILLIS,
    maxLogLines: Int = DependencyInstallLogBook.MAX_LINES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Request(val id: DependencyTargetId, val retry: Boolean)

    private val appContext = context.applicationContext
    private val logBook = DependencyInstallLogBook(logDirectory, maxLines = maxLogLines)
    private val lock = Any()
    private val queue = ArrayDeque<Request>()
    private var draining = false
    private var drainToken: Any? = null
    private val preparations = mutableMapOf<DependencyTargetId, Deferred<DependencyInstallState.Installed>>()

    private val _states = MutableStateFlow<Map<String, DependencyInstallState>>(emptyMap())

    /** 每个目标标识（[DependencyTargetId.value]）的当前状态；没有记录的目标视为未安装。 */
    val states: StateFlow<Map<String, DependencyInstallState>> = _states.asStateFlow()

    private val _activeId = MutableStateFlow<DependencyTargetId?>(null)

    /** 正在运行的目标；没有安装在运行时为 null。 */
    val activeId: StateFlow<DependencyTargetId?> = _activeId.asStateFlow()

    /** 有日志可看的目标标识。 */
    val logsAvailable: StateFlow<Set<String>> = logBook.available

    init {
        scope.launch(ioDispatcher) { logBook.restoreAvailable() }
    }

    fun state(id: DependencyTargetId): DependencyInstallState =
        _states.value[id.value] ?: DependencyInstallState.NotInstalled

    /** 是否有安装在运行或排队；界面据此锁定发行版与执行方式的切换。 */
    val busy: Boolean
        get() = synchronized(lock) { draining || queue.isNotEmpty() }

    /** 加入安装队列；同一目标已在运行或排队时不重复加入并返回 false。 */
    fun install(id: DependencyTargetId): Boolean = enqueue(Request(id, retry = false))

    /** 重新安装失败的目标：日志在分隔线后接着写，保留上一次的完整过程。 */
    fun retry(id: DependencyTargetId): Boolean = enqueue(Request(id, retry = true))

    /** 按依赖顺序准备一个目标；多个入口共用同一队列、状态和日志。 */
    fun installWithDependencies(id: DependencyTargetId, reinstall: Boolean = false): List<DependencyTargetId> =
        generateSequence(id.target) { it.requires }.toList().asReversed().mapNotNull { target ->
            val dependency = DependencyTargetId(id.distribution, target)
            val current = state(dependency)
            when {
                current.isPending -> null
                current is DependencyInstallState.Installed && !(dependency == id && reinstall) -> null
                enqueue(Request(dependency, retry = current is DependencyInstallState.Failed || reinstall && dependency == id)) -> dependency
                else -> null
            }
        }

    /** 模型与手动入口共用安装队列；多个等待者只准备一次，取消等待不会取消别人正在使用的安装。 */
    suspend fun prepareAndAwait(id: DependencyTargetId, reinstall: Boolean = false): DependencyInstallState.Installed {
        val pending = synchronized(lock) {
            preparations[id]?.takeUnless { it.isCompleted } ?: scope.async(start = CoroutineStart.LAZY) {
                val targets = generateSequence(id.target) { it.requires }.toList().asReversed()
                    .map { DependencyTargetId(id.distribution, it) }
                refreshNow(targets)
                installWithDependencies(id, reinstall)
                when (val result = states.first { current ->
                    val target = current[id.value]
                    target is DependencyInstallState.Installed || target is DependencyInstallState.Failed
                }[id.value]) {
                    is DependencyInstallState.Installed -> result
                    is DependencyInstallState.Failed -> error(result.reason)
                    else -> error("Dependency preparation ended without a result")
                }
            }.also { preparations[id] = it }
        }
        pending.invokeOnCompletion {
            synchronized(lock) {
                if (preparations[id] === pending) preparations.remove(id)
            }
        }
        pending.start()
        return pending.await()
    }

    /**
     * 全部安装：按依赖顺序把 [distribution] 上可用、尚未安装也不在队列里的目标依次排队，返回实际排队的目标。
     * 失败过的目标按重试处理（日志接着写）；前置目标失败时后面的目标在执行时直接以“前置未装好”结束，不空跑安装器。
     */
    fun installAll(distribution: LinuxDistribution): List<DependencyTargetId> =
        DependencyTarget.installOrder(distribution).mapNotNull { target ->
            val id = DependencyTargetId(distribution, target)
            val current = state(id)
            when {
                current is DependencyInstallState.Installed || current.isPending -> null
                enqueue(Request(id, retry = current is DependencyInstallState.Failed)) -> id
                else -> null
            }
        }

    /** 后台重新探测真实就绪状态（例如用户在终端里删掉了环境，或切换了执行方式）。 */
    fun refresh(ids: Collection<DependencyTargetId> = DependencyTargetId.all()) {
        scope.launch { refreshNow(ids) }
    }

    /**
     * 探测规则：运行中或排队的目标不动；探测到就绪即为已安装；探测为未就绪时，
     * 失败状态保留（原因仍可见，直到重试），其余回到未安装。
     */
    suspend fun refreshNow(ids: Collection<DependencyTargetId> = DependencyTargetId.all()) {
        val probes = withContext(ioDispatcher) {
            ids.mapNotNull { id ->
                runCatching { installerFor(id).probe() }.getOrNull()?.let { id to it }
            }
        }
        _states.update { current ->
            val next = current.toMutableMap()
            probes.forEach { (id, probe) ->
                val previous = current[id.value] ?: DependencyInstallState.NotInstalled
                next[id.value] = when {
                    previous.isPending -> previous
                    probe is DependencyProbe.Ready -> DependencyInstallState.Installed(probe.version)
                    previous is DependencyInstallState.Failed -> previous
                    else -> DependencyInstallState.NotInstalled
                }
            }
            next
        }
    }

    /** 订阅某个目标的日志；首次订阅时在 IO 线程读取文件，值为 null 表示正在读取。 */
    fun log(id: DependencyTargetId): StateFlow<DependencyLogSnapshot?> {
        val flow = logBook.observe(id.value)
        if (flow.value == null) scope.launch(ioDispatcher) { logBook.snapshot(id.value) }
        return flow
    }

    fun reloadLog(id: DependencyTargetId) {
        scope.launch(ioDispatcher) { logBook.reload(id.value) }
    }

    /** 复制用的全文；读内存，不碰文件。 */
    fun logText(id: DependencyTargetId): String = logBook.text(id.value)

    private fun enqueue(request: Request): Boolean {
        val token = synchronized(lock) {
            if (queue.any { it.id == request.id }) return false
            // 结果已写入但队列循环还没清掉 activeId 的瞬间，目标已不在运行：此时的“重试”要接受，
            // 否则失败后立刻点重试会被当成重复请求丢掉。
            if (_activeId.value == request.id && state(request.id).isPending) return false
            queue.addLast(request)
            setState(request.id, DependencyInstallState.Queued)
            if (draining) {
                null
            } else {
                draining = true
                Any().also { drainToken = it }
            }
        }
        if (token != null) launchDrain(token)
        return true
    }

    private fun launchDrain(token: Any) {
        val job = foreground.launch(scope) { drain() }
        if (job != null) {
            observeDrainCancellation(job, token)
            return
        }
        // 取不到前台执行资格：不依赖前台执行的（chroot）照常安装，其余如实标记失败，不假装在排队。
        val reason = appContext.getString(R.string.capability_background_failed)
        val rejected = synchronized(lock) {
            val blocked = queue.filter { runCatching { installerFor(it.id).requiresForeground }.getOrDefault(true) }
            queue.removeAll(blocked)
            if (queue.isEmpty()) draining = false
            blocked
        }
        rejected.forEach { request ->
            logBook.append(request.id.value, appContext.getString(R.string.maple_dependencies_log_failed, stageLabel(DependencyInstallStage.WAITING), reason))
            setState(request.id, DependencyInstallState.Failed(DependencyInstallStage.WAITING, reason))
        }
        logBook.publish()
        val remaining = synchronized(lock) { queue.isNotEmpty() }
        if (remaining) observeDrainCancellation(scope.launch { drain() }, token)
    }

    /** 前台资格已获取但 Job 在进入 drain 前被取消时，也要终结排队状态。 */
    private fun observeDrainCancellation(job: Job, token: Any) {
        job.invokeOnCompletion { failure ->
            if (failure == null) return@invokeOnCompletion
            val abandoned = synchronized(lock) {
                if (drainToken !== token || !draining) return@synchronized emptyList<Request>()
                queue.toList().also {
                    queue.clear()
                    draining = false
                    _activeId.value = null
                }
            }
            val reason = appContext.getString(R.string.maple_dependencies_reason_stopped)
            abandoned.forEach { request ->
                logBook.append(request.id.value, appContext.getString(R.string.maple_dependencies_log_failed, stageLabel(DependencyInstallStage.WAITING), reason))
                setState(request.id, DependencyInstallState.Failed(DependencyInstallStage.WAITING, reason))
            }
            logBook.publish()
        }
    }

    private suspend fun drain() = coroutineScope {
        // 仅固定 Node 归档可与基础准备重叠；apt、解包和 rootfs 写入仍只在 execute 中串行执行。
        val prefetcher = launch(ioDispatcher) {
            val started = mutableSetOf<DependencyTargetId>()
            states.collect {
                val candidates = synchronized(lock) {
                    queue.map { it.id }.filter { id ->
                        id.distribution == LinuxDistribution.DEBIAN && id.target == DependencyTarget.NODE
                    }
                }
                candidates.filter { started.add(it) }.forEach { id ->
                    launch {
                        try {
                            installerFor(id).prefetch(InstallLogSink { line -> logBook.append(id.value, line) })
                        } catch (cancellation: CancellationException) {
                            throw cancellation
                        } catch (failure: Exception) {
                            // 预取未完成时，轮到目标后仍走原安装器的完整下载与错误处理。
                            logBook.append(id.value, listOfNotNull(failure.javaClass.simpleName, failure.message).joinToString(": "))
                        }
                    }
                }
            }
        }
        val publisher = scope.launch(ioDispatcher) {
            while (isActive) {
                delay(publishIntervalMillis)
                logBook.publish()
            }
        }
        var drainedNormally = false
        try {
            while (true) {
                val next = synchronized(lock) {
                    queue.removeFirstOrNull().also { request ->
                        if (request == null) draining = false
                        _activeId.value = request?.id
                    }
                } ?: break
                execute(next)
            }
            drainedNormally = true
        } finally {
            publisher.cancel()
            withContext(NonCancellable) { prefetcher.cancelAndJoin() }
            // 队列取空时 draining 已在锁内复位，之后的新请求属于下一轮，这里不能再碰队列。
            // 只有被通知里的“停止”取消时，才把没开始过的目标标记为已停止，而不是留在“等待中”。
            val abandoned = if (drainedNormally) {
                emptyList()
            } else {
                synchronized(lock) {
                    val pending = queue.toList()
                    queue.clear()
                    draining = false
                    _activeId.value = null
                    pending
                }
            }
            if (abandoned.isNotEmpty()) {
                val reason = appContext.getString(R.string.maple_dependencies_reason_stopped)
                abandoned.forEach { request ->
                    logBook.append(request.id.value, appContext.getString(R.string.maple_dependencies_log_failed, stageLabel(DependencyInstallStage.WAITING), reason))
                    setState(request.id, DependencyInstallState.Failed(DependencyInstallStage.WAITING, reason))
                }
            }
            logBook.publish()
        }
    }

    private suspend fun execute(request: Request) {
        val id = request.id
        val installer = installerFor(id)
        val key = id.value
        if (logBook.hasLines(key)) logBook.append(key, LOG_SEPARATOR)
        val header = installer.describe().ifBlank { key }
        logBook.append(
            key,
            appContext.getString(
                if (request.retry) R.string.maple_dependencies_log_retry else R.string.maple_dependencies_log_start,
                header,
            ),
        )
        var stage = DependencyInstallStage.CHECKING
        val startedAt = clock()
        // 前置目标刚失败（例如“全部安装”里基础环境没装好）：如实结束，不再空跑安装器。
        val prerequisite = id.target.requires?.let { DependencyTargetId(id.distribution, it) }
        if (prerequisite != null && state(prerequisite) is DependencyInstallState.Failed) {
            val reason = appContext.getString(
                R.string.maple_dependencies_reason_requires_failed,
                appContext.getString(prerequisite.target.titleRes),
            )
            logBook.append(key, appContext.getString(R.string.maple_dependencies_log_failed, stageLabel(stage), reason))
            setState(id, DependencyInstallState.Failed(stage, reason))
            logBook.publish()
            return
        }
        setState(id, DependencyInstallState.Installing(stage, startedAtMillis = startedAt))
        logBook.append(key, appContext.getString(R.string.maple_dependencies_log_stage, stageLabel(stage)))
        // 包管理器的真实输出里读出当前软件包、计数与 apt 下载字节；输出逐行在读取线程到达。
        val packages = PackageManagerProgressTracker()
        val sink = InstallLogSink { line ->
            logBook.append(key, line)
            packages.consume(line)?.let { activity -> updateInstalling(id) { it.withPackageActivity(activity) } }
        }
        try {
            val outcome = withContext(ioDispatcher) {
                val installed = installer.install(sink) { progress ->
                    if (progress.stage != stage) {
                        stage = progress.stage
                        logBook.append(key, appContext.getString(R.string.maple_dependencies_log_stage, stageLabel(stage)))
                    }
                    updateInstalling(id) { previous -> previous.withProgress(progress, startedAt) }
                }
                if (installed !is DependencyInstallOutcome.Succeeded) return@withContext installed
                if (stage != DependencyInstallStage.VERIFYING) {
                    stage = DependencyInstallStage.VERIFYING
                    logBook.append(key, appContext.getString(R.string.maple_dependencies_log_stage, stageLabel(stage)))
                    updateInstalling(id) { previous ->
                        previous.withProgress(DependencyInstallProgress(stage), startedAt)
                    }
                }
                when (val probe = installer.probe()) {
                    is DependencyProbe.Ready -> installed.copy(version = probe.version ?: installed.version)
                    DependencyProbe.Missing -> DependencyInstallOutcome.Failed(
                        DependencyInstallStage.VERIFYING,
                        appContext.getString(
                            R.string.maple_dependencies_reason_not_ready,
                            appContext.getString(id.target.titleRes),
                        ),
                    )
                }
            }
            when (outcome) {
                is DependencyInstallOutcome.Succeeded -> {
                    val installed = DependencyInstallState.Installed(outcome.version)
                    logBook.append(
                        key,
                        appContext.getString(
                            R.string.maple_dependencies_log_done,
                            listOfNotNull(appContext.getString(R.string.maple_state_installed), outcome.version).joinToString(" "),
                        ),
                    )
                    setState(id, installed)
                }
                is DependencyInstallOutcome.Failed -> {
                    logBook.append(key, appContext.getString(R.string.maple_dependencies_log_failed, stageLabel(outcome.stage), outcome.reason))
                    setState(id, DependencyInstallState.Failed(outcome.stage, outcome.reason))
                }
            }
        } catch (cancellation: CancellationException) {
            val reason = appContext.getString(R.string.maple_dependencies_reason_stopped)
            logBook.append(key, appContext.getString(R.string.maple_dependencies_log_failed, stageLabel(stage), reason))
            setState(id, DependencyInstallState.Failed(stage, reason))
            throw cancellation
        } catch (failure: Throwable) {
            // 安装器未预料的异常也给出真实类型与消息，状态不能停在“安装中”。
            val reason = appContext.getString(
                R.string.maple_dependencies_reason_unexpected,
                listOfNotNull(failure.javaClass.simpleName, failure.message).joinToString(": "),
            )
            logBook.append(key, appContext.getString(R.string.maple_dependencies_log_failed, stageLabel(stage), reason))
            setState(id, DependencyInstallState.Failed(stage, reason))
        } finally {
            logBook.publish()
        }
    }

    private fun setState(id: DependencyTargetId, state: DependencyInstallState) {
        _states.update { it + (id.value to state) }
    }

    /** 只改正在安装的状态；结果已写入（成功、失败）后迟到的输出行不再把状态拉回“安装中”。 */
    private fun updateInstalling(
        id: DependencyTargetId,
        transform: (DependencyInstallState.Installing) -> DependencyInstallState.Installing,
    ) {
        _states.update { current ->
            val installing = current[id.value] as? DependencyInstallState.Installing ?: return@update current
            current + (id.value to transform(installing))
        }
    }

    private fun DependencyInstallState.Installing.withProgress(
        progress: DependencyInstallProgress,
        startedAt: Long,
    ): DependencyInstallState.Installing {
        val samePhase = stage == progress.stage
        // 同一阶段里，包管理器读出的包与字节比安装器的阶段事件更新，不被阶段事件清空。
        val keepPackageBytes = samePhase && progress.totalBytes == 0L
        return DependencyInstallState.Installing(
            stage = progress.stage,
            downloadedBytes = if (keepPackageBytes) downloadedBytes else progress.downloadedBytes,
            totalBytes = if (keepPackageBytes) totalBytes else progress.totalBytes,
            item = progress.item,
            startedAtMillis = startedAt,
            extractedEntries = if (samePhase) maxOf(extractedEntries, progress.extractedEntries) else progress.extractedEntries,
            currentPackage = if (samePhase) currentPackage else null,
            packageIndex = if (samePhase) packageIndex else 0,
            packageTotal = if (samePhase) packageTotal else 0,
        )
    }

    private fun DependencyInstallState.Installing.withPackageActivity(activity: PackageActivity): DependencyInstallState.Installing {
        // 制品下载阶段的字节进度来自校验下载器，不让包管理器的计数覆盖。
        val useAptBytes = stage != DependencyInstallStage.DOWNLOADING && activity.plannedBytes > 0L
        return copy(
            currentPackage = activity.name ?: currentPackage,
            packageIndex = activity.index,
            packageTotal = activity.total,
            downloadedBytes = if (useAptBytes) activity.fetchedBytes else downloadedBytes,
            totalBytes = if (useAptBytes) activity.plannedBytes else totalBytes,
        )
    }

    private fun stageLabel(stage: DependencyInstallStage): String = appContext.getString(stage.labelRes())

    companion object {
        private const val PUBLISH_INTERVAL_MILLIS = 250L
        private const val LOG_SEPARATOR = "────────────────"

        @Volatile
        private var instance: DependencyInstallStore? = null

        fun get(context: Context): DependencyInstallStore = instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { store ->
                instance = store
                // 启动预热会先取一次 Store；在 Linux 环境里运行的 stdio MCP 进程池随之拿到应用上下文。
                McpStdioProcessPool.initialize(context.applicationContext)
            }
        }

        private fun create(context: Context): DependencyInstallStore = DependencyInstallStore(
            context = context,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            installerFor = { id -> LinuxDependencyInstaller(context, id) },
            foreground = { scope, block ->
                scope.launchForegroundExecution(context = context, onUnavailable = {}, block = block)
            },
            logDirectory = File(context.filesDir, "dependency-install-logs"),
        )
    }
}
