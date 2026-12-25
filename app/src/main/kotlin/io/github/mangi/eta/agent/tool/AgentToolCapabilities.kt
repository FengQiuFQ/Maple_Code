package io.github.mangi.eta.agent.tool

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.accessibility.AccessibilityProtectionClient
import io.github.mangi.eta.agent.device.AgentNotificationHistoryService
import io.github.mangi.eta.agent.device.RootAccessState
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.phone.PhoneControlSettingsStore
import io.github.mangi.eta.agent.artseek.ArtseekRuntime
import io.github.mangi.eta.agent.artseek.ArtseekStatus
import io.github.mangi.eta.agent.phone.MapleDiveSettingsStore
import java.util.Locale
import org.json.JSONArray
import io.github.mangi.eta.agent.tool.device.SystemStateControls
import io.github.mangi.eta.agent.tool.personal.AgentPersonalContextTools

/** 每轮冻结的运行条件，不触发授权请求；真实 Android 运行必须通过 [capture] 读取用户开关。 */
internal data class AgentToolCapabilities(
    val rootAvailable: Boolean,
    val rootState: RootAccessState? = null,
    val lsposedAvailable: Boolean = false,
    val accessibilityAvailable: Boolean = true,
    val accessibilityRecoveryAvailable: Boolean = false,
    val notificationsAllowed: Boolean = true,
    val usageAllowed: Boolean = true,
    val locationAllowed: Boolean = true,
    val colorOs: Boolean = true,
    val calendarReadable: Boolean = true,
    val calendarWritable: Boolean = true,
    val flashlightAvailable: Boolean = true,
    val hotspotAvailable: Boolean = true,
    val nfcAvailable: Boolean = true,
    val nightLightAvailable: Boolean = true,
    val phoneControlEnabled: Boolean = true,
    val mapleDive: Boolean = false,
    /** null 表示关闭；只在 Dive 中按轮读取自检状态，不把错误原文写入提示词。 */
    val artseek: ArtseekStatus? = null,
    val runtimeInspectionEnabled: Boolean = false,
) {
    fun unavailableCode(name: String): String? {
        if (mapleDive && name in DIVE_CLIPBOARD_TOOLS) return "DIRECT_INPUT_REQUIRED"
        if (name == "runtime_inspect" && !runtimeInspectionEnabled) return "RUNTIME_INSPECTION_OFF"
        if (AgentToolRequirements.requiresGuiControl(name) || name == "android_shell") {
            if (mapleDive && !accessibilityAvailable) return "ACCESSIBILITY_UNAVAILABLE"
            if (!mapleDive && !phoneControlEnabled) return "PHONE_CONTROL_OFF"
        }
        if (name in setOf("get_flashlight", "set_flashlight") && !flashlightAvailable) return "DEVICE_UNSUPPORTED"
        if (name in setOf("get_hotspot", "set_hotspot") && !hotspotAvailable) return "DEVICE_UNSUPPORTED"
        val requirement = AgentToolRequirements.find(name) ?: return "UNKNOWN_TOOL"
        if (requirement.rootRequirement == RootRequirement.REQUIRED && !rootAvailable) return "ROOT_REQUIRED"
        if (requirement.lsposedRequirement == LsposedRequirement.REQUIRED && !lsposedAvailable) return "LSPOSED_REQUIRED"
        if (requirement.colorOs && !colorOs) return "DEVICE_UNSUPPORTED"
        if (AgentToolRequirements.requiresAccessibility(name, rootAvailable) &&
            !accessibilityAvailable && !accessibilityRecoveryAvailable
        ) {
            return "ACCESSIBILITY_UNAVAILABLE"
        }
        return when (requirement.systemAccess) {
            ToolSystemAccess.CALENDAR_READ -> if (rootAvailable || calendarReadable) null else "CALENDAR_PERMISSION_REQUIRED"
            ToolSystemAccess.CALENDAR_WRITE -> if (rootAvailable || calendarWritable) null else "CALENDAR_PERMISSION_REQUIRED"
            ToolSystemAccess.NONE -> null
            ToolSystemAccess.NOTIFICATIONS -> if (notificationsAllowed ||
                (rootAvailable && (name == "recent_notifications" ||
                    (name == "search_personal_orders" && colorOs)))
            ) null else "NOTIFICATION_ACCESS_REQUIRED"
            ToolSystemAccess.USAGE -> if (usageAllowed) null else "APP_USAGE_ACCESS_REQUIRED"
            ToolSystemAccess.LOCATION -> if (locationAllowed) null else "LOCATION_PERMISSION_REQUIRED"
        }
    }

    fun project(tools: JSONArray): JSONArray {
        val rootProjected = AgentToolRequirements.project(tools, rootAvailable, mapleDive)
        return JSONArray().also { visible ->
            for (index in 0 until rootProjected.length()) {
                val tool = rootProjected.getJSONObject(index)
                val name = tool.getJSONObject("function").getString("name")
                if (unavailableCode(name) == null) {
                    if (name in setOf("get_device_state", "set_device_state") && (!nfcAvailable || !nightLightAvailable)) {
                        val target = tool.getJSONObject("function").getJSONObject("parameters").getJSONObject("properties").getJSONObject("target")
                        target.put("enum", JSONArray(SystemStateControls.targets.filterNot { it == "nfc" && !nfcAvailable || it == "night_light" && !nightLightAvailable }))
                    }
                    visible.put(tool)
                }
            }
        }
    }

    companion object {
        val DIVE_CLIPBOARD_TOOLS = setOf("paste_text", "set_clipboard")

        fun isColorOsDevice(): Boolean = Build.MANUFACTURER.lowercase(Locale.ROOT) in
            setOf("oppo", "oneplus", "realme")

        fun capture(context: Context, mapleDive: Boolean = false): AgentToolCapabilities {
            val root = RootAccess.state.value
            return AgentToolCapabilities(
                rootAvailable = root.isGranted,
                rootState = root,
                lsposedAvailable = EtaApp.serviceInstance != null,
                accessibilityAvailable = AgentAccessibilityService.isAvailable(),
                accessibilityRecoveryAvailable = EtaApp.serviceInstance != null &&
                    AccessibilityProtectionClient.isEnabled(context),
                notificationsAllowed = AgentNotificationHistoryService.isEnabled(context),
                usageAllowed = AgentPersonalContextTools.hasUsageAccess(context),
                locationAllowed = context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED &&
                    (context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED),
                colorOs = isColorOsDevice(),
                calendarReadable = io.github.mangi.eta.agent.device.CalendarPermissions.granted(context, false),
                calendarWritable = io.github.mangi.eta.agent.device.CalendarPermissions.granted(context, true),
                flashlightAvailable = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH),
                hotspotAvailable = Build.VERSION.SDK_INT >= 36,
                nfcAvailable = context.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC),
                nightLightAvailable = context.resources.getIdentifier("config_nightDisplayAvailable", "bool", "android").let { it != 0 && context.resources.getBoolean(it) },
                phoneControlEnabled = mapleDive || PhoneControlSettingsStore.current(context).enabled,
                mapleDive = mapleDive,
                artseek = if (mapleDive && MapleDiveSettingsStore.current(context).artseekEnabled) {
                    ArtseekRuntime.prepare(context)
                    ArtseekRuntime.status.value
                } else null,
                runtimeInspectionEnabled = PhoneControlSettingsStore.current(context).runtimeInspectionEnabled,
            )
        }
    }
}
