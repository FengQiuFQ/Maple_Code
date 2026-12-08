package io.github.mangi.eta.ui.app

import android.app.Application
import android.content.ServiceConnection
import io.github.mangi.eta.agent.runtime.AgentRuntimeService
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeConnection
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers

/** Robolectric 不会自动为 bindService 创建 Manifest 中的服务。 */
internal class RuntimeServiceTestHost(application: Application) : AutoCloseable {
    private val controller = Robolectric.buildService(AgentRuntimeService::class.java).create()

    init {
        val intent = AgentRuntimeWire.serviceIntent()
        shadowOf(application).setComponentNameAndServiceForBindServiceForIntent(
            intent,
            requireNotNull(intent.component),
            requireNotNull(controller.get().onBind(intent)),
        )
    }

    override fun close() {
        // Robolectric 销毁服务时不会通知绑定方；按系统回调清除进程内共享连接。
        ReflectionHelpers.getField<ServiceConnection>(AgentRuntimeConnection, "serviceConnection")
            .onBindingDied(requireNotNull(AgentRuntimeWire.serviceIntent().component))
        controller.destroy()
    }
}
