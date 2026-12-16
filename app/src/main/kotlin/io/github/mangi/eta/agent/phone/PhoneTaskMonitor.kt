package io.github.mangi.eta.agent.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import androidx.core.graphics.drawable.toBitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.mangi.eta.agent.approval.ApprovalCenter
import io.github.mangi.eta.agent.approval.PhoneActionKind
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayController
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** 一步手机动作的结果。 */
internal enum class PhoneStepOutcome { DONE, FAILED, DECLINED, TIMED_OUT, HANDED_BACK, USER_HANDLED }

/** 手机任务结束的真实原因。 */
internal enum class PhoneTaskEnd { FINISHED, FAILED, USER_STOPPED, INACTIVE, SCREEN_OFF, LOCKED, HANDBACK_TIMEOUT }

/**
 * 一条操作记录。只有动作种类、应用和结果，不含屏幕文字、截图或坐标；
 * [role] 是控件类型（按钮、输入框…），供技能草稿使用。
 */
internal data class PhoneStep(
    val id: Long,
    val runId: String,
    val atEpochMs: Long,
    val kind: PhoneActionKind,
    val packageName: String?,
    val appLabel: String?,
    val outcome: PhoneStepOutcome,
    val role: String = "",
    val sensitive: Boolean = false,
)

internal data class PhoneTaskState(
    val runId: String,
    val startedAtElapsedMs: Long,
    val packageName: String? = null,
    val appLabel: String? = null,
    val stepCount: Int = 0,
    val acceptedCount: Int = 0,
    val lastActionElapsedMs: Long,
    val onVirtualDisplay: Boolean = false,
    val recent: List<PhoneStep> = emptyList(),
    val declined: Boolean = false,
    val handedBack: Boolean = false,
    val usedSkillId: String? = null,
    val ended: PhoneTaskEnd? = null,
)

/** 停止、暂停与回到应用的执行者：运行时服务在创建浮窗宿主时注册。 */
internal interface PhoneTaskHost {
    fun pause(runId: String)
    fun resume()
    fun stop(runId: String)
    fun openApp(runId: String)
}

/**
 * 手机任务的生命周期：第一次手机动作时开始；主屏任务连续 3 分钟没有新的动作、熄屏或锁屏时结束本轮；
 * 用户停止只结束本轮。所有结束都记下真实原因，供悬浮条、通知与操作记录显示。
 * 操作记录只保存在内存里，App 进程结束即清空。
 */
internal object PhoneTaskMonitor {
    const val INACTIVITY_LIMIT_MS = 180_000L
    private const val WATCH_INTERVAL_MS = 10_000L
    private const val RECENT_LIMIT = 8
    private const val LOG_LIMIT = 2_000

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ids = AtomicLong()
    private val tasks = ConcurrentHashMap<String, PhoneTaskState>()
    private val controllers = ConcurrentHashMap<String, AgentRunController>()
    private val endReasons = ConcurrentHashMap<String, PhoneTaskEnd>()
    private val mutableActive = MutableStateFlow<PhoneTaskState?>(null)
    private val mutableLog = MutableStateFlow<List<PhoneStep>>(emptyList())
    private val mutablePaused = MutableStateFlow(false)

    /** 最近一个仍在运行（或刚结束）的手机任务。 */
    val active: StateFlow<PhoneTaskState?> = mutableActive.asStateFlow()

    /** 本次 App 运行期间的全部操作记录，新的在前。 */
    val log: StateFlow<List<PhoneStep>> = mutableLog.asStateFlow()

    /** 用户是否暂停了当前手机任务；由浮窗宿主根据 GUI 控制状态更新。 */
    val paused: StateFlow<Boolean> = mutablePaused.asStateFlow()

    @Volatile
    var host: PhoneTaskHost? = null

    @Volatile
    private var screenReceiver: BroadcastReceiver? = null
    private var appContext: Context? = null

