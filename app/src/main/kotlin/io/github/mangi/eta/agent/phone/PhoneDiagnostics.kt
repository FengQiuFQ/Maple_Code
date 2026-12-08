package io.github.mangi.eta.agent.phone

import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.approval.ApprovalNotifier
import io.github.mangi.eta.agent.device.privileged.PrivilegedConnections
import io.github.mangi.eta.agent.phone.privacy.ScreenTextMasker
import io.github.mangi.eta.agent.tool.device.AndroidShellTool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 本地读屏自测的结果；只在手机操控页显示，不发送给任何模型。 */
internal sealed interface ScreenReadResult {
    data class Ok(
        val packageName: String,
        val appLabel: String,
        val elementCount: Int,
        val textCount: Int,
        val maskedCount: Int,
        val passwordCount: Int,
        val elapsedMs: Long,
        val sample: List<String>,
    ) : ScreenReadResult

    data class Failed(val code: String) : ScreenReadResult
}

internal object PhoneScreenReader {
    /** 读取当前屏幕一次（阻塞，不能在主线程调用）。文字按发给模型前的同一套规则打码。 */
    fun readOnce(context: Context): ScreenReadResult {
        val service = AgentAccessibilityService.current() ?: return ScreenReadResult.Failed("SERVICE_UNAVAILABLE")
        val started = SystemClock.elapsedRealtime()
        val observation = service.observeNodeSnapshot(maxNodes = 400)
        val snapshot = observation.snapshot ?: return ScreenReadResult.Failed(observation.status.name)
        var masked = 0
        var passwords = 0
        val texts = snapshot.nodes.mapNotNull { node ->
            if (node.password) passwords++
            val (text, desc, _) = ScreenTextMasker.maskNode(node.text, node.desc, node.hint, node.viewId, node.password)
            if (text != node.text || desc != node.desc) masked++
            text.ifBlank { desc }.takeIf(String::isNotBlank)
        }
        return ScreenReadResult.Ok(
            packageName = snapshot.packageName,
            appLabel = PhoneApps.label(context, snapshot.packageName),
            elementCount = snapshot.nodes.size,
            textCount = texts.size,
            maskedCount = masked,
            passwordCount = passwords,
            elapsedMs = SystemClock.elapsedRealtime() - started,
            sample = texts.take(8).map { it.take(40) },
        )
    }
}

/** 自检项；没有运行过的项目显示“未运行”，不会显示为通过。 */
internal enum class SelfCheckItem { SERVICE, SCREENSHOT, GESTURE, OVERLAY, NOTIFICATIONS, CONNECTION }

internal sealed interface SelfCheckState {
    data object NotRun : SelfCheckState
    data object Running : SelfCheckState
    data class Passed(val detail: String = "") : SelfCheckState
    data class Failed(val reason: String) : SelfCheckState
    data class Skipped(val reason: String) : SelfCheckState
}

internal object PhoneSelfCheck {
    /** 逐项真实执行（阻塞，在后台线程调用）。[onUpdate] 每项开始与结束时回调。 */
    fun run(context: Context, onUpdate: (SelfCheckItem, SelfCheckState) -> Unit) {
        SelfCheckItem.entries.forEach { item ->
            onUpdate(item, SelfCheckState.Running)
            onUpdate(item, runCatching { check(context, item) }.getOrElse { SelfCheckState.Failed(it.message ?: it.javaClass.simpleName) })
        }
    }

    private fun check(context: Context, item: SelfCheckItem): SelfCheckState {
        val service = AgentAccessibilityService.current()
        return when (item) {
            SelfCheckItem.SERVICE ->
                if (service != null) SelfCheckState.Passed() else SelfCheckState.Failed("SERVICE_UNAVAILABLE")
            SelfCheckItem.SCREENSHOT -> {
                service ?: return SelfCheckState.Skipped("SERVICE_UNAVAILABLE")
                val shot = service.captureDisplayScreenshot(android.view.Display.DEFAULT_DISPLAY)
                val bitmap = shot.bitmap
                if (bitmap != null) {
                    SelfCheckState.Passed("${bitmap.width}×${bitmap.height}").also { bitmap.recycle() }
                } else {
                    SelfCheckState.Failed(shot.failureCodes.entries.joinToString { "${it.key}:${it.value}" }.ifBlank { "NO_BITMAP" })
                }
            }
            SelfCheckItem.GESTURE -> {
                service ?: return SelfCheckState.Skipped("SERVICE_UNAVAILABLE")
                // 点在状态栏最上沿的中间：不落在任何应用控件上，只验证手势能被系统接受并完成。
                val width = context.resources.displayMetrics.widthPixels
                val result = service.gestureTap(width / 2f, 1f, durationMs = 30)
                if (result.ok) SelfCheckState.Passed(result.method) else SelfCheckState.Failed(result.code.ifBlank { result.message })
            }
            SelfCheckItem.OVERLAY ->
                if (service != null || Settings.canDrawOverlays(context)) SelfCheckState.Passed()
                else SelfCheckState.Failed("NO_OVERLAY_PERMISSION")
            SelfCheckItem.NOTIFICATIONS ->
                if (ApprovalNotifier.canPost(context)) SelfCheckState.Passed() else SelfCheckState.Failed("NOTIFICATIONS_BLOCKED")
            SelfCheckItem.CONNECTION -> {
                PrivilegedConnections.init(context)
                PrivilegedConnections.refresh()
                val backend = PrivilegedConnections.activeBackend() ?: return SelfCheckState.Skipped("NO_CONNECTION")
                val identity = backend.identity() ?: return SelfCheckState.Failed("NO_IDENTITY")
                val result = backend.exec("id -u", 10_000L, 1_024)
                val uid = result.stdout.trim().toIntOrNull()
                when {
                    result.error != null -> SelfCheckState.Failed(result.error)
                    uid == null -> SelfCheckState.Failed(result.stderr.trim().ifBlank { "EXIT_${result.exitCode}" })
                    else -> SelfCheckState.Passed("${identity.kind.wire} · ${AndroidShellTool.identityLabel(identity.copy(uid = uid))}")
                }
            }
        }
    }
}

