package io.github.mangi.eta.ui.state

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.libxposed.service.XposedService
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.device.RootAccessState
import io.github.mangi.eta.agent.device.RootAccessStatus
import io.github.mangi.eta.agent.phone.PhoneControlSettingsStore
import io.github.mangi.eta.agent.tool.AgentToolCapabilities
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Volatile
private var cachedToolCapabilities: AgentToolCapabilities? = null

internal data class DeviceCapabilitiesUi(
    val root: RootAccessState,
    // 服务回调只反映 Binder 连接，不能用于判断管理器中的模块开关或 Hook 生效状态。
    val xposedConnected: Boolean,
    val tools: AgentToolCapabilities,
    val toolsReady: Boolean = true,
) {
    val accessibilityAvailable: Boolean get() = tools.accessibilityAvailable
}

@Composable
internal fun rememberDeviceCapabilities(): DeviceCapabilitiesUi {
    val context = LocalContext.current.applicationContext
    val root by RootAccess.state.collectAsStateWithLifecycle()
    val phoneControlEnabled by remember {
        PhoneControlSettingsStore.settings.map { it.enabled }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = PhoneControlSettingsStore.snapshot().enabled)
    var xposedConnected by remember { mutableStateOf(EtaApp.serviceInstance != null) }
    var tools by remember {
        mutableStateOf(
            cachedToolCapabilities ?: AgentToolCapabilities(
                rootAvailable = root.isGranted,
                rootState = root,
                lsposedAvailable = EtaApp.serviceInstance != null,
                accessibilityAvailable = AgentAccessibilityService.isAvailable(),
                colorOs = AgentToolCapabilities.isColorOsDevice(),
            ),
        )
    }
    val scope = rememberCoroutineScope()
    var toolsReady by remember { mutableStateOf(cachedToolCapabilities != null) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, context) {
        var refreshJob: Job? = null
        fun refresh() {
            refreshJob?.cancel()
            refreshJob = scope.launch {
                val current = withContext(Dispatchers.IO) { AgentToolCapabilities.capture(context) }
                cachedToolCapabilities = current
                tools = current
                toolsReady = true
            }
        }
        val listener = object : EtaApp.ServiceStateListener {
            override fun onServiceStateChanged(service: XposedService?) {
                xposedConnected = service != null
                refresh()
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                RootAccess.refresh(context)
                refresh()
            }
        }
        EtaApp.addServiceStateListener(listener, notifyImmediately = true)
        owner.lifecycle.addObserver(observer)
        onDispose {
            refreshJob?.cancel()
            EtaApp.removeServiceStateListener(listener)
            owner.lifecycle.removeObserver(observer)
        }
    }
    return DeviceCapabilitiesUi(
        root,
        xposedConnected,
        tools.copy(
            rootAvailable = root.isGranted,
            rootState = root,
            lsposedAvailable = xposedConnected,
            phoneControlEnabled = phoneControlEnabled,
        ),
        toolsReady,
    )
}

internal fun RootAccessState.description(context: Context): String = context.getString(
    when {
        isChecking -> R.string.capability_root_checking
        status == RootAccessStatus.GRANTED -> R.string.capability_root_granted
        status == RootAccessStatus.UNAVAILABLE -> R.string.capability_root_unavailable
        status == RootAccessStatus.TIMED_OUT -> R.string.capability_root_timeout
        else -> R.string.capability_root_not_granted
    },
)
