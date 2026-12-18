package io.github.mangi.eta.ui.components.chat

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.lore.RegexRuleEngine
import io.github.mangi.eta.agent.model.AgentFileReferencePromptCodec
import io.github.mangi.eta.agent.model.ConversationReferenceCodec
import io.github.mangi.eta.agent.model.AgentToolDiscovery
import io.github.mangi.eta.agent.skill.SkillReferenceProjection
import io.github.mangi.eta.data.repository.ConversationReferenceRepository
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import kotlinx.coroutines.CancellationException
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val LocalConversationReferenceTitles = compositionLocalOf<Map<String, String>> { emptyMap() }

/** 点开会话链接：由应用根部接住并弹出预览；为 null 时链接只着色、不响应点击（例如屏幕浮窗里）。 */
internal val LocalConversationReferenceOpener = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** 会话链接统一的超链接样式：主色加下划线，输入框和已发送气泡一致。 */
@Composable
internal fun conversationLinkStyle(): SpanStyle {
    val color = MiuixTheme.colorScheme.primary
    return remember(color) { SpanStyle(color = color, textDecoration = TextDecoration.Underline) }
}

/**
 * 只转换文字布局；光标映射由文本框处理，发送、复制和撤回仍保留原文中的身份。
 * 传入 [linkStyle] 时引用显示成带下划线的标题，否则显示成「标题」。
 */
internal class ConversationReferenceOutputTransformation(
    private val titles: Map<String, String>,
    private val unnamed: String,
    private val linkStyle: SpanStyle? = null,
) : OutputTransformation {
    override fun TextFieldBuffer.transformOutput() {
        val text = toString()
        if (linkStyle != null && ("[skill:" in text || "[tool:" in text)) {
            val style = SpanStyle(color = linkStyle.color, background = linkStyle.color.copy(alpha = 0.10f))
            (SkillReferenceProjection.marker.findAll(text) + AgentToolDiscovery.toolMarker.findAll(text)).forEach {
                addStyle(style, it.range.first, it.range.last + 1)
            }
        }
        ConversationReferenceCodec.references(text, titles, unnamed).asReversed().forEach { ref ->
            val label = if (linkStyle != null) ref.title else ref.label
            replace(ref.start, ref.end, label)
            if (linkStyle != null && label.isNotEmpty()) addStyle(linkStyle, ref.start, ref.start + label.length)
        }
    }

    override fun equals(other: Any?): Boolean = other is ConversationReferenceOutputTransformation &&
        other.titles == titles && other.unnamed == unnamed && other.linkStyle == linkStyle

    override fun hashCode(): Int = (titles.hashCode() * 31 + unnamed.hashCode()) * 31 + linkStyle.hashCode()
}

/** 转换后文字里每个链接所在的区间（按 [ConversationReferenceOutputTransformation] 带样式时的显示文字计算）。 */
@Immutable
internal data class ConversationLinkRange(val start: Int, val end: Int, val id: String)

internal fun conversationLinkRanges(refs: List<ConversationReferenceCodec.Reference>): List<ConversationLinkRange> {
    var shift = 0
    return refs.map { ref ->
        val start = ref.start + shift
        shift += ref.title.length - (ref.end - ref.start)
        ConversationLinkRange(start, start + ref.title.length, ref.id)
    }
}

@Composable
internal fun rememberConversationReferenceText(text: String): String {
    val titles = LocalConversationReferenceTitles.current
    val unnamed = stringResource(R.string.conversation_unnamed)
    return remember(text, titles, unnamed) { ConversationReferenceCodec.display(text, titles, unnamed) }
}

/**
 * 已发送气泡的正文：会话引用显示成可点的超链接，其余文字照常经过显示正则。
 * 有引用时正则按引用之间的片段分别应用，引用本身不参与替换。
 */
@Composable
internal fun rememberConversationReferenceLinks(text: String): AnnotatedString {
    val titles = LocalConversationReferenceTitles.current
    val unnamed = stringResource(R.string.conversation_unnamed)
    val engine = LocalDisplayRegex.current
    val opener = LocalConversationReferenceOpener.current
    val linkStyle = conversationLinkStyle()
    return remember(text, titles, unnamed, engine, opener, linkStyle) {
        val display: (String) -> String = { segment ->
            if (segment.isEmpty() || !engine.hasRules(RegexRuleEngine.Target.DISPLAY, false)) segment
            else engine.apply(segment, assistant = false, target = RegexRuleEngine.Target.DISPLAY)
        }
        val refs = ConversationReferenceCodec.references(text, titles, unnamed)
        if (refs.isEmpty()) return@remember AnnotatedString(display(text))
        val styles = TextLinkStyles(style = linkStyle)
        buildAnnotatedString {
            var offset = 0
            refs.forEach { ref ->
                append(display(text.substring(offset, ref.start)))
                if (opener != null) {
                    withLink(LinkAnnotation.Clickable(tag = ref.id, styles = styles) { opener(ref.id) }) {
                        append(ref.title)
                    }
                } else {
                    withStyle(linkStyle) { append(ref.title) }
                }
                offset = ref.end
            }
            append(display(text.substring(offset)))
        }
    }
}

