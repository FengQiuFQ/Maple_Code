package io.github.mangi.eta.ui.screens.permissions

import android.Manifest
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.device.AgentNotificationHistoryService
import io.github.mangi.eta.agent.device.BoundedRootCommandExecutor
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.root.describeRootFailure
import io.github.mangi.eta.core.AndroidAgentLogger

/**
 * 权限与后台运行相关的系统状态与跳转。权限页、权限健康检查（PermissionHealthStore）与“后台运行”设置页共用这里，
 * 保证几处看到的状态和点下去打开的页面一致。
 */
internal object BackgroundRunAccess {

    /** 这些厂商的系统耗电管理页可以通过 Root 直接定位到本应用。 */
    private val OPLUS_MANUFACTURERS = setOf("oppo", "realme", "oneplus")

    /**
     * 各厂商系统里“自启动管理”页面的已知组件，按机型系列分组、按新旧版本排列。
     * 系统没有公开读取自启动状态的接口，这里只负责找到能打开的页面。
     */
    private val AUTO_START_COMPONENTS: List<Pair<Set<String>, List<ComponentName>>> = listOf(
        setOf("xiaomi", "redmi", "poco") to listOf(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        ),
        setOf("oppo", "realme", "oneplus") to listOf(
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
            ComponentName("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"),
        ),
        setOf("vivo", "iqoo") to listOf(
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
        ),
        setOf("huawei", "honor") to listOf(
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        ),
        setOf("samsung") to listOf(
            ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
            ComponentName("com.samsung.android.sm", "com.samsung.android.sm.battery.ui.BatteryActivity"),
            ComponentName("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
        ),
    )

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: false
    }

    /** 执行通知能否显示：运行时通知权限与应用级通知开关都要打开。 */
    fun areExecutionNotificationsAllowed(context: Context): Boolean {
        val permissionGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        val appEnabled = context.getSystemService(NotificationManager::class.java)
            ?.areNotificationsEnabled() ?: false
        return permissionGranted && appEnabled
    }

    /** 通知使用权：系统是否把本应用的通知监听服务列为已授权。 */
    fun isNotificationListenerEnabled(context: Context): Boolean =
        runCatching { AgentNotificationHistoryService.isEnabled(context) }.getOrDefault(false)

    /**
     * 无障碍服务是否启用：系统设置里已启用的服务列表含本应用，或服务已经连上（列表尚未同步时）。
     * 权限页、权限健康检查与“后台运行”页都只读这一处。
     */
    fun isAccessibilityServiceEnabled(context: Context): Boolean =
        isAccessibilityServiceListed(context) || AgentAccessibilityService.isAvailable()

    /** 无障碍的细分状态：区分“系统设置被限制”“已开启但服务没连上”，给出对应的修复入口。 */
    enum class AccessibilityState { CONNECTED, ENABLED_NOT_CONNECTED, RESTRICTED, OFF }

    fun accessibilityState(context: Context): AccessibilityState = when {
        AgentAccessibilityService.isAvailable() -> AccessibilityState.CONNECTED
        isAccessibilityServiceListed(context) -> AccessibilityState.ENABLED_NOT_CONNECTED
        isRestrictedSettingsBlocked(context) -> AccessibilityState.RESTRICTED
        else -> AccessibilityState.OFF
    }

