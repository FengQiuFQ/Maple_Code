package io.github.mangi.eta.ui.components.chat

import android.util.LruCache
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.widget.InlineWidgetDocument
import io.github.mangi.eta.agent.widget.InlineWidget
import io.github.mangi.eta.agent.widget.InlineWidgetSnapshot
import io.github.mangi.eta.agent.widget.InlineWidgetTheme
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.LocalMapleDarkTheme
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MapleRowIconButton
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

/** 分享长图等离屏绘制无法截取 WebView；这些场景提供 false，卡片改为静态说明。 */
internal val LocalInlineWidgetsLive = staticCompositionLocalOf { true }

/**
 * 对话中的交互图示卡片：生成参数 → 运行检查 → 显示，始终是同一张卡片。
 *
 * 检查期间仅展示进度；检查通过后才创建展示用 WebView，按页面上报的真实高度展开并淡入。
 * 检查未通过的调用归入工作过程（见 [isWidgetCard]），不在这里渲染。
 */
@Composable
internal fun InlineWidgetCard(
    message: ToolActivityMessageUi,
    onSendPrompt: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot = remember(message.command, message.status) {
        if (message.status == ToolActivityStatusUi.Success) InlineWidgetSnapshot.decode(message.command) else null
    }
    if (snapshot == null && message.status != ToolActivityStatusUi.Running) {
        ToolActivityInline(message, onOpenBrowser = {}, showBrowserShortcut = false, modifier = modifier)
        return
    }
    val live = LocalInlineWidgetsLive.current
    Card(
        modifier = modifier.fillMaxWidth().padding(
            horizontal = MapleDimens.PageHorizontal, vertical = MapleDimens.IconEndPadding,
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(
                start = WidgetInset, end = WidgetInset, top = WidgetInset, bottom = MapleDimens.IconEndPadding,
            ),
        ) {
            if (!live) {
                WidgetStaticNotice(snapshot?.title ?: stringResource(R.string.maple_widget_tool_name))
            } else {
                WidgetStage(message = message, snapshot = snapshot, onSendPrompt = onSendPrompt)
            }
        }
    }
}

/** 时间线分组：交互图示独立成卡；检查未通过、参数无效的调用作为普通工具行留在工作过程里。 */
internal fun ToolActivityMessageUi.isWidgetCard(): Boolean =
    toolName == InlineWidget.TOOL_NAME && when (status) {
        ToolActivityStatusUi.Running -> preparation != null || !command.isNullOrBlank()
        ToolActivityStatusUi.Success -> InlineWidgetSnapshot.decode(command) != null
        else -> false
    }