    private val watchdog = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            tasks.values.filter { it.ended == null }.forEach { task ->
                val waitingOnUser = ApprovalCenter.hasPendingFor(task.runId) ||
                    controllers[task.runId]?.userQuestions?.hasPending == true
                // 虚拟屏空闲时同一轮可能仍在编写代码或等待子代理，不能据此取消整个 run。
                if (!task.onVirtualDisplay && !waitingOnUser && now - task.lastActionElapsedMs >= INACTIVITY_LIMIT_MS) {
                    stop(task.runId, PhoneTaskEnd.INACTIVE)
                }
            }
            if (tasks.values.any { it.ended == null }) mainHandler.postDelayed(this, WATCH_INTERVAL_MS)
        }
    }

    fun isRunning(): Boolean = tasks.values.any { it.ended == null }

    fun task(runId: String): PhoneTaskState? = tasks[runId]

    /** 按 run 记住动作所在的屏幕，其他会话打开虚拟屏不影响主屏任务。 */
    fun ensureStarted(context: Context, runId: String, controller: AgentRunController) {
        controllers[runId] = controller
        val now = SystemClock.elapsedRealtime()
        val virtual = VirtualDisplayController.snapshots.value.active
        val existing = tasks.computeIfPresent(runId) { _, current ->
            current.copy(lastActionElapsedMs = now, onVirtualDisplay = virtual)
        }
        if (existing != null) {
            if (mutableActive.value?.runId == runId) mutableActive.value = existing
            return
        }
        val state = PhoneTaskState(runId = runId, startedAtElapsedMs = now, lastActionElapsedMs = now, onVirtualDisplay = virtual)
        tasks[runId] = state
        endReasons.remove(runId)
        mutableActive.value = state
        appContext = context.applicationContext
        mainHandler.post {
            registerScreenReceiver(context.applicationContext)
            mainHandler.removeCallbacks(watchdog)
            mainHandler.postDelayed(watchdog, WATCH_INTERVAL_MS)
        }
    }

    fun recordStep(
        context: Context,
        runId: String,
        kind: PhoneActionKind,
        packageName: String?,
        outcome: PhoneStepOutcome,
        role: String = "",
        sensitive: Boolean = false,
    ) {
        val label = packageName?.let { PhoneApps.label(context, it) }
        val step = PhoneStep(
            id = ids.incrementAndGet(),
            runId = runId,
            atEpochMs = System.currentTimeMillis(),
            kind = kind,
            packageName = packageName,
            appLabel = label,
            outcome = outcome,
            role = role,
            sensitive = sensitive,
        )
        mutableLog.update { (listOf(step) + it).take(LOG_LIMIT) }
        val updated = tasks.computeIfPresent(runId) { _, current ->
            current.copy(
                packageName = packageName ?: current.packageName,
                appLabel = label ?: current.appLabel,
                stepCount = current.stepCount + if (kind.mutates) 1 else 0,
                acceptedCount = current.acceptedCount + if (kind.mutates && outcome == PhoneStepOutcome.DONE) 1 else 0,
                lastActionElapsedMs = SystemClock.elapsedRealtime(),
                // 打开应用这一步本身就可能创建虚拟屏。
                onVirtualDisplay = VirtualDisplayController.snapshots.value.active,
                recent = (current.recent + step).takeLast(RECENT_LIMIT),
                declined = current.declined || outcome == PhoneStepOutcome.DECLINED || outcome == PhoneStepOutcome.TIMED_OUT,
                handedBack = current.handedBack || outcome == PhoneStepOutcome.HANDED_BACK ||
                    outcome == PhoneStepOutcome.USER_HANDLED,
            )
        }
        if (updated != null && mutableActive.value?.runId == runId) mutableActive.value = updated
    }

    /** 本轮按某份手机技能执行。 */
    fun noteSkillUsed(runId: String, skillId: String) {
        val updated = tasks.computeIfPresent(runId) { _, current -> current.copy(usedSkillId = skillId) }
        if (updated != null && mutableActive.value?.runId == runId) mutableActive.value = updated
    }

    /** 等待用户时不计入闲置。 */
    fun touch(runId: String) {
        val updated = tasks.computeIfPresent(runId) { _, current ->
            current.copy(lastActionElapsedMs = SystemClock.elapsedRealtime())
        }
        if (updated != null && mutableActive.value?.runId == runId) mutableActive.value = updated
    }

    fun setPaused(paused: Boolean) {
        mutablePaused.value = paused
    }

    /** 由生命周期规则或用户在手机操控页、通知上点停止；只结束这一轮。 */
    fun stop(runId: String, reason: PhoneTaskEnd) {
        endReasons.putIfAbsent(runId, reason)
        ApprovalCenter.cancelRun(runId)
        val target = host
        if (target != null) {
            mainHandler.post { target.stop(runId) }
        } else {
            controllers[runId]?.cancel()
        }
    }

    /** 关闭手机操控总开关时，撤掉所有手机任务的等待与执行。 */
    fun stopAll(reason: PhoneTaskEnd) {
        tasks.values.filter { it.ended == null }.forEach {
            controllers[it.runId]?.cancel()
            stop(it.runId, reason)
        }
    }

    /** 本轮结束：记录结束原因并清理计时与熄屏监听。返回最终状态。 */
    fun finish(runId: String, ok: Boolean, cancelled: Boolean): PhoneTaskState? {
        controllers.remove(runId)
        val task = tasks.remove(runId) ?: return null
        val end = endReasons.remove(runId) ?: when {
            cancelled -> PhoneTaskEnd.USER_STOPPED
            ok -> PhoneTaskEnd.FINISHED
            else -> PhoneTaskEnd.FAILED
        }
        val ended = task.copy(ended = end)
        if (mutableActive.value?.runId == runId) mutableActive.value = ended
        lastEnded[runId] = end
        if (tasks.isEmpty()) {
            mutablePaused.value = false
            mainHandler.post {
                mainHandler.removeCallbacks(watchdog)
                unregisterScreenReceiver()
            }
        }
        return ended
    }

    /** 生命周期规则给出的结束原因（还没结束时也可读）。 */
    fun pendingEnd(runId: String): PhoneTaskEnd? = endReasons[runId] ?: lastEnded[runId]

    private val lastEnded = ConcurrentHashMap<String, PhoneTaskEnd>()

    /** 手机操控页上“正在操作手机”卡消失后清掉已结束的状态。 */
    fun clearEnded() {
        if (mutableActive.value?.ended != null) mutableActive.value = null
    }

    private fun registerScreenReceiver(context: Context) {
        if (screenReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != Intent.ACTION_SCREEN_OFF) return
                // 后台虚拟屏上的任务不占用户屏幕，熄屏不影响。
                if (VirtualDisplayController.snapshots.value.active) return
                tasks.values.filter { it.ended == null }.forEach { stop(it.runId, PhoneTaskEnd.SCREEN_OFF) }
            }
        }
        runCatching {
            context.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
            screenReceiver = receiver
        }
    }

    private fun unregisterScreenReceiver() {
        val receiver = screenReceiver ?: return
        screenReceiver = null
        runCatching { appContext?.unregisterReceiver(receiver) }
    }
}

