package io.github.mangi.eta.agent.accessibility

import io.github.mangi.eta.BuildConfig
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.IntentCompat

/**
 * Maple_Code App 与 system_server 无障碍保护后端之间的最小协议。
 *
 * 控制广播由 signature 权限、协议版本和发送者 UID 共同校验；健康检查 Provider
 * 只接受 system UID。协议不授予 App 写 Secure Settings 的能力。
 */
internal object AccessibilityProtectionProtocol {
    const val VERSION = 1

    // 协议标识全部挂在 applicationId 下：与同机其他基于同一基底的应用互不串扰。
    const val ACTION_SET =
        "${BuildConfig.APPLICATION_ID}.action.SET_ACCESSIBILITY_PROTECTION"
    const val ACTION_RECOVER =
        "${BuildConfig.APPLICATION_ID}.action.RECOVER_ACCESSIBILITY_SERVICE"
    const val PERMISSION =
        "${BuildConfig.APPLICATION_ID}.permission.CONTROL_ACCESSIBILITY_PROTECTION"
    const val RECEIVER_PACKAGE = "android"

    const val EXTRA_PROTOCOL_VERSION = "protocol_version"
    const val EXTRA_ENABLED = "enabled"
    const val EXTRA_CALLER_IDENTITY = "caller_identity"

    /** API 33 has no broadcast sender UID; an immutable system-issued token proves its creator. */
    fun callerIdentity(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent("${BuildConfig.APPLICATION_ID}.action.ACCESSIBILITY_CONTROL_IDENTITY")
            .setPackage(context.packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun legacyCallerUid(intent: Intent): Int = IntentCompat
        .getParcelableExtra(intent, EXTRA_CALLER_IDENTITY, PendingIntent::class.java)
        ?.takeIf { it.isImmutable && it.creatorPackage == BuildConfig.APPLICATION_ID }
        ?.creatorUid ?: -1

    const val RESULT_UNAVAILABLE = 0
    const val RESULT_APPLIED = 1
    const val RESULT_REJECTED = 2

    const val SETTING_NAME = "maple_code_accessibility_protection_enabled"
    const val DEFAULT_ENABLED = false

    const val HEALTH_AUTHORITY = "${BuildConfig.APPLICATION_ID}.accessibility.health"
    const val HEALTH_METHOD = "accessibility_health"
    const val VIRTUAL_DISPLAY_SURFACE_METHOD = "virtual_display_surface"
    const val EXTRA_SURFACE_TOKEN = "surface_token"
    const val EXTRA_SURFACE = "surface"
    const val HEALTH_STATUS = "status"
    const val HEALTH_STATUS_CONNECTED = "connected"
    const val HEALTH_STATUS_DISCONNECTED = "disconnected"
    const val HEALTH_STATUS_REJECTED = "rejected"

    val HEALTH_URI: Uri = Uri.parse("content://$HEALTH_AUTHORITY")

    fun request(): Bundle = Bundle().apply {
        putInt(EXTRA_PROTOCOL_VERSION, VERSION)
    }

    fun hasSupportedVersion(bundle: Bundle?): Boolean =
        bundle?.getInt(EXTRA_PROTOCOL_VERSION, -1) == VERSION

    fun healthResult(status: String): Bundle = Bundle().apply {
        putInt(EXTRA_PROTOCOL_VERSION, VERSION)
        putString(HEALTH_STATUS, status)
    }
}
