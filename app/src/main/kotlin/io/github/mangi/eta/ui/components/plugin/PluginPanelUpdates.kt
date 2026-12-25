package io.github.mangi.eta.ui.components.plugin

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONObject

internal data class PluginPanelUpdate(val target: PluginTarget, val id: String, val patch: JSONObject?)

/** Invalidations for views already mounted on another native surface. */
internal object PluginPanelUpdates {
    private val mutableEvents = MutableSharedFlow<PluginPanelUpdate>(extraBufferCapacity = 32)
    val events = mutableEvents.asSharedFlow()

    fun publish(target: PluginTarget, id: String, patch: JSONObject? = null) {
        mutableEvents.tryEmit(PluginPanelUpdate(target, id, patch))
    }
}