@Composable
private fun WidgetStage(
    message: ToolActivityMessageUi,
    snapshot: InlineWidgetSnapshot?,
    onSendPrompt: (String) -> Unit,
) {
    val theme = rememberInlineWidgetTheme()
    val slot = message.slotId ?: message.id
    val widthDp = LocalConfiguration.current.screenWidthDp
    val density = LocalDensity.current
    val fontScale = LocalConfiguration.current.fontScale
    val heightKey = "$slot|${theme.key}|$widthDp|$fontScale|${density.density}|${snapshot?.code?.hashCode()}"
    var runToken by remember(slot) { mutableIntStateOf(0) }
    // 一次“运行”= 同一份代码、主题、宽度下的一个 WebView；任一变化都重建，回调不会写进旧状态。
    val session = "$heightKey|${theme.key}|$runToken|${snapshot?.code?.hashCode()}"
    val cachedHeight = remember(heightKey) { WidgetHeights.get(heightKey) }
    var contentHeight by remember(heightKey) { mutableIntStateOf(cachedHeight ?: 0) }
    var firstFrame by remember(session) { mutableStateOf(false) }
    var renderTimedOut by remember(session) { mutableStateOf(false) }
    var scriptError by remember(session) { mutableStateOf<String?>(null) }
    var mediaError by remember(session) { mutableStateOf(false) }
    var rendererGone by remember(session) { mutableStateOf(false) }
    val context = LocalContext.current
    val webViewAvailable = snapshot == null || remember(context) {
        runCatching { WebViewCompat.getCurrentWebViewPackage(context) != null }.getOrDefault(false)
    }
    val selecting = LocalChatSelection.current?.active == true

    var document by remember(snapshot?.code, theme.key) { mutableStateOf<InlineWidgetDocument.Built?>(null) }
    LaunchedEffect(snapshot?.code, theme.key) {
        if (snapshot != null && webViewAvailable) document = withContext(Dispatchers.Default) {
            InlineWidgetDocument.build(snapshot.code, theme, InlineWidgetDocument.Mode.Display)
        }
    }
    val built = document
    LaunchedEffect(session, firstFrame, rendererGone) {
        if (snapshot != null && webViewAvailable && !firstFrame && !rendererGone) {
            delay(FIRST_FRAME_TIMEOUT_MS)
            renderTimedOut = true
        }
    }
    // 先用页面真实高度；缓存的高度只用于回滚到这里时占位，避免列表跳动。
    val stopped = !webViewAvailable || rendererGone || renderTimedOut
    val shown = firstFrame && !stopped
    fun heightDp(pixels: Int) = with(density) { pixels.toDp() }
        .coerceIn(MIN_CONTENT_CSS_PX.dp, InlineWidgetView.MAX_CONTENT_CSS_PX.dp)
    val contentDp = heightDp(contentHeight)
    val stageHeight = when {
        shown -> contentDp
        !stopped && snapshot != null && cachedHeight != null ->
            heightDp(cachedHeight)
        else -> PlaceholderHeight
    }
    val webAlpha by animateFloatAsState(if (shown) 1f else 0f, MapleMotion.standard(), label = "inline_widget_alpha")

    Box(
        modifier = Modifier.fillMaxWidth().mapleAnimateContentSize().heightIn(min = stageHeight).clipToBounds()
            .semantics { snapshot?.let { contentDescription = it.title } },
    ) {
        if (built != null && !stopped) {
            val currentOnSendPrompt by rememberUpdatedState(onSendPrompt)
            androidx.compose.runtime.key(session) {
                AndroidView(
                    factory = { ctx ->
                        InlineWidgetView(ctx).apply {
                            listener = object : InlineWidgetView.Listener {
                                override fun onContentHeight(heightPx: Int) {
                                    contentHeight = heightPx
                                    if (firstFrame) WidgetHeights.put(heightKey, heightPx)
                                }
                                override fun onFirstFrame() {
                                    WidgetHeights.put(heightKey, contentHeight)
                                    firstFrame = true
                                }
                                override fun onScriptError(message: String) {
                                    if (scriptError == null) scriptError = message
                                }
                                override fun onMediaError() {
                                    mediaError = true
                                }
                                override fun onRendererGone() {
                                    rendererGone = true
                                }
                                override fun onSendPrompt(text: String) = currentOnSendPrompt(text)
                            }
                            loadWidget(built)
                        }
                    },
                    update = { view ->
                        view.interactive = shown && !selecting
                    },
                    onRelease = { view -> view.release() },
                    modifier = (if (shown) Modifier.fillMaxWidth().height(contentDp) else Modifier.matchParentSize()
                        .wrapContentHeight(align = Alignment.Top, unbounded = true)
                        .height(if (contentHeight > 0) contentDp else FallbackContentHeight))
                        .graphicsLayer { alpha = webAlpha },
                )
            }
        }
        val overlayAlpha = 1f - webAlpha
        if (overlayAlpha > 0.01f) {
            // 让提示在原位淡出，不随图示展开向下漂移；大字号和多行错误按实际行高撑开。
            Box(
                Modifier.fillMaxWidth().heightIn(min = PlaceholderHeight).graphicsLayer { alpha = overlayAlpha },
                contentAlignment = Alignment.CenterStart,
            ) {
                when {
                    !webViewAvailable -> WidgetNotice(stringResource(R.string.maple_widget_unavailable))
                    rendererGone -> WidgetNotice(stringResource(R.string.maple_widget_renderer_gone))
                    renderTimedOut -> WidgetNotice(stringResource(R.string.maple_widget_load_timeout))
                    else -> WidgetPlaceholder(message = message, timerId = "$slot:$runToken")
                }
            }
        }
    }
    MapleInlineError(
        message = scriptError?.let { stringResource(R.string.maple_widget_script_error, it) }
            ?: if (mediaError) stringResource(R.string.maple_widget_media_error) else null,
        modifier = Modifier.padding(top = 4.dp),
    )
    MapleExpand(visible = shown || stopped) {
        if (snapshot == null) return@MapleExpand
        WidgetFooter(
            title = snapshot.title,
            code = snapshot.code,
            canRerun = webViewAvailable,
            onRerun = { runToken += 1 },
        )
    }
}

