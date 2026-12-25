package io.github.mangi.eta.ui.components.plugin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf

/** Holds only the mounted composer's existing action callback. */
internal class PluginChatCommandDispatcher {
    var handler: ((String, String) -> Boolean)? = null
    fun dispatch(name: String, args: String): Boolean = handler?.invoke(name, args) == true
}

internal val LocalPluginChatCommands = staticCompositionLocalOf<PluginChatCommandDispatcher?> { null }

@Composable
internal fun BindPluginChatCommands(handler: (String, String) -> Boolean) {
    val dispatcher = LocalPluginChatCommands.current ?: return
    SideEffect { dispatcher.handler = handler }
    DisposableEffect(dispatcher) { onDispose { dispatcher.handler = null } }
}
