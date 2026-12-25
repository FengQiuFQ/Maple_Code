package io.github.mangi.eta.ui.components.plugin

import androidx.compose.runtime.staticCompositionLocalOf
import org.json.JSONObject

/** Return true only after handing the page to an existing app navigation action. */
internal val LocalPluginNavigate = staticCompositionLocalOf<(String, JSONObject) -> Boolean> {
    { _, _ -> false }
}

/** An empty session id can still belong to the current, unsaved chat composer. */
internal val LocalPluginComposerAvailable = staticCompositionLocalOf { false }

/** Reads live selection before a queued composer edit can outlast a pending UI recomposition. */
internal val LocalPluginActiveComposerSession = staticCompositionLocalOf<() -> String?> {
    { null }
}

/** Native inline views keep editing while the host serializes their change callbacks. */
internal val LocalPluginActionBusy = staticCompositionLocalOf { false }

/** Runs through the current composer's existing slash-command handler. */
internal val LocalPluginCommand = staticCompositionLocalOf<(String, String) -> Boolean> {
    { _, _ -> false }
}