/** 在光标处（替换选中文字）插入会话 ID，两侧补空格以便识别；光标停在插入内容之后。 */
internal fun TextFieldState.insertConversationReference(id: String) {
    edit {
        val start = selection.min
        val end = selection.max
        val before = if (start > 0 && !charAt(start - 1).isWhitespace()) " " else ""
        val after = if (end < length && charAt(end).isWhitespace()) "" else " "
        val insertion = before + id + after
        replace(start, end, insertion)
        selection = TextRange(start + insertion.length)
    }
}

/** 输入框的文字布局，由 BasicTextField 的 onTextLayout 写入，点按命中链接时读取。 */
internal class ConversationTextLayoutHolder {
    var layout: (() -> TextLayoutResult?)? = null
}

/**
 * 输入框里轻点会话链接：打开预览，不移动光标、不弹出键盘。
 * 长按和拖动不拦截，仍由文本框处理选择；多行滚动时按 [scrollState] 换算到文字坐标。
 */
@Composable
internal fun Modifier.conversationLinkTaps(
    state: TextFieldState,
    scrollState: ScrollState,
    layoutHolder: ConversationTextLayoutHolder,
): Modifier {
    val opener by rememberUpdatedState(LocalConversationReferenceOpener.current)
    val titles by rememberUpdatedState(LocalConversationReferenceTitles.current)
    val unnamed by rememberUpdatedState(stringResource(R.string.conversation_unnamed))
    return pointerInput(state, scrollState, layoutHolder) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val open = opener ?: return@awaitEachGesture
            val layout = layoutHolder.layout?.invoke() ?: return@awaitEachGesture
            val refs = ConversationReferenceCodec.references(state.text.toString(), titles, unnamed)
            if (refs.isEmpty()) return@awaitEachGesture
            val position = down.position + Offset(0f, scrollState.value.toFloat())
            val id = linkAt(layout, conversationLinkRanges(refs), position, 4.dp.toPx())
                ?: return@awaitEachGesture
            val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                var tapUp: PointerInputChange? = null
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes
                        .firstOrNull { it.id == down.id } ?: break
                    if (change.changedToUp()) {
                        tapUp = change
                        break
                    }
                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                }
                tapUp
            }
            if (up != null) {
                up.consume()
                open(id)
            }
        }
    }
}

private fun linkAt(
    layout: TextLayoutResult,
    links: List<ConversationLinkRange>,
    position: Offset,
    slop: Float,
): String? {
    val length = layout.layoutInput.text.length
    val offset = layout.getOffsetForPosition(position)
    return links.firstOrNull { link ->
        offset in link.start..link.end && (link.start until minOf(link.end, length)).any { index ->
            layout.getBoundingBox(index).inflate(slop).contains(position)
        }
    }?.id
}

private sealed interface ReferencePreviewState {
    data object Loading : ReferencePreviewState
    data object Missing : ReferencePreviewState
    data class Failed(val reason: String) : ReferencePreviewState
    data class Loaded(val entries: List<ConversationReferenceRepository.PreviewEntry>) : ReferencePreviewState
}

private const val PREVIEW_MESSAGES = 6
private const val PREVIEW_CHARS = 280

/**
 * 会话引用的轻量预览：只读最近几条文字消息，按纯文字显示（不渲染 Markdown、不加载图片），
 * 底部可以直接打开该对话。[conversationId] 为 null 时收起。
 */
