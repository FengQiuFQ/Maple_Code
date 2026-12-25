package io.github.mangi.eta.ui.components.plugin

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.LocalChatImagePreviewer
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class PluginImageResult(
    val bitmap: ImageBitmap? = null,
    val preview: String? = null,
    val errorResource: Int? = null,
    val errorMessage: String? = null,
) {
    val loaded: Boolean get() = bitmap != null
    val failed: Boolean get() = errorResource != null || errorMessage != null
}

@Composable
internal fun PluginImage(node: JSONObject, context: PluginRenderContext, modifier: Modifier = Modifier) {
    if (node.optString("type") == "gallery") {
        PluginImageGallery(node, context, modifier)
        return
    }
    val avatar = node.optString("type") == "avatar"
    val src = context.text(node.opt("src"))
    val previewer = LocalChatImagePreviewer.current
    var bounds by remember(src) { mutableStateOf<Rect?>(null) }
    var preview by remember(src) { mutableStateOf<String?>(null) }
    val aspect = pluginImageAspect(context.resolve(node.opt("aspect")), false)
    val group = remember(context.entry.name, context.entry.generation, src) { Any() }
    PluginImageTile(
        item = node,
        context = context,
        modifier = if (avatar) modifier.size(MapleDimens.ButtonHeight) else modifier.fillMaxWidth(),
        aspect = aspect,
        avatar = avatar,
        maxDimension = if (avatar) 128 else 1600,
        onLoaded = { preview = it },
        onBounds = { bounds = it },
        onClick = {
            preview?.let { data ->
                previewer?.open(listOf(data), groupKey = group, sourceBoundsProvider = { bounds }, sourceCornerRadius = if (avatar) MapleDimens.ButtonHeight / 2 else MapleDimens.ButtonCorner)
            }
        },
        onLongClick = null,
    )
}

