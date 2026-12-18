package io.github.mangi.eta.data.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.IntentCompat
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** 安装会话上报的状态。 */
internal sealed interface AppInstallEvent {
    /** 系统要求用户确认；[confirmation] 是系统给出的确认页，应用在前台时直接打开。 */
    data class NeedsConfirmation(val confirmation: Intent) : AppInstallEvent

    data object Succeeded : AppInstallEvent

    /** [reason] 是系统给出的原因原文；系统没给时为状态码。 */
    data class Failed(val reason: String, val aborted: Boolean) : AppInstallEvent
}

/**
 * 通过 PackageInstaller 会话安装下载好的安装包。
 *
 * 不经过 FileProvider 与外部安装器：安装包写进系统会话后提交，系统用广播回报结果，
 * 需要确认时系统给出确认页。签名不一致、版本更低等都由系统拒绝并给出原因。
 */
internal object AppUpdateInstaller {

    /** 系统设置里“安装未知应用”是否已允许本应用。 */
    fun canRequestInstalls(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    /** 打开本应用的“安装未知应用”开关页。 */
    fun unknownSourcesSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * 写入并提交安装会话，返回会话的状态流：可能先是 [AppInstallEvent.NeedsConfirmation]，
     * 最后是成功或失败。成功后系统会结束旧进程，成功事件不一定来得及送达。
     * 写入会话失败时流以 [IOException] 结束，消息可直接展示。
     */
    fun install(context: Context, apk: File): Flow<AppInstallEvent> = callbackFlow {
        val appContext = context.applicationContext
        val installer = appContext.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(appContext.packageName)
            setSize(apk.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            // 本应用是自己的安装来源时系统可以免确认更新；不满足条件时系统照常弹确认。
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = try {
            installer.createSession(params)
        } catch (failure: IOException) {
            throw IOException(sessionFailure(failure), failure)
        } catch (failure: SecurityException) {
            throw IOException(sessionFailure(failure), failure)
        }
        val action = "${appContext.packageName}$ACTION_SUFFIX.$sessionId"
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context, intent: Intent) {
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)?.trim()?.takeIf { it.isNotEmpty() }
                when (status) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        val confirmation = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                        if (confirmation != null) {
                            trySend(AppInstallEvent.NeedsConfirmation(confirmation))
                        } else {
                            trySend(AppInstallEvent.Failed(message ?: statusLabel(status), aborted = false))
                            close()
                        }
                    }
                    PackageInstaller.STATUS_SUCCESS -> {
                        trySend(AppInstallEvent.Succeeded)
                        close()
                    }
                    else -> {
                        trySend(
                            AppInstallEvent.Failed(
                                reason = message ?: statusLabel(status),
                                aborted = status == PackageInstaller.STATUS_FAILURE_ABORTED,
                            ),
                        )
                        close()
                    }
                }
            }
        }
        appContext.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite(PACKAGE_ENTRY, 0, apk.length()).use { output ->
                    apk.inputStream().use { input -> input.copyTo(output) }
                    session.fsync(output)
                }
                // 回报广播只发回本应用：显式指定包名，可变是因为系统要往里填状态。
                val callback = PendingIntent.getBroadcast(
                    appContext,
                    sessionId,
                    Intent(action).setPackage(appContext.packageName),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(callback.intentSender)
            }
        } catch (failure: Exception) {
            runCatching { installer.abandonSession(sessionId) }
            runCatching { appContext.unregisterReceiver(receiver) }
            if (failure is CancellationException) throw failure
            throw IOException(sessionFailure(failure), failure)
        }
        awaitClose { runCatching { appContext.unregisterReceiver(receiver) } }
    }

    private fun sessionFailure(failure: Throwable): String = AppStrings.get(
        R.string.maple_update_err_session,
        "无法写入安装会话：%1\$s",
        failure.message?.takeIf { it.isNotBlank() } ?: failure.javaClass.simpleName,
    )

    private fun statusLabel(status: Int): String =
        AppStrings.get(R.string.maple_update_err_install_status, "系统未完成安装（状态 %1\$d）", status)

    private const val ACTION_SUFFIX = ".UPDATE_INSTALL_STATUS"
    private const val PACKAGE_ENTRY = "base.apk"
}
