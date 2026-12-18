package io.github.mangi.eta.agent.virtualdisplay

import android.content.Context
import io.github.mangi.eta.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class VirtualDisplayStartup(val wire: String) {
    AUTO("auto"), ROOT("root"), SHIZUKU("shizuku"), WIRELESS("wireless"), FRAMEWORK("framework");

    companion object {
        fun parse(wire: String?): VirtualDisplayStartup = entries.firstOrNull { it.wire == wire } ?: AUTO
    }
}

internal data class VirtualDisplayBackendState(
    val starting: Boolean = false,
    val source: VirtualDisplayStartup? = null,
    val error: String? = null,
)

internal object VirtualDisplayStartupPolicy {
    fun candidates(selected: VirtualDisplayStartup, sdk: Int, root: Boolean, shizuku: Boolean, wireless: Boolean, framework: Boolean): List<VirtualDisplayStartup> {
        // API 33 needs the system focus hook. An app-UID creation also proves the hook is active.
        if (sdk == 33) return if (framework) listOf(VirtualDisplayStartup.FRAMEWORK) else emptyList()
        val ready = listOfNotNull(
            VirtualDisplayStartup.ROOT.takeIf { root },
            VirtualDisplayStartup.SHIZUKU.takeIf { shizuku },
            VirtualDisplayStartup.WIRELESS.takeIf { wireless },
            VirtualDisplayStartup.FRAMEWORK.takeIf { framework },
        )
        return if (selected == VirtualDisplayStartup.AUTO) ready else ready.filter { it == selected }
    }
}

internal object VirtualDisplayFailureText {
    fun launchResource(reason: String?): Int = when (reason) {
        "ACTION_OUTCOME_UNKNOWN", "DISPLAY_UNAVAILABLE" -> R.string.maple_virtual_action_unconfirmed
        "APP_IN_USE_ON_MAIN", "already_on_main" -> R.string.maple_virtual_target_busy
        "main_only_package" -> R.string.maple_virtual_system_action_main
        "virtual_disabled" -> R.string.maple_virtual_disabled
        "backend_unavailable" -> R.string.maple_virtual_connection_required
        else -> R.string.maple_virtual_launch_failed
    }
}

/** Only the startup preference is stored here; screen ownership remains in VirtualDisplayController. */
internal object VirtualDisplaySettingsStore {
    private val current = MutableStateFlow(VirtualDisplayStartup.AUTO)
    val startup = current.asStateFlow()
    @Volatile private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            current.value = VirtualDisplayStartup.parse(preferences(context).getString("startup", null))
            initialized = true
        }
    }

    fun select(context: Context, startup: VirtualDisplayStartup) {
        init(context)
        synchronized(this) {
            check(preferences(context).edit().putString("startup", startup.wire).commit())
            current.value = startup
        }
    }

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences("maple_virtual_display", Context.MODE_PRIVATE)
}