@Composable
private fun WidgetPlaceholder(message: ToolActivityMessageUi, timerId: String) {
    val seconds = rememberRunningSeconds(timerId, true, message.preparation?.startedAtElapsedMs) ?: 0
    val detail = when {
        message.preparation != null -> R.string.maple_chat_arguments_received
        message.status == ToolActivityStatusUi.Running -> R.string.maple_widget_checking
        else -> R.string.maple_widget_loading
    }
    val colors = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = Icons.Rounded.AutoGraph,
            contentDescription = null,
            modifier = Modifier.size(MapleDimens.ButtonIconSize),
            tint = colors.primary,
        )
        Spacer(Modifier.width(MapleDimens.IconEndPadding))
        Column(Modifier.weight(1f)) {
            ShimmerText(
                text = stringResource(R.string.maple_chat_preparation_seconds, stringResource(R.string.maple_widget_generating), seconds),
                active = true,
                style = MiuixTheme.textStyles.body2.copy(fontSize = 13.5.sp),
                color = colors.onSurfaceVariantSummary,
            )
            // 只在阶段变化时交叉淡入；逐 token 数字原地刷新，不让扫光或计时重启。
            MapleCrossfade(state = detail to (message.preparation?.receivedChars ?: 0L), contentKey = { it.first }) { (label, count) ->
                if (label != R.string.maple_chat_arguments_received || count > 0L) {
                    Text(
                        text = if (label == R.string.maple_chat_arguments_received) stringResource(label, count) else stringResource(label),
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun WidgetNotice(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding),
    )
}

@Composable
private fun WidgetStaticNotice(title: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.AutoGraph,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MiuixTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(MapleDimens.IconEndPadding))
        Text(
            text = stringResource(R.string.maple_widget_static, title),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun WidgetFooter(title: String, code: String, canRerun: Boolean, onRerun: () -> Unit) {
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_400)
            copied = false
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.AutoGraph,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = title,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        MapleRowIconButton(
            icon = Icons.Rounded.Refresh,
            contentDescription = stringResource(R.string.maple_widget_rerun),
            onClick = onRerun,
            enabled = canRerun,
        )
        MapleRowIconButton(
            icon = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
            contentDescription = stringResource(if (copied) R.string.copy_copied else R.string.copy_code),
            onClick = {
                @Suppress("DEPRECATION")
                clipboard.setText(AnnotatedString(code))
                copied = true
            },
            tint = if (copied) MiuixTheme.colorScheme.primary else Color.Unspecified,
        )
    }
}

/** 主题变量与当前 MIUIX 明暗模式保持一致。 */
@Composable
internal fun rememberInlineWidgetTheme(): InlineWidgetTheme {
    val colors = MiuixTheme.colorScheme
    val dark = LocalMapleDarkTheme.current
    val accent = colors.primary.toCssHex()
    val text = colors.onSurface.toCssHex()
    val text2 = colors.onSurfaceVariantSummary.toCssHex()
    val background = colors.surfaceContainer.toCssHex()
    return remember(dark, accent, text, text2, background) {
        InlineWidgetTheme(dark, InlineWidgetTheme.base(dark, accent = accent, text = text, text2 = text2, background = background))
    }
}

private fun Color.toCssHex(): String {
    fun channel(value: Float) = (value.coerceIn(0f, 1f) * 255f).roundToInt()
    val rgb = String.format(java.util.Locale.ROOT, "#%02X%02X%02X", channel(red), channel(green), channel(blue))
    return if (alpha >= 0.999f) rgb else rgb + String.format(java.util.Locale.ROOT, "%02X", channel(alpha))
}

/** 当前代码、宽度、主题和密度下的物理高度；滚出再滚回时按 Compose 当前密度占位。 */
private object WidgetHeights {
    private val cache = LruCache<String, Int>(128)
    fun get(key: String): Int? = synchronized(cache) { cache.get(key) }
    fun put(key: String, value: Int) = synchronized(cache) { cache.put(key, value) }
}

/** 卡片内边距与页面水平边距一致；检查用的离屏宽度（屏宽 − 2 × 两者之和）依赖这个关系。 */
private val WidgetInset = MapleDimens.PageHorizontal
private val PlaceholderHeight = MapleDimens.ButtonHeight
private val FallbackContentHeight = 280.dp
private const val MIN_CONTENT_CSS_PX = 24
private const val FIRST_FRAME_TIMEOUT_MS = 8_000L
