package io.github.mangi.eta.agent.phone

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 悬浮条停靠位置：顶部左、中、右三档，纵向位置按屏幕高度比例记住。 */
internal enum class OverlayDock(val wire: String) {
    LEFT("left"), CENTER("center"), RIGHT("right");

    companion object {
        fun fromWire(value: String?): OverlayDock = entries.firstOrNull { it.wire == value } ?: CENTER
    }
}

/** 手机操控页的全部设置。 */
internal data class PhoneControlSettings(
    /** 手机操控总开关；关闭时不发布或执行读屏、界面操作及 Android Shell。 */
    val enabled: Boolean = false,
    val consentAccepted: Boolean = false,
    /** 小球闲置时的不透明度，30%–100%。 */
    val idleOpacity: Float = 0.7f,
    val edgeGlow: Boolean = true,
    val autoCollapse: Boolean = false,
    /** 系统支持实时活动（Live Update）时把进度放进系统胶囊，不显示悬浮条。 */
    val useLiveUpdate: Boolean = true,
    val returnWhenDone: Boolean = true,
    val dock: OverlayDock = OverlayDock.CENTER,
    /** 悬浮条顶部距屏幕顶端的比例；0 表示紧贴状态栏。 */
    val dockY: Float = 0f,
    /** 收成小球后贴在哪一侧。 */
    val ballOnLeft: Boolean = false,
    val androidShellEnabled: Boolean = false,
    val learningEnabled: Boolean = true,
    val autoRestoreAccessibility: Boolean = false,
    val runtimeInspectionEnabled: Boolean = false,
    val screenMode: PhoneScreenMode = PhoneScreenMode.AUTO,
)

internal object PhoneControlSettingsStore {
    private const val FILE = "maple_phone_control"

    @Volatile
    private var preferences: SharedPreferences? = null
    private val state = MutableStateFlow(PhoneControlSettings())
    val settings: StateFlow<PhoneControlSettings> = state.asStateFlow()

    fun init(context: Context) {
        if (preferences != null) return
        synchronized(this) {
            if (preferences != null) return
            val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            state.value = PhoneControlSettings(
                enabled = prefs.getBoolean("enabled", false),
                consentAccepted = prefs.getBoolean("consent", false),
                idleOpacity = prefs.getFloat("idle_opacity", 0.7f).coerceIn(MIN_IDLE_OPACITY, 1f),
                edgeGlow = prefs.getBoolean("edge_glow", true),
                autoCollapse = prefs.getBoolean("auto_collapse", false),
                useLiveUpdate = prefs.getBoolean("live_update", true),
                returnWhenDone = prefs.getBoolean("return_when_done", true),
                dock = OverlayDock.fromWire(prefs.getString("dock", null)),
                dockY = prefs.getFloat("dock_y", 0f).coerceIn(0f, 0.9f),
                ballOnLeft = prefs.getBoolean("ball_left", false),
                androidShellEnabled = prefs.getBoolean("android_shell", false),
                learningEnabled = prefs.getBoolean("learning", true),
                autoRestoreAccessibility = prefs.getBoolean("auto_restore_a11y", false),
                runtimeInspectionEnabled = prefs.getBoolean("runtime_inspection", false),
                screenMode = PhoneScreenMode.parse(prefs.getString("screen_mode", null)),
            )
            preferences = prefs
        }
    }

    fun current(context: Context): PhoneControlSettings {
        init(context)
        return state.value
    }

    /** 当前进程里已加载的设置；没有初始化过时返回默认值（总开关关闭）。 */
    fun snapshot(): PhoneControlSettings = state.value

    fun update(context: Context, transform: (PhoneControlSettings) -> PhoneControlSettings) {
        init(context)
        val prefs = preferences ?: return
        synchronized(this) {
            val previous = state.value
            val next = transform(previous).let { it.copy(idleOpacity = it.idleOpacity.coerceIn(MIN_IDLE_OPACITY, 1f)) }
            prefs.edit()
                .putBoolean("enabled", next.enabled)
                .putBoolean("consent", next.consentAccepted)
                .putFloat("idle_opacity", next.idleOpacity)
                .putBoolean("edge_glow", next.edgeGlow)
                .putBoolean("auto_collapse", next.autoCollapse)
                .putBoolean("live_update", next.useLiveUpdate)
                .putBoolean("return_when_done", next.returnWhenDone)
                .putString("dock", next.dock.wire)
                .putFloat("dock_y", next.dockY.coerceIn(0f, 0.9f))
                .putBoolean("ball_left", next.ballOnLeft)
                .putBoolean("android_shell", next.androidShellEnabled)
                .putBoolean("learning", next.learningEnabled)
                .putBoolean("auto_restore_a11y", next.autoRestoreAccessibility)
                .putBoolean("runtime_inspection", next.runtimeInspectionEnabled)
                .putString("screen_mode", next.screenMode.wire)
                .apply()
            state.value = next
            if (previous.enabled && !next.enabled) {
                PhoneTaskMonitor.stopPhoneControlTasks(PhoneTaskEnd.USER_STOPPED)
                io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayController.release(context)
            }
        }
    }

    const val MIN_IDLE_OPACITY = 0.3f
}
