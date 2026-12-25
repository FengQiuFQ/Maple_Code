package io.github.mangi.eta.data.theme

import org.json.JSONObject

/** Native built-in identifiers mapped to Maple's existing palette and component roles. */
internal fun pluginThemePreset(id: String): JSONObject? = when (id) {
    "paper" -> preset("#9C4936", "#E8AD94", "paper", "grain", "ghost", "dots")
        .apply { getJSONObject("bubble").put("sendButtonStyle", "ink").put("sendButtonShape", "squircle").put("codeBlockStyle", "outlined") }
    "bamboo-celadon" -> preset("#286C57", "#85CDB5", "glass", "waves", "glass", "fade").apply {
        getJSONObject("surface").put("glowLayout", "center").put("backdropGradient", "radial")
        getJSONObject("bubble").put("bubbleCorners", "leaf").put("userStyle", "outlined").put("assistantStyle", "leftRule")
    }
    "terminal-noir" -> preset("#087A72", "#49D7C5", "outlined", "grid", "outlined", "dashed").apply {
        getJSONObject("bubble").put("userStyle", "outlined").put("assistantStyle", "leftRule")
            .put("cornerStyle", "bevel").put("corners", 10).put("sendButtonShape", "square")
            .put("composerStyle", "outlined").put("codeBlockStyle", "outlined")
    }
    "sakura-card" -> preset("#B55179", "#F1ABC8", "glass", "dots", "glass", "fade").apply {
        getJSONObject("surface").put("backdropGradient", "diagonal")
        getJSONObject("bubble").put("bubbleCorners", "tail").put("assistantStyle", "card").put("codeBlockStyle", "card")
    }
    "amber-cafe" -> preset("#9B611F", "#E5B777", "elevated", "grain", "minimal", "hairline").apply {
        getJSONObject("surface").put("glowLayout", "top").put("backdropGradient", "diagonal")
        getJSONObject("bubble").put("assistantStyle", "quote").put("sendButtonStyle", "tonal").put("sendButtonShape", "squircle")
    }
    else -> null
}

private fun preset(
    seed: String,
    seedDark: String,
    surface: String,
    pattern: String,
    header: String,
    divider: String,
): JSONObject = JSONObject()
    .put("seed", seed)
    .put("seedDark", seedDark)
    .put("surface", JSONObject().put("preset", surface).put("pattern", pattern))
    .put("bubble", JSONObject()
        .put("userStyle", "soft")
        .put("assistantStyle", "plain")
        .put("headerStyle", header)
        .put("turnDivider", divider)
        .put("composerStyle", if (surface == "glass") "floatingGlass" else "solidPaper")
        .put("sendButtonStyle", "primary")
        .put("codeBlockStyle", "well"))
