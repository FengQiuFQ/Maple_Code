package io.github.mangi.eta.data.theme

import org.json.JSONObject

/** Zero-asset subset of the native themes protocol. Names are isolated from installed theme IDs. */
internal data class PluginThemeSpec(
    val id: String,
    val packageName: String,
    val localId: String,
    val seed: Int? = null,
    val seedDark: Int? = null,
    val light: Map<String, Int> = emptyMap(),
    val dark: Map<String, Int> = emptyMap(),
    val surface: Map<String, String> = emptyMap(),
    val bubble: Map<String, String> = emptyMap(),
    val corners: Float? = null,
    val patternOpacity: Float = 0.04f,
    val glowOpacity: Float = 0f,
    val tintHue: Float? = null,
    val tintChroma: Float? = null,
) {
    fun colors(darkMode: Boolean): Map<String, Int> = if (darkMode) dark else light
    fun keyColor(darkMode: Boolean): Int? = if (darkMode) seedDark ?: seed else seed
}

internal val pluginThemeColorKeys = setOf(
    "backdropTop", "backdropBottom", "glowPrimary", "glowSecondary", "surface", "onSurface",
    "onSurfaceVariant", "outline", "outlineVariant", "primary", "onPrimary", "primaryContainer",
    "onPrimaryContainer", "userBubble", "onUserBubble", "assistantBubble", "onAssistantBubble",
    "codeWellBg", "codeWellHeader", "codeWellFg", "codeWellBorder", "link", "heading", "rule",
    "userBubbleBorder", "assistantBorder", "composerFill", "composerBorder", "sendButton",
    "onSendButton", "inlineCodeBg", "inlineCodeFg", "patternInk", "cardFill", "chromeFill",
    "sheetFill", "hairline", "textTertiary", "success", "warning", "danger", "info",
    "syntaxKeyword", "syntaxString", "syntaxNumber", "syntaxComment", "syntaxFunction", "syntaxType",
)

private val alphaKeys = setOf("cardFill", "chromeFill", "sheetFill")
private val hex6 = Regex("^#[0-9a-fA-F]{6}$")
private val hex8 = Regex("^#[0-9a-fA-F]{8}$")
private val themeLocalId = Regex("^[a-z0-9][a-z0-9_-]{0,31}$")

internal fun pluginThemeId(packageName: String, localId: String): String = "plugin:$packageName:$localId"

internal fun pluginThemeOwner(id: String?): String? {
    if (id == null || !id.startsWith("plugin:")) return null
    val parts = id.removePrefix("plugin:").split(':')
    return parts.takeIf { it.size == 2 && it[0].isNotBlank() && themeLocalId.matches(it[1]) }?.first()
}

/** Checks the Android boundary too; a broken host result must not become arbitrary theme input. */
internal fun parsePluginThemeSpec(packageName: String, item: JSONObject): PluginThemeSpec? {
    val localId = item.optString("id")
    if (packageName.isBlank() || ':' in packageName || !themeLocalId.matches(localId)) return null
    val base = pluginThemePreset(item.optString("extends"))
    val surface = base?.optJSONObject("surface")
    val bubble = base?.optJSONObject("bubble")
    val ownSurface = item.optJSONObject("surface")
    val ownBubble = item.optJSONObject("bubble")
    return PluginThemeSpec(
        id = pluginThemeId(packageName, localId),
        packageName = packageName,
        localId = localId,
        seed = parsePluginThemeColor(item.optString("seed")) ?: parsePluginThemeColor(base?.optString("seed")),
        seedDark = parsePluginThemeColor(item.optString("seedDark")) ?: parsePluginThemeColor(base?.optString("seedDark")),
        light = colorMap(base?.optJSONObject("light"), builtin = true) + colorMap(item.optJSONObject("light")),
        dark = colorMap(base?.optJSONObject("dark"), builtin = true) + colorMap(item.optJSONObject("dark")),
        surface = enumMap(surface, surfaceEnums) + enumMap(ownSurface, surfaceEnums),
        bubble = enumMap(bubble, bubbleEnums) + enumMap(ownBubble, bubbleEnums),
        corners = bounded(ownBubble, "corners", 0f, 36f) ?: bounded(bubble, "corners", 0f, 36f),
        patternOpacity = bounded(ownSurface, "patternOpacity", 0f, 0.15f)
            ?: bounded(surface, "patternOpacity", 0f, 0.15f) ?: 0.04f,
        glowOpacity = bounded(item, "glowOpacity", 0f, 1f) ?: bounded(base, "glowOpacity", 0f, 1f) ?: 1f,
        tintHue = bounded(item, "tintHue", 0f, 360f) ?: bounded(base, "tintHue", 0f, 360f),
        tintChroma = bounded(item, "tintChroma", 0f, 2f) ?: bounded(base, "tintChroma", 0f, 2f),
    )
}

