package io.github.mangi.eta.agent.phone

/** AUTO preserves existing routing; an explicit screen choice never silently changes canvases. */
internal enum class PhoneScreenMode(val wire: String) {
    AUTO("auto"), MAIN("main"), VIRTUAL("virtual");

    companion object {
        fun parse(wire: String?): PhoneScreenMode = entries.firstOrNull { it.wire == wire } ?: AUTO

        fun fromPrompt(prompt: String): PhoneScreenMode? {
            val block = Regex("<phone_control>\\s*([\\s\\S]*?)</phone_control>").findAll(prompt).lastOrNull()
                ?.groupValues?.get(1) ?: return null
            return parse(Regex("(?m)^screen: (auto|main|virtual)\\s*$").find(block)?.groupValues?.get(1))
        }
    }
}
