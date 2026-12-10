package io.github.mangi.eta.ui.screens.onboarding

import android.content.Context
import io.github.mangi.eta.data.account.MapleAccountRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 首次使用引导的持久标记。引导只自动打开一次：第一次启动时判断，判断完就记下，
 * 之后只能从“关于”页手动重新打开。标记放在自己的 SharedPreferences，不进全局设置。
 */
internal object MapleOnboarding {
    private const val PREFERENCES_NAME = "maple_onboarding"
    private const val KEY_OFFERED = "offered"

    /**
     * 本次启动是否应自动打开引导：还没有自动打开过，且本机还没有可用的对话模型。
     * 已经能对话的安装（升级上来的老用户、已经配好服务商的用户）直接跳过，同样记下不再判断。
     */
    suspend fun shouldOfferAtLaunch(context: Context): Boolean {
        val preferences = withContext(Dispatchers.IO) {
            context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        }
        val offered = withContext(Dispatchers.IO) { preferences.getBoolean(KEY_OFFERED, false) }
        if (offered) return false
        val usable = MapleAccountRepository.hasUsableModelSelection()
        withContext(Dispatchers.IO) { preferences.edit().putBoolean(KEY_OFFERED, true).apply() }
        return !usable
    }
}