internal fun parsePluginThemeColor(raw: String?, allowAlpha: Boolean = false): Int? = when {
    raw == null -> null
    hex6.matches(raw) -> (0xFF000000L or raw.substring(1).toLong(16)).toInt()
    allowAlpha && hex8.matches(raw) -> raw.substring(1).toLong(16).toInt()
    else -> null
}

/** Protocol v2 content colors, not application chrome. Explicit RGB is part of the plugin's data. */
internal fun pluginContentArgb(token: String): Int? = when (token) {
    "red" -> 0xFFD04545.toInt()
    "orange" -> 0xFFCA6328.toInt()
    "amber" -> 0xFFAA7900.toInt()
    "green" -> 0xFF258051.toInt()
    "teal" -> 0xFF167F84.toInt()
    "blue" -> 0xFF3D6FD6.toInt()
    "indigo" -> 0xFF5B5CC7.toInt()
    "violet" -> 0xFF8554BB.toInt()
    "pink" -> 0xFFB94F83.toInt()
    "gray" -> 0xFF697382.toInt()
    else -> parsePluginThemeColor(token)
}

private fun colorMap(value: JSONObject?, builtin: Boolean = false): Map<String, Int> = buildMap {
    if (value == null) return@buildMap
    for (key in value.keys()) {
        if (key !in pluginThemeColorKeys) continue
        val parsed = parsePluginThemeColor(value.opt(key) as? String, builtin || key in alphaKeys) ?: continue
        put(key, parsed)
    }
}

private fun bounded(value: JSONObject?, key: String, min: Float, max: Float): Float? =
    (value?.opt(key) as? Number)?.toFloat()?.takeIf { it.isFinite() && it in min..max }

private fun enumMap(value: JSONObject?, allowed: Map<String, Set<String>>): Map<String, String> = buildMap {
    if (value == null) return@buildMap
    for ((key, values) in allowed) {
        val text = value.opt(key) as? String ?: continue
        if (text in values) put(key, text)
    }
}

private val surfaceEnums = mapOf(
    "preset" to setOf("glass", "paper", "flat", "outlined", "elevated"),
    "pattern" to setOf("none", "dots", "grid", "lines", "diagonal", "grain", "cross", "waves"),
    "backdropGradient" to setOf("vertical", "diagonal", "horizontal", "radial"),
    "glowLayout" to setOf("corners", "top", "bottom", "center"),
)

private val bubbleEnums = mapOf(
    "userStyle" to setOf("soft", "outlined", "accent", "minimal", "gradient"),
    "assistantStyle" to setOf("plain", "card", "leftRule", "quote", "glass"),
    "cornerStyle" to setOf("squircle", "round", "bevel"),
    "bubbleCorners" to setOf("uniform", "tail", "leaf"),
    "headerStyle" to setOf("glass", "ghost", "outlined", "minimal"),
    "composerStyle" to setOf("floatingGlass", "solidPaper", "outlined"),
    "sendButtonStyle" to setOf("primary", "ink", "tonal", "outlined"),
    "sendButtonShape" to setOf("circle", "squircle", "square"),
    "codeBlockStyle" to setOf("well", "outlined", "card"),
    "turnDivider" to setOf("none", "hairline", "dashed", "dots", "fade"),
)
