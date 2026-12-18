package io.github.mangi.eta.data.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import io.github.mangi.eta.BuildConfig
import io.github.mangi.eta.data.t3.T3Repository
import io.github.mangi.eta.data.t3.preferredAppUpdate
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 失败发生在哪一步：决定界面给“重新检查”“重新下载”还是“重新安装”。 */
internal enum class AppUpdateStage { Check, Download, Install }

internal sealed interface AppUpdateState {
    /** 本次进程还没有检查过。 */
    data object Idle : AppUpdateState

    data object Checking : AppUpdateState

    data object Latest : AppUpdateState

    data class Available(val release: AppLatestRelease) : AppUpdateState

    /** [totalBytes] 为 0 表示服务端没给长度、清单也没给大小，进度不确定。 */
    data class Downloading(
        val release: AppLatestRelease,
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : AppUpdateState {
        val fraction: Float?
            get() = if (totalBytes > 0L) {
                (downloadedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
            } else {
                null
            }
    }

    /** 已下载并通过校验，等待安装。 */
    data class Downloaded(val release: AppLatestRelease, val file: File) : AppUpdateState

    /** 正在写入安装会话。 */
    data class Installing(val release: AppLatestRelease, val file: File) : AppUpdateState

    /** 系统要求用户在确认页上点安装；应用不在前台时确认页打不开，需要用户回来再点一次。 */
    data class AwaitingConfirmation(val release: AppLatestRelease, val file: File) : AppUpdateState

    /** [reason] 是真实原因：HTTP 状态码、系统或网络给出的原文、校验差异。 */
    data class Failed(
        val stage: AppUpdateStage,
        val reason: String,
        val release: AppLatestRelease?,
        val file: File? = null,
    ) : AppUpdateState
}

/**
 * 应用更新的 App 级状态所有者：检查、下载、校验、安装都在自己的作用域里运行，
 * 离开关于页或关掉启动弹窗都不会中断下载；关于页与启动弹窗看到的是同一份状态。
 *
 * 未配置更新源（[AppUpdateChecker.RELEASE_MANIFEST_URL] 为空）时一切保持静默：不检查、不弹窗。
 */
internal class AppUpdateStore private constructor(
    context: Context,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val downloader = AppUpdateDownloader()

    private val mutableState = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = mutableState.asStateFlow()

    private val mutableLaunchPrompt = MutableStateFlow<AppLatestRelease?>(null)

    /** 启动时发现的新版本；不为 null 时根界面弹出更新弹窗。 */
    val launchPrompt: StateFlow<AppLatestRelease?> = mutableLaunchPrompt.asStateFlow()

    @Volatile
    private var confirmation: Intent? = null

    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private var installJob: Job? = null

    /**
     * 本次运行里选了“下次再说”的 T3 版本（比较用版本号）。只记在内存里：重启应用、后台发布更高的版本，
     * 或 StrongUpdate 改回强制时都会再次弹出（与 Maple 检测一致）。
     */
    @Volatile
    private var postponedT3Version: String? = null

    /** 最近一次下载并通过校验的安装包；重新检查得到同一版本时据此回到“待安装”。 */
    @Volatile
    private var lastDownloaded: AppUpdateState.Downloaded? = null

    val isConfigured: Boolean get() = AppUpdateChecker.isConfigured

    val currentVersion: String get() = BuildConfig.VERSION_NAME

    /** 手动检查。下载或安装进行中时不打断它们。 */
    fun check() {
        if (!isConfigured || checkJob?.isActive == true || isBusy()) return
        // 同步进入“检查中”：调用方在下一帧就能看到，不会把上一次的结果当成这次的。
        mutableState.value = AppUpdateState.Checking
        checkJob = scope.launch { performCheck() }
    }

    /**
     * 每次回到前台先检查 T3；T3 更新按服务要求展示，其他更新同一天最多提示一次。
     */
    fun checkAtLaunch() {
        synchronized(this) {
            if (!isConfigured || checkJob?.isActive == true || isBusy()) return
            checkJob = scope.launch {
                val release = performCheck() ?: return@launch
                when {
                    // T3 更新每次回到前台都提示；不强制的版本在本次运行里点过“下次再说”就不再打扰。
                    release.source == AppUpdateSource.T3 -> {
                        if (release.mandatory || release.comparisonVersion != postponedT3Version) {
                            mutableLaunchPrompt.value = release
                        }
                    }
                    !promptedToday() -> {
                        preferences.edit().putLong(KEY_PROMPT_DAY, today()).apply()
                        mutableLaunchPrompt.value = release
                    }
                }
            }
        }
    }

    /** 关掉启动更新弹窗；不强制的 T3 版本记为“下次再说”，本次运行里不再自动弹出。 */
    fun dismissLaunchPrompt() {
        mutableLaunchPrompt.value
            ?.takeIf { it.source == AppUpdateSource.T3 && !it.mandatory }
            ?.let { postponedT3Version = it.comparisonVersion }
        mutableLaunchPrompt.value = null
    }

    /** 下载可用的新版本；失败后再次调用即重新下载（下载失败）或从“有新版本”重新开始。 */
    fun download() {
        val release = when (val current = mutableState.value) {
            is AppUpdateState.Available -> current.release
            is AppUpdateState.Failed -> current.release ?: return
            else -> return
        }
        if (downloadJob?.isActive == true) return
        mutableState.value = AppUpdateState.Downloading(release, 0L, release.size ?: 0L)
        downloadJob = scope.launch {
            val directory = File(appContext.cacheDir, DOWNLOAD_DIRECTORY)
            val target = File(directory, fileNameFor(release))
            var lastPublished = 0L
            try {
                withContext(Dispatchers.IO) {
                    // 旧版本留下的安装包不再有用，开始前清掉，避免缓存目录越积越多。
                    directory.listFiles()?.filter { it.name != target.name }?.forEach { it.delete() }
                }
                // 官方地址失败（网络不通、被替换的内容、校验不符）时依次改走加速前缀；每次都完整校验大小与 SHA-256。
                var file: File? = null
                var firstFailure: IOException? = null
                for (url in AppUpdateChecker.downloadCandidates(release.url)) {
                    try {
                        file = downloader.download(
                            url = url,
                            target = target,
                            expectedSize = release.size,
                            expectedSha256 = release.sha256,
                        ) { downloaded, total ->
                            val now = clock()
                            if (now - lastPublished >= PROGRESS_INTERVAL_MILLIS || (total > 0L && downloaded >= total)) {
                                lastPublished = now
                                // 取消后迟到的进度不能把状态改回下载中。
                                mutableState.update { current ->
                                    if (current is AppUpdateState.Downloading && current.release == release) {
                                        AppUpdateState.Downloading(release, downloaded, total)
                                    } else {
                                        current
                                    }
                                }
                            }
                        }
                        break
                    } catch (failure: IOException) {
                        if (firstFailure == null) firstFailure = failure
                    }
                }
                mutableState.value = AppUpdateState.Downloaded(release, file ?: throw firstFailure!!)
                    .also { lastDownloaded = it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: IOException) {
                mutableState.value = AppUpdateState.Failed(AppUpdateStage.Download, failure.reasonText(), release)
            }
        }
    }

    /** 取消下载，回到“有新版本”。 */
    fun cancelDownload() {
        val current = mutableState.value as? AppUpdateState.Downloading ?: return
        downloadJob?.cancel()
        downloadJob = null
        mutableState.value = AppUpdateState.Available(current.release)
    }

    /**
     * 安装已下载的安装包。调用前界面应确认“安装未知应用”已允许（[AppUpdateInstaller.canRequestInstalls]），
     * 未允许时界面展示该状态并给出打开设置的入口。
     */
    fun install() {
        val (release, file) = when (val current = mutableState.value) {
            is AppUpdateState.Downloaded -> current.release to current.file
            is AppUpdateState.Failed -> {
                val failedFile = current.file
                if (current.stage != AppUpdateStage.Install || current.release == null || failedFile == null) return
                current.release to failedFile
            }
            else -> return
        }
        if (installJob?.isActive == true) return
        if (!file.isFile) {
            // 缓存目录可能被系统清理：安装包不在了就回到重新下载。
            mutableState.value = AppUpdateState.Available(release)
            return
        }
        mutableState.value = AppUpdateState.Installing(release, file)
        installJob = scope.launch {
            try {
                AppUpdateInstaller.install(appContext, file).collect { event ->
                    when (event) {
                        is AppInstallEvent.NeedsConfirmation -> {
                            confirmation = event.confirmation
                            mutableState.value = AppUpdateState.AwaitingConfirmation(release, file)
                            openConfirmation(appContext)
                        }
                        AppInstallEvent.Succeeded -> {
                            confirmation = null
                            mutableState.value = AppUpdateState.Latest
                        }
                        is AppInstallEvent.Failed -> {
                            confirmation = null
                            mutableState.value = AppUpdateState.Failed(AppUpdateStage.Install, event.reason, release, file)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: IOException) {
                confirmation = null
                mutableState.value = AppUpdateState.Failed(AppUpdateStage.Install, failure.reasonText(), release, file)
            }
        }
    }

    /**
     * 打开系统的安装确认页。返回 null 表示已打开；打不开时返回系统给出的原因。
     * 应用在后台时系统会拦下这个跳转，界面回到前台后可以再调用一次。
     */
    fun openConfirmation(context: Context): String? {
        val intent = confirmation ?: return null
        return try {
            context.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            null
        } catch (failure: ActivityNotFoundException) {
            failure.reasonText()
        } catch (failure: SecurityException) {
            failure.reasonText()
        }
    }

    private suspend fun performCheck(): AppLatestRelease? {
        // 已下载好的同一版本在重新检查后保持“待安装”，不必再下一遍。
        val downloaded = lastDownloaded
        mutableState.value = AppUpdateState.Checking
        val result = try {
            Result.success(preferredAppUpdate(
                t3 = { T3Repository.get(appContext).checkUpdate(currentVersion) },
                github = { withContext(Dispatchers.IO) { AppUpdateChecker.fetchLatest() } },
            ))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
        val release = result.getOrNull()
        mutableState.value = when {
            release == null -> AppUpdateState.Failed(
                AppUpdateStage.Check,
                result.exceptionOrNull()?.reasonText().orEmpty(),
                release = null,
            )
            !AppUpdateChecker.isNewer(release, currentVersion, BuildConfig.VERSION_CODE.toLong()) -> AppUpdateState.Latest
            downloaded != null && downloaded.release == release && downloaded.file.isFile -> downloaded
            else -> AppUpdateState.Available(release)
        }
        return release?.takeIf { AppUpdateChecker.isNewer(it, currentVersion, BuildConfig.VERSION_CODE.toLong()) }
    }

    private fun isBusy(): Boolean = when (mutableState.value) {
        is AppUpdateState.Downloading,
        is AppUpdateState.Installing,
        is AppUpdateState.AwaitingConfirmation,
        -> true
        else -> false
    }

    private fun promptedToday(): Boolean = preferences.getLong(KEY_PROMPT_DAY, -1L) == today()

    private fun today(): Long = Instant.ofEpochMilli(clock()).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

    private fun Throwable.reasonText(): String = message?.takeIf { it.isNotBlank() } ?: javaClass.simpleName

    companion object {
        private const val PREFERENCES_NAME = "maple_update"
        private const val KEY_PROMPT_DAY = "launch_prompt_epoch_day"
        private const val DOWNLOAD_DIRECTORY = "updates"
        private const val PROGRESS_INTERVAL_MILLIS = 120L
        private val UNSAFE_FILE_CHARS = Regex("[^A-Za-z0-9._-]")

        @Volatile
        private var instance: AppUpdateStore? = null

        fun get(context: Context): AppUpdateStore = instance ?: synchronized(this) {
            instance ?: AppUpdateStore(
                context = context.applicationContext,
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            ).also { instance = it }
        }

        /** 安装包文件名：只保留路径安全的字符。 */
        internal fun fileNameFor(release: AppLatestRelease): String =
            "Maple_Code-" + release.version.replace(UNSAFE_FILE_CHARS, "_") + ".apk"
    }
}