    /** 系统设置里已启用的无障碍服务列表是否含本应用；按组件比较，兼容长短两种写法。 */
    fun isAccessibilityServiceListed(context: Context): Boolean {
        val expected = ComponentName(context, AgentAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        return enabled.split(':').any { entry ->
            val component = ComponentName.unflattenFromString(entry.trim()) ?: return@any false
            component.packageName.equals(expected.packageName, ignoreCase = true) &&
                component.className.equals(expected.className, ignoreCase = true)
        }
    }

    /**
     * Android 13 起，从安装包文件安装的应用默认不能打开无障碍等“受限设置”，系统开关是灰的；
     * 用户在应用信息右上角菜单里选“允许受限设置”后解除。读不到时按未受限处理。
     */
    fun isRestrictedSettingsBlocked(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
        return runCatching {
            appOps.unsafeCheckOpNoThrow(
                OPSTR_ACCESS_RESTRICTED_SETTINGS,
                context.applicationInfo.uid,
                context.packageName,
            ) == AppOpsManager.MODE_ERRORED
        }.getOrDefault(false)
    }

    /** “允许受限设置”所在的应用信息页。 */
    fun appDetailsSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private const val OPSTR_ACCESS_RESTRICTED_SETTINGS = "android:access_restricted_settings"

    /** 已授予 Root 且是支持的厂商时，才提供直达系统耗电管理页的入口。 */
    fun isVendorPowerControlAvailable(rootGranted: Boolean = RootAccess.isGranted): Boolean =
        rootGranted && Build.MANUFACTURER.lowercase() in OPLUS_MANUFACTURERS

    fun batteryOptimizationSettingsIntent(): Intent =
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

    fun notificationSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

    /** 与权限页“通知使用权”一项打开同一个系统页面。 */
    fun notificationListenerSettingsIntent(): Intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

    /** 与权限页“无障碍服务”一项打开同一个系统页面。 */
    fun accessibilitySettingsIntent(): Intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)

    fun appDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

    /** 当前机型上能打开的自启动管理页面（已导出、可解析），按优先顺序。阻塞查询，放在 IO 线程。 */
    fun autoStartIntents(context: Context): List<Intent> {
        val brand = setOf(Build.MANUFACTURER.lowercase(), Build.BRAND.lowercase())
        val candidates = AUTO_START_COMPONENTS
            .filter { (vendors, _) -> vendors.any { it in brand } }
            .flatMap { it.second }
            .map { component ->
                Intent().setComponent(component)
                    .putExtra("package_name", context.packageName)
                    .putExtra("packageName", context.packageName)
                    .putExtra("pkg_name", context.packageName)
            }
        val miuiAction = if (brand.any { it in setOf("xiaomi", "redmi", "poco") }) {
            listOf(Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT))
        } else {
            emptyList()
        }
        return (candidates + miuiAction).filter { intent -> isLaunchable(context, intent) }
    }

    private fun isLaunchable(context: Context, intent: Intent): Boolean = runCatching {
        val info = context.packageManager.resolveActivity(
            intent,
            PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
        ) ?: return@runCatching false
        val activity = info.activityInfo ?: return@runCatching false
        activity.exported || activity.packageName == context.packageName
    }.getOrDefault(false)

    /** 依次尝试打开的结果：打开了哪一类页面，或者全部失败时系统给出的原因。 */
    sealed interface OpenResult {
        data object Opened : OpenResult
        data object OpenedFallback : OpenResult
        data class Failed(val reason: String) : OpenResult
    }

    /**
     * 依次尝试 [primary]，都打不开时再尝试 [fallback]。返回实际结果，界面据此说明打开了什么或为什么打不开。
     */
    fun openFirst(context: Context, primary: List<Intent>, fallback: List<Intent> = emptyList()): OpenResult {
        var lastFailure: Throwable? = null
        for (intent in primary) {
            val failure = runCatching { context.startActivity(intent) }.exceptionOrNull() ?: return OpenResult.Opened
            lastFailure = failure
        }
        for (intent in fallback) {
            val failure = runCatching { context.startActivity(intent) }.exceptionOrNull() ?: return OpenResult.OpenedFallback
            lastFailure = failure
        }
        val reason = lastFailure?.message?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.maple_system_keep_alive_no_page)
        return OpenResult.Failed(reason)
    }

    /**
     * 通过 Root 打开厂商耗电管理里本应用的页面。阻塞执行，调用方放在 IO 线程。
     * 成功返回 null，失败返回命令给出的原因。
     */
    fun openVendorPowerControl(context: Context): String? {
        val title = context.getString(R.string.maple_brand_app_name)
        val command = "am start --user current -n " +
            "com.oplus.battery/com.oplus.powermanager.fuelgaue.PowerControlActivity " +
            "--es title $title --es pkgName ${context.packageName} --es drainType APP"
        val result = BoundedRootCommandExecutor(AndroidAgentLogger).use { it.execute(command) }
        if (result.ok) return null
        return describeRootFailure(context, result)
    }
}