/** 应用名称与图标的轻量缓存。 */
internal object PhoneApps {
    private val labels = ConcurrentHashMap<String, String>()

    fun label(context: Context, packageName: String): String = labels.getOrPut(packageName) {
        runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))).toString()
        }.getOrDefault(packageName)
    }

    fun icon(context: Context, packageName: String): Drawable? = runCatching {
        context.packageManager.getApplicationIcon(packageName)
    }.getOrNull()

    /**
     * 铺满正方形的应用图标位图，外形交给显示处统一裁圆角。
     * 自适应图标直接叠背景层与前景层，不套系统图标形状；其余图标（含主题图标）裁掉四周的透明留白再铺满。
     * 不这样做时，系统形状或留白会让显示处的圆角落在透明区域里，看起来仍是方的。
     */
    fun iconBitmap(context: Context, packageName: String, sizePx: Int): Bitmap? {
        val drawable = icon(context, packageName) ?: return null
        return runCatching { fullBleedIcon(drawable.mutate(), sizePx.coerceAtLeast(1)) }.getOrNull()
    }

    private fun fullBleedIcon(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is AdaptiveIconDrawable) {
            val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            // 图层是 108 单位见方，图标形状只露出中间 72 单位：每边向外扩 1/4，让中间部分正好铺满。
            val bleed = sizePx / 4
            listOfNotNull(drawable.background, drawable.foreground).forEach { layer ->
                layer.setBounds(-bleed, -bleed, sizePx + bleed, sizePx + bleed)
                layer.draw(canvas)
            }
            return output
        }
        // 先按两倍尺寸画，裁掉留白后缩小，边缘不发虚。
        val raw = drawable.toBitmap(sizePx * 2, sizePx * 2, Bitmap.Config.ARGB_8888)
        val bounds = opaqueBounds(raw) ?: return Bitmap.createScaledBitmap(raw, sizePx, sizePx, true)
        val side = maxOf(bounds.width(), bounds.height())
        val left = (bounds.centerX() - side / 2).coerceIn(0, raw.width - side)
        val top = (bounds.centerY() - side / 2).coerceIn(0, raw.height - side)
        val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        Canvas(output).drawBitmap(
            raw,
            Rect(left, top, left + side, top + side),
            Rect(0, 0, sizePx, sizePx),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG),
        )
        return output
    }

    /** 不透明像素的外接矩形；整张透明时返回 null。 */
    private fun opaqueBounds(bitmap: Bitmap): Rect? {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if ((pixels[row + x] ushr 24) > ICON_ALPHA_THRESHOLD) {
                    if (x < left) left = x
                    if (x > right) right = x
                    if (y < top) top = y
                    if (y > bottom) bottom = y
                }
            }
        }
        return if (right < left || bottom < top) null else Rect(left, top, right + 1, bottom + 1)
    }

    /** 低于这个透明度的像素算留白（阴影、抗锯齿边缘不算图标本体）。 */
    private const val ICON_ALPHA_THRESHOLD = 24

    fun isInstalled(context: Context, packageName: String): Boolean = runCatching {
        context.packageManager.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
        true
    }.getOrDefault(false)
}