@Composable
private fun PluginImageGallery(node: JSONObject, context: PluginRenderContext, modifier: Modifier) {
    val items = pluginFigureArray(context.resolve(node.opt("items"))).filterIsInstance<JSONObject>()
        .take(if (context.allowAssets) 24 else 8)
    if (items.isEmpty()) {
        ListEmptyState(stringResource(R.string.maple_plugin_figures_empty), modifier)
        return
    }
    val previewer = LocalChatImagePreviewer.current
    val identity = items.map { context.text(it.opt("src")) }
    val group = remember(context.entry.name, context.entry.generation, identity) { Any() }
    val previews = remember(group) { mutableStateMapOf<Int, String>() }
    val bounds = remember(group) { mutableStateMapOf<Int, Rect>() }
    val open: (Int) -> Unit = { index ->
        val loaded = previews.keys.sorted()
        val initial = loaded.indexOf(index)
        if (initial >= 0) previewer?.open(
            images = loaded.mapNotNull { previews[it] },
            initialIndex = initial,
            groupKey = group,
            sourceBoundsProvider = { page -> loaded.getOrNull(page)?.let { bounds[it] } },
            sourceCornerRadius = MapleDimens.ButtonCorner,
        )
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val requestedColumns = (context.resolve(node.opt("columns")) as? Number)?.toInt()
        val requested = requestedColumns?.takeIf { it in 2..4 }
            ?: if (maxWidth >= MapleDimens.PluginGalleryThreeFrom) 3 else 2
        val gap = MapleDimens.IconEndPadding
        val columns = ((maxWidth + gap) / (MapleDimens.PluginGalleryMinCell + gap)).toInt().coerceIn(1, requested)
        val aspect = pluginImageAspect(context.resolve(node.opt("aspect")), true) ?: 1f
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
            items.chunked(columns).forEachIndexed { row, cells ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
                    cells.forEachIndexed { column, item ->
                        val index = row * columns + column
                        val action = context.resolve(item.opt("action"))
                        PluginImageTile(
                            item = item,
                            context = context,
                            modifier = Modifier.weight(1f),
                            aspect = aspect,
                            maxDimension = 512,
                            onLoaded = { if (it == null) previews.remove(index) else previews[index] = it },
                            onBounds = { bounds[index] = it },
                            onClick = { if (action != null && action != JSONObject.NULL && context.editable && !context.busy) context.action(action) else open(index) },
                            onLongClick = { open(index) },
                        )
                    }
                    repeat(columns - cells.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun PluginImageTile(
    item: JSONObject,
    context: PluginRenderContext,
    modifier: Modifier,
    aspect: Float?,
    avatar: Boolean = false,
    maxDimension: Int,
    onLoaded: (String?) -> Unit,
    onBounds: (Rect) -> Unit,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val source = context.text(item.opt("src"))
    val alt = context.text(item.opt("alt"))
    val caption = context.text(item.opt("caption"))
    val haptics = rememberMapleHaptics()
    var retry by remember(source, context.entry.generation) { mutableIntStateOf(0) }
    var result by remember(source, context.entry.generation, context.allowAssets) { mutableStateOf(PluginImageResult()) }
    LaunchedEffect(source, context.entry.generation, context.allowAssets, retry, maxDimension) {
        result = PluginImageResult()
        onLoaded(null)
        result = try {
            when (pluginImageSourceKind(source)) {
                PluginImageSourceKind.Invalid -> PluginImageResult(errorResource = R.string.maple_plugin_figures_image_source)
                PluginImageSourceKind.Data -> withContext(Dispatchers.Default) { pluginDecodeImage(source.substringAfter(','), source.substringBefore(','), maxDimension) }
                PluginImageSourceKind.Asset -> if (!context.allowAssets) {
                    PluginImageResult(errorResource = R.string.maple_plugin_figures_image_history)
                } else {
                    val response = PluginStore.request(context.entry, "asset", JSONObject().put("path", source.removePrefix("asset:")))
                    withContext(Dispatchers.Default) { pluginDecodeImage(response.optString("data"), "data:${response.optString("mime")};base64", maxDimension) }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            PluginImageResult(errorMessage = error.message?.takeIf { it.isNotBlank() }, errorResource = if (error.message.isNullOrBlank()) R.string.maple_plugin_figures_image_decode else null)
        }
        onLoaded(result.preview)
    }
    val error = result.errorMessage ?: result.errorResource?.let { stringResource(it) }
    val loading = stringResource(R.string.maple_plugin_figures_image_loading)
    val retryLabel = stringResource(R.string.maple_action_retry)
    val previewLabel = stringResource(R.string.maple_plugin_figures_image_preview)
    val ratio = aspect ?: result.bitmap?.let { it.width.toFloat() / it.height.coerceAtLeast(1) }?.coerceIn(0.25f, 4f) ?: 1f
    Column(modifier.mapleAnimateContentSize(), verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding / 2)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(if (avatar) 1f else ratio)
                .clip(if (avatar) CircleShape else RoundedCornerShape(MapleDimens.ButtonCorner))
                .background(MiuixTheme.colorScheme.surfaceContainerHigh)
                .onGloballyPositioned { if (it.isAttached) onBounds(it.boundsInWindow()) }
                .combinedClickable(
                    onClickLabel = if (result.failed) retryLabel else null,
                    onLongClickLabel = if (onLongClick != null) previewLabel else null,
                    onClick = { haptics.click(); if (result.failed) retry++ else if (result.loaded) onClick() },
                    onLongClick = onLongClick?.let { { haptics.longPress(); if (result.loaded) it() } },
                ),
            contentAlignment = Alignment.Center,
        ) {
            MapleCrossfade(state = result, contentKey = { if (it.loaded) "loaded" else if (it.failed) "error" else "loading" }, modifier = Modifier.fillMaxSize().wrapContentSize(Alignment.Center)) { state ->
                when {
                    state.bitmap != null -> Image(state.bitmap, alt.ifBlank { null }, Modifier.fillMaxSize(), contentScale = if (avatar || aspect != null) ContentScale.Crop else ContentScale.Fit)
                    state.failed && avatar && alt.isNotBlank() -> Text(
                        String(Character.toChars(alt.trim().codePointAt(0))),
                        modifier = Modifier.semantics { contentDescription = listOfNotNull(alt, error).joinToString() },
                        style = MiuixTheme.textStyles.subtitle, color = MiuixTheme.colorScheme.onSurface,
                    )
                    state.failed -> Icon(Icons.Rounded.BrokenImage, contentDescription = error ?: alt, modifier = Modifier.size(MapleDimens.IconSize), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    else -> Box(Modifier.semantics { contentDescription = loading }) { InfiniteProgressIndicator(size = MapleDimens.IconSize, color = MiuixTheme.colorScheme.primary) }
                }
            }
        }
        if (!avatar) {
            if (caption.isNotBlank()) Text(caption.take(40), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            MapleInlineError(error)
        }
    }
}

private fun pluginDecodeImage(encoded: String, header: String, maxDimension: Int): PluginImageResult {
    if (encoded.isBlank() || encoded.length > (1_048_576 * 4 / 3 + 8)) return PluginImageResult(errorResource = R.string.maple_plugin_figures_image_size)
    val bytes = try { Base64.decode(encoded.replace('-', '+').replace('_', '/'), Base64.DEFAULT) } catch (_: IllegalArgumentException) { return PluginImageResult(errorResource = R.string.maple_plugin_figures_image_decode) }
    if (bytes.size > 1_048_576) return PluginImageResult(errorResource = R.string.maple_plugin_figures_image_size)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return PluginImageResult(errorResource = R.string.maple_plugin_figures_image_decode)
    if (bounds.outWidth > 4096 || bounds.outHeight > 4096 || bounds.outWidth.toLong() * bounds.outHeight > 4_000_000) return PluginImageResult(errorResource = R.string.maple_plugin_figures_image_size)
    var sample = 1
    while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) sample *= 2
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return PluginImageResult(errorResource = R.string.maple_plugin_figures_image_decode)
    return PluginImageResult(bitmap.asImageBitmap(), "$header,${Base64.encodeToString(bytes, Base64.NO_WRAP)}")
}
