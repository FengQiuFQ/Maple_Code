package io.github.mangi.eta.agent.plugin

/** The existing composer channel also carries fills that preserve any current draft. */
internal data class PluginComposerInsertion(
    val sessionId: String,
    val text: String,
    val requireEmptyDraft: Boolean = false,
) {
    fun canApply(composerSessionId: String, activeSessionId: String?, draft: CharSequence, editing: Boolean): Boolean =
        sessionId == composerSessionId && (!requireEmptyDraft ||
            sessionId.isNotBlank() && sessionId == activeSessionId && !editing && draft.isEmpty())
}
