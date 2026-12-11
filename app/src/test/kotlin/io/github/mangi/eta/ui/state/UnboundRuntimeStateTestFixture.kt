package io.github.mangi.eta.ui.state

import android.app.Application
import android.content.Context
import android.content.ServiceConnection
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeConnection
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers

/** These state tests have no runtime service; Robolectric must also clear an earlier binding. */
internal fun configureUnboundRuntimeForStateTest(context: Context) {
    shadowOf(context.applicationContext as Application)
        .declareActionUnbindable(AgentRuntimeWire.ACTION_BIND)
    val connection = ReflectionHelpers.getField<ServiceConnection>(AgentRuntimeConnection, "serviceConnection")
    val component = requireNotNull(AgentRuntimeWire.serviceIntent().component)
    connection.onBindingDied(component)
    // A connected callback may already be queued by the previous fixture's bindService call.
    ShadowLooper.idleMainLooper()
    connection.onBindingDied(component)
}