/**
 * 无障碍被系统关掉后自动重新打开：通过已连接的 Shizuku 或 Root 为本应用授予 WRITE_SECURE_SETTINGS，
 * 之后只把本应用的无障碍服务加回启用列表，其他服务不动。失败后按 2 倍退避，最长 10 分钟。
 */
internal object AccessibilityAutoRestore {
    const val MAX_BACKOFF_MS = 600_000L
    private const val FIRST_BACKOFF_MS = 2_000L

    data class State(val granted: Boolean = false, val lastRestoreEpochMs: Long = 0L, val lastError: String? = null)

    private val mutable = MutableStateFlow(State())
    val state: StateFlow<State> = mutable.asStateFlow()

    private val handler = Handler(Looper.getMainLooper())
    private var observer: ContentObserver? = null
    private var backoffMs = FIRST_BACKOFF_MS
    private var appContext: Context? = null

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    /** 通过提权连接授予权限（阻塞）。返回失败原因，成功返回 null。 */
    fun grant(context: Context): String? {
        PrivilegedConnections.init(context)
        val backend = PrivilegedConnections.activeBackend() ?: return "NO_CONNECTION"
        val result = backend.exec("pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS", 15_000L, 4_096)
        val error = result.error ?: result.stderr.trim().takeIf { !result.ok && it.isNotBlank() }
            ?: if (!result.ok) "EXIT_${result.exitCode}" else null
        mutable.value = mutable.value.copy(granted = hasPermission(context), lastError = error)
        return error
    }

    /** 打开时开始监听无障碍列表；在主线程调用。 */
    fun sync(context: Context) {
        val app = context.applicationContext
        appContext = app
        val enabled = PhoneControlSettingsStore.current(app).autoRestoreAccessibility
        mutable.value = mutable.value.copy(granted = hasPermission(app))
        if (!enabled) {
            observer?.let { runCatching { app.contentResolver.unregisterContentObserver(it) } }
            observer = null
            handler.removeCallbacks(restore)
            return
        }
        if (observer != null) return
        val created = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) =
                schedule((lastAttemptElapsedMs + lastDelayMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        }
        app.contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, created,
        )
        observer = created
        schedule(0L)
    }

    private val restore = Runnable { restoreNow() }

    private fun schedule(delayMs: Long) {
        handler.removeCallbacks(restore)
        handler.postDelayed(restore, delayMs)
    }

    private var lastAttemptElapsedMs = 0L
    private var lastDelayMs = 0L

    private fun restoreNow() {
        val context = appContext ?: return
        if (!PhoneControlSettingsStore.current(context).autoRestoreAccessibility) return
        val component = ComponentName(context, AgentAccessibilityService::class.java).flattenToString()
        val current = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val list = current.split(':').filter(String::isNotBlank)
        if (list.any { it.equals(component, ignoreCase = true) }) {
            backoffMs = FIRST_BACKOFF_MS
            return
        }
        if (!hasPermission(context)) {
            mutable.value = mutable.value.copy(granted = false, lastError = "WRITE_SECURE_SETTINGS")
            return
        }
        lastAttemptElapsedMs = SystemClock.elapsedRealtime()
        lastDelayMs = backoffMs
        val ok = runCatching {
            Settings.Secure.putString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                (list + component).joinToString(":"),
            )
            Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        }
        if (ok.isSuccess) {
            mutable.value = mutable.value.copy(lastRestoreEpochMs = System.currentTimeMillis(), lastError = null)
            // 系统可能立刻再次关闭；下一次检查按退避间隔进行。
            schedule(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
        } else {
            mutable.value = mutable.value.copy(lastError = ok.exceptionOrNull()?.message)
            schedule(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
        }
    }
}
