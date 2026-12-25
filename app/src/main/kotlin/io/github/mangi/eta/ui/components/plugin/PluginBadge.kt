package io.github.mangi.eta.ui.components.plugin

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.LruCache
import android.util.Xml
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import com.caverock.androidsvg.SVG
import io.github.mangi.eta.agent.plugin.PLUGIN_ICON_LIMIT
import io.github.mangi.eta.agent.plugin.readPluginMarketIcon
import io.github.mangi.eta.agent.plugin.readPluginPackageIcon
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.color
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val BadgePixels = 192
private val badges = object : LruCache<Any, ImageBitmap>(4 * 1024 * 1024) {
    override fun sizeOf(key: Any, value: ImageBitmap): Int =
        value.width * value.height * 4 + if (key is String) key.length * 2 else 0
}

@Composable
internal fun PluginBadge(
    name: String,
    title: String,
    packageIcon: File? = null,
    marketIcon: String? = null,
    size: Dp = MapleDimens.CommandRowHeight,
) {
    val source = packageIcon ?: marketIcon
    var image by remember(source) { mutableStateOf(source?.let { badges.get(it) }) }
    if (source != null && image == null) LaunchedEffect(source) {
        image = withContext(Dispatchers.IO) {
            try {
                val bytes = if (packageIcon != null) readPluginPackageIcon(packageIcon) else readPluginMarketIcon(requireNotNull(marketIcon))
                decodePluginBadge(bytes)?.asImageBitmap()?.also { badges.put(source, it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }
    // Match upstream's eight stable FNV-1a slots, using the active MIUIX palette.
    val slot = name.fold(0x811c9dc5.toInt()) { hash, char -> (hash xor char.code) * 0x01000193 } and 7
    val colors = MiuixTheme.colorScheme
    val tint = when (slot) {
        0 -> colors.primary
        1 -> lerp(colors.primary, colors.error, .32f)
        2 -> lerp(colors.primary, colors.error, .65f)
        3 -> colors.error
        4 -> MapleTone.Warning.color()
        5 -> MapleTone.Positive.color()
        6 -> lerp(MapleTone.Positive.color(), colors.primary, .35f)
        else -> lerp(MapleTone.Positive.color(), colors.primary, .7f)
    }
    MapleCrossfade(
        state = image,
        modifier = Modifier.testTag("plugin_badge:$name").size(size).squircleClip(size / 4).background(lerp(colors.surface, tint, .14f)),
        contentAlignment = Alignment.Center,
    ) { bitmap ->
        if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val label = title.trim().ifBlank { name.substringAfterLast('/').ifBlank { name } }
            val fontSize = with(LocalDensity.current) { (size * .42f).toSp() }
            Text(
                text = if (label.isBlank()) "" else String(Character.toChars(label.codePointAt(0))).uppercase(),
                style = MiuixTheme.textStyles.title2,
                fontSize = fontSize,
                lineHeight = fontSize * 1.2f,
                fontWeight = FontWeight.SemiBold,
                color = lerp(colors.onSurface, tint, .46f),
                maxLines = 1,
            )
        }
    }
}

internal fun decodePluginBadge(bytes: ByteArray): Bitmap? {
    if (bytes.isEmpty() || bytes.size > PLUGIN_ICON_LIMIT) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outMimeType == null) return renderBadgeSvg(bytes)
    if (bounds.outMimeType !in setOf("image/png", "image/jpeg", "image/webp") ||
        bounds.outWidth !in 1..4096 || bounds.outHeight !in 1..4096) return null
    val options = BitmapFactory.Options().apply { inSampleSize = 1 }
    while (maxOf(bounds.outWidth, bounds.outHeight) / options.inSampleSize > BadgePixels * 2) options.inSampleSize *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

private val badgeElements = setOf(
    "svg", "g", "title", "desc", "defs", "path", "rect", "circle", "ellipse", "line", "polyline", "polygon",
    "text", "tspan", "linearGradient", "radialGradient", "stop", "clipPath",
)

private val externalPaint = Regex("url\\((?!#)", RegexOption.IGNORE_CASE)

private fun renderBadgeSvg(bytes: ByteArray): Bitmap? {
    val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
    if (!text.startsWith('<') || text.contains("<!DOCTYPE", true) || text.contains("<!ENTITY", true)) return null
    // Only local paint servers and basic geometry. No stylesheets, external images, scripts or recursive <use>.
    val svg = text.replace(Regex("(?s)<style\\b[^>]*>.*?</style>"), "")
    val parser = Xml.newPullParser().apply { setInput(svg.reader()) }
    var nodes = 0
    while (parser.nextToken() != XmlPullParser.END_DOCUMENT) {
        if (parser.eventType == XmlPullParser.PROCESSING_INSTRUCTION) return null
        if (parser.eventType != XmlPullParser.START_TAG) continue
        if (++nodes > 512 || parser.depth > 24 || parser.name !in badgeElements) return null
        for (i in 0 until parser.attributeCount) {
            val attr = parser.getAttributeName(i)
            val value = parser.getAttributeValue(i)
            if (attr == "href" || attr.startsWith("on") || externalPaint.containsMatchIn(value)) return null
        }
    }
    SVG.setInternalEntitiesEnabled(false)
    val document = SVG.getFromString(svg)
    if (document.documentViewBox == null && document.documentWidth > 0 && document.documentHeight > 0) {
        document.setDocumentViewBox(0f, 0f, document.documentWidth, document.documentHeight)
    }
    document.setDocumentWidth(BadgePixels.toFloat())
    document.setDocumentHeight(BadgePixels.toFloat())
    return Bitmap.createBitmap(BadgePixels, BadgePixels, Bitmap.Config.ARGB_8888).also { document.renderToCanvas(Canvas(it)) }
}