@Composable
internal fun ConversationReferencePreviewSheet(
    conversationId: String?,
    onDismiss: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val context = LocalContext.current
    val titles = LocalConversationReferenceTitles.current
    val unnamed = stringResource(R.string.conversation_unnamed)
    val show = conversationId != null
    // 收起动画期间继续显示上一条预览的内容。
    var shownId by remember { mutableStateOf(conversationId) }
    if (conversationId != null && conversationId != shownId) shownId = conversationId
    var attempt by remember { mutableIntStateOf(0) }
    val id = shownId
    val state by produceState<ReferencePreviewState>(ReferencePreviewState.Loading, id, attempt, show) {
        if (!show || id == null) return@produceState
        value = ReferencePreviewState.Loading
        value = try {
            ConversationReferenceRepository.preview(context, id, PREVIEW_MESSAGES)
                ?.let { ReferencePreviewState.Loaded(it) }
                ?: ReferencePreviewState.Missing
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            ReferencePreviewState.Failed(failure.message ?: failure.javaClass.simpleName)
        }
    }
    val title = id?.let { titles[it]?.takeIf(String::isNotBlank) } ?: unnamed

    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = false,
        title = title,
        onDismissRequest = onDismiss,
        insideMargin = DpSize(0.dp, 0.dp),
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = innerPadding.calculateTopPadding(), bottom = 16.dp),
        ) {
            MapleCrossfade(state = state, modifier = Modifier.fillMaxWidth()) { current ->
                when (current) {
                    ReferencePreviewState.Loading ->
                        MapleLoadingState(text = stringResource(R.string.maple_conv_preview_loading))
                    ReferencePreviewState.Missing ->
                        ListEmptyState(title = stringResource(R.string.maple_conv_preview_missing))
                    is ReferencePreviewState.Failed -> MapleErrorState(
                        message = current.reason,
                        title = stringResource(R.string.maple_conv_preview_failed),
                        actionText = stringResource(R.string.maple_action_retry),
                        onAction = { attempt += 1 },
                    )
                    is ReferencePreviewState.Loaded -> PreviewMessages(current.entries, titles, unnamed)
                }
            }
            if (state !is ReferencePreviewState.Missing) {
                TextButton(
                    text = stringResource(R.string.maple_conv_preview_open),
                    onClick = { id?.let(onOpen) },
                    enabled = id != null,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MapleDimens.PageHorizontal)
                        .padding(top = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun PreviewMessages(
    entries: List<ConversationReferenceRepository.PreviewEntry>,
    titles: Map<String, String>,
    unnamed: String,
) {
    if (entries.isEmpty()) {
        ListEmptyState(title = stringResource(R.string.maple_conv_preview_empty))
        return
    }
    val lines = remember(entries, titles, unnamed) {
        entries.map { entry -> entry to previewText(entry, titles, unnamed) }.filter { it.second.isNotBlank() }
    }
    if (lines.isEmpty()) {
        ListEmptyState(title = stringResource(R.string.maple_conv_preview_empty))
        return
    }
    val you = stringResource(R.string.maple_conv_preview_you)
    val reply = stringResource(R.string.maple_conv_preview_reply)
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.maple_conv_preview_recent, lines.size),
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal, vertical = 4.dp),
        )
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(lines, key = { it.first.id }) { (entry, text) ->
                Column(
                    modifier = mapleAnimateItem()
                        .fillMaxWidth()
                        .padding(horizontal = MapleDimens.PageHorizontal),
                ) {
                    Text(
                        text = if (entry.fromUser) you else reply,
                        style = MiuixTheme.textStyles.footnote1,
                        color = if (entry.fromUser) MiuixTheme.colorScheme.primary
                        else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Text(
                        text = text,
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurface,
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

private val FenceLine = Regex("""^[ \t]*(```|~~~).*$""", RegexOption.MULTILINE)
private val HeadingMark = Regex("""^[ \t]{0,3}#{1,6}[ \t]+""", RegexOption.MULTILINE)
private val QuoteMark = Regex("""^[ \t]{0,3}>[ \t]?""", RegexOption.MULTILINE)
private val InlineLink = Regex("""!?\[([^\]\n]*)]\([^)\n]*\)""")
private val EmphasisMark = Regex("""\*\*|__|~~|`""")
private val ExtraBlankLines = Regex("""\n{3,}""")

/** 预览只要可读的纯文字：去掉附件尾部块与常见 Markdown 记号，引用换成「标题」，再截断。 */
private fun previewText(
    entry: ConversationReferenceRepository.PreviewEntry,
    titles: Map<String, String>,
    unnamed: String,
): String {
    val request = if (entry.fromUser) {
        AppContextPromptCodec.parse(AgentFileReferencePromptCodec.parse(entry.text).request).request
    } else {
        entry.text.take(PREVIEW_CHARS * 8)
    }
    val plain = ConversationReferenceCodec.display(request, titles, unnamed)
        .replace(FenceLine, "")
        .replace(HeadingMark, "")
        .replace(QuoteMark, "")
        .replace(InlineLink, "$1")
        .replace(EmphasisMark, "")
        .replace(ExtraBlankLines, "\n\n")
        .trim()
    return if (plain.length > PREVIEW_CHARS) plain.take(PREVIEW_CHARS).trimEnd() + "…" else plain
}
