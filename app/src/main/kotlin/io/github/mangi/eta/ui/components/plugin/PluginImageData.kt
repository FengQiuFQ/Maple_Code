package io.github.mangi.eta.ui.components.plugin

private val pluginImageDataPattern = Regex("^data:image/(png|jpeg|jpg|webp|gif);base64,", RegexOption.IGNORE_CASE)
private val pluginImageAssetPattern = Regex("^asset:[A-Za-z0-9_~-][A-Za-z0-9._~-]*(/[A-Za-z0-9_~-][A-Za-z0-9._~-]*)*\\.(png|jpe?g|webp|gif)$", RegexOption.IGNORE_CASE)

internal enum class PluginImageSourceKind { Data, Asset, Invalid }

internal fun pluginImageSourceKind(source: String): PluginImageSourceKind = when {
    source.length <= 65_536 && pluginImageDataPattern.containsMatchIn(source) -> PluginImageSourceKind.Data
    source.length <= 512 && pluginImageAssetPattern.matches(source) -> PluginImageSourceKind.Asset
    else -> PluginImageSourceKind.Invalid
}

internal fun pluginImageAspect(value: Any?, gallery: Boolean): Float? =
    (value as? Number)?.toDouble()?.takeIf { it.isFinite() && it in (if (gallery) 0.5..2.0 else 0.25..4.0) }?.toFloat()
