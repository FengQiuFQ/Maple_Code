package io.github.mangi.eta.agent.voice.ui

import android.icu.text.BreakIterator
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.agent.phone.MapleDiveCaptionStyle
import io.github.mangi.eta.agent.phone.MapleDiveCaptionStyle.Ink
import io.github.mangi.eta.agent.phone.MapleDiveCaptionStyle.Outline
import io.github.mangi.eta.agent.phone.MapleDiveCaptionStyle.Paper
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleMotion
import kotlin.math.ceil
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 正文先适配可用空间；达到可读字号下限后，从首行按整行翻页。 */
@Composable
internal fun MapleDiveCaption(
    text: String,
    complete: Boolean,
    appearance: MapleDiveCaptionStyle = MapleDiveCaptionStyle(),
    onExpired: () -> Unit,
) {
    val expire by rememberUpdatedState(onExpired)
    val (rich, renderedComplete) = rememberDiveMarkdown(text.completeCaptionCharacters(), complete)
    val content = rich.text
    // 续写保留当前页与逐字进度；替换正文才开始新的播放序列。
    val sequence = remember { MapleDiveCaptionSequence() }.accept(content)
    key(sequence) {
        val body = captionTextStyle(appearance)
        val measurer = rememberTextMeasurer()
        var pageStart by remember { mutableIntStateOf(0) }
        val opacity = remember { Animatable(1f) }
        val iterator = remember { BreakIterator.getCharacterInstance() }
        BoxWithConstraints(
            Modifier.fillMaxWidth()
                .padding(horizontal = MapleDimens.CardContentPadding, vertical = MapleDimens.PageTopSpacing),
        ) {
            if (constraints.maxWidth == 0 || constraints.maxHeight == 0 || content.isEmpty()) return@BoxWithConstraints
            val fitter = remember(pageStart, body, measurer, constraints.maxWidth, constraints.maxHeight) {
                MapleDivePageFitter(pageStart, body.fontSize.value, constraints.maxHeight)
            }
            val (page, style) = remember(fitter, rich) {
                fitter.fit(content) { text, size ->
                    measurer.measure(
                        rich.subSequence(pageStart, pageStart + text.length),
                        style = body.copy(fontSize = size.sp, lineHeight = (size * 1.45f).sp),
                        constraints = Constraints(maxWidth = constraints.maxWidth),
                    )
                }
            }
            val pageEnd = pageStart + page.length
            var shown by remember(pageStart) { mutableStateOf("") }
            val latestPage by rememberUpdatedState(page)
            LaunchedEffect(pageStart) {
                // 分片到来时不取消当前追帧，持续消费最新正文，避免反复重置 320ms 的期限。
                snapshotFlow { latestPage }.collect { target ->
                    revealMapleDiveCaption(target, shown, iterator, latestContent = { latestPage }) { shown = it }
                }
            }
            LaunchedEffect(pageStart, page) {
                if (opacity.value < 1f) opacity.animateTo(1f, MapleMotion.fast())
            }
            val ready = page.isNotEmpty() && shown == page && (pageEnd < content.length || renderedComplete)
            // 已满的一页不因后续分片重新计时；每页显示完才开始留出阅读时间。
            LaunchedEffect(pageStart, page, ready) {
                if (!ready) return@LaunchedEffect
                delay(mapleDiveCaptionReadDuration(page))
                opacity.animateTo(0f, MapleMotion.exit())
                if (pageEnd < content.length) pageStart = pageEnd
                else expire()
            }
            val visible = shown.take(page.length).trimEnd('\r', '\n')
            if (visible.isNotEmpty()) {
                // 换行仍计入正文偏移；页尾换行不再额外排出一条空白字行。
                CaptionGlyphs(rich.subSequence(pageStart, pageStart + visible.length), appearance, style,
                    Modifier.graphicsLayer { alpha = opacity.value })
            }
        }
    }
}

/** 预览与悬浮窗共用字形绘制，底衬和描边均覆盖实际的全部字行。 */
@Composable
internal fun MapleDiveCaptionText(text: String, appearance: MapleDiveCaptionStyle, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(horizontal = MapleDimens.CardContentPadding, vertical = MapleDimens.PageTopSpacing)) {
        CaptionGlyphs(AnnotatedString(text), appearance, captionTextStyle(appearance))
    }
}

@Composable
private fun captionTextStyle(appearance: MapleDiveCaptionStyle): TextStyle {
    val body = MiuixTheme.textStyles.body1
    val fontSize = body.fontSize * (appearance.size.percent / 100f)
    return body.copy(
        fontSize = fontSize,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        lineHeight = fontSize * 1.45f,
    )
}

@Composable
private fun CaptionGlyphs(text: AnnotatedString, appearance: MapleDiveCaptionStyle, style: TextStyle, modifier: Modifier = Modifier) {
    // 字幕是覆盖在其他应用上的内容，选定的颜色不随本应用深浅主题反转。
    val ink = when (appearance.ink) {
        Ink.BLACK -> Color.Black
        Ink.NAVY -> Color(0xFF153665)
        Ink.PLUM -> Color(0xFF612449)
        Ink.WHITE -> Color.White
    }
    val paper = when (appearance.paper) {
        Paper.WHITE -> Color.White
        Paper.CREAM -> Color(0xFFFFF1D6)
        Paper.MIST -> Color(0xFFE1F1FF)
        Paper.CHARCOAL -> Color(0xFF20212A)
        Paper.TRANSPARENT -> Color.Transparent
    }
    var lines by remember { mutableStateOf<TextLayoutResult?>(null) }
    Box(
        modifier = modifier.fillMaxWidth().drawBehind {
                val result = lines ?: return@drawBehind
                val offset = size.height - result.size.height
                if (paper != Color.Transparent) drawCaptionPaper(result, offset, paper)
                if (appearance.outline == Outline.NONE) return@drawBehind
                val width = MapleDiveComposerDimens.CaptionStroke.toPx() * when (appearance.outline) {
                    Outline.FINE -> 0.5f
                    Outline.BOLD -> 1.5f
                    else -> 1f
                }
                val edge = when {
                    paper != Color.Transparent -> lerp(paper, ink, if (appearance.outline == Outline.BOLD) 0.2f else 0.085f)
                    ink == Color.White -> Color.Black
                    else -> Color.White
                }
                clipRect(left = -width, right = size.width + width) {
                    drawText(result, color = edge, topLeft = Offset(0f, offset),
                        drawStyle = Stroke(width = width, join = StrokeJoin.Round))
                }
            },
    ) {
        Text(text = text, style = style, color = ink, modifier = Modifier.fillMaxWidth(), onTextLayout = { lines = it })
    }
}

/** 只在同一追加序列、同一页和同一可用空间内复用；满页后新分片不再触发当前页排版。 */
internal class MapleDivePageFitter(
    private val start: Int,
    preferredSize: Float,
    private val height: Int,
) {
    private val minimumSize = minOf(preferredSize, 14f)
    private var size = if (start == 0) preferredSize else minimumSize
    private var fullPage: Pair<String, TextStyle>? = null

    fun fit(content: String, measure: (String, Float) -> TextLayoutResult): Pair<String, TextStyle> {
        fullPage?.let { return it }
        val remaining = content.substring(start)
        val layout = fitMapleDiveCaption(size, minimumSize, height) { measure(remaining, it) }
        val style = layout.layoutInput.style
        size = style.fontSize.value
        val end = mapleDiveCaptionPageEnd(layout, height) { measure(it, size).size.height }
        val page = remaining.substring(0, end) to style
        if (end in 1..<remaining.length) fullPage = page
        return page
    }
}

/** 保留用户字号作为上限，只在完整正文放不下时逐级缩小，分页使用同一可读下限。 */
internal fun fitMapleDiveCaption(
    preferredSize: Float,
    minimumSize: Float,
    availableHeight: Int,
    measure: (Float) -> TextLayoutResult,
): TextLayoutResult {
    var size = preferredSize
    var result = measure(size)
    while (result.size.height > availableHeight && size > minimumSize) {
        size = (size - 1f).coerceAtLeast(minimumSize)
        result = measure(size)
    }
    return result
}

/** 返回这一页最后一条完整字行的字符边界，保留换行和空白以便顺序还原全部正文。 */
internal fun mapleDiveCaptionPageEnd(
    layout: TextLayoutResult,
    availableHeight: Int,
    pageHeight: ((String) -> Int)? = null,
): Int {
    var last = -1
    for (line in 0 until layout.lineCount) {
        if (ceil(layout.getLineBottom(line)).toInt() > availableHeight) break
        last = line
    }
    // 单独排版时行尾标点、emoji 和字体回退可能改变最后一行高度，按实际页面再核对。
    val text = layout.layoutInput.text.text
    while (last >= 0) {
        val end = layout.getLineEnd(last--)
        if (pageHeight == null || end == text.length && layout.size.height <= availableHeight ||
            pageHeight(text.substring(0, end).trimEnd('\r', '\n')) <= availableHeight
        ) return end
    }
    return 0
}

internal fun mapleDiveCaptionReadDuration(text: String): Long {
    val iterator = BreakIterator.getCharacterInstance().apply { setText(text) }
    var characters = 0
    while (iterator.next() != BreakIterator.DONE) characters++
    return (2_000L + characters * 75L).coerceAtLeast(3_000L)
}

private class MapleDiveCaptionSequence {
    private var previous = ""
    private var revision = 0

    fun accept(text: String): Int {
        if (!text.startsWith(previous)) revision++
        previous = text
        return revision
    }
}

private fun DrawScope.drawCaptionPaper(lines: TextLayoutResult, offset: Float, paper: Color) {
    // 从外向内分层，同行共用柔边，行间交叠处不留下阴影。
    val pad = MapleDimens.PageTopSpacing.toPx()
    for (layer in 6 downTo 0) {
        val spread = pad * layer / 9f
        val color = when (layer) {
            6, 5, 4 -> Color.Black.copy(alpha = 0.016f * (7 - layer))
            3, 2, 1 -> paper.copy(alpha = (4 - layer) * 0.175f)
            else -> paper
        }
        for (line in 0 until lines.lineCount) {
            val left = lines.getLineLeft(line)
            val right = lines.getLineRight(line)
            if (right <= left) continue
            val top = lines.getLineTop(line) - pad * 0.22f
            val height = lines.getLineBottom(line) + pad * 0.22f - top
            val radius = height * 0.42f + spread
            drawRoundRect(
                color = color,
                topLeft = Offset(left - pad - spread, top + offset - spread),
                size = Size(right - left + 2f * (pad + spread), height + spread * 2f),
                cornerRadius = CornerRadius(radius),
            )
        }
    }
}

/** 首字无需等帧；积压正文在约 320ms 内追上，流式续写复用已显示的字素边界。 */
internal suspend fun revealMapleDiveCaption(
    content: String,
    shown: String,
    iterator: BreakIterator,
    latestContent: () -> String = { content },
    onText: (String) -> Unit,
) {
    var text = latestContent().completeCaptionCharacters()
    if (text.isEmpty()) {
        onText("")
        return
    }
    if (shown.startsWith(text)) {
        if (shown != text) onText(text)
        return
    }
    iterator.setText(text)
    var end = if (text.startsWith(shown)) shown.length else 0
    // 新增的组合符或 ZWJ 可能延长最后一个已显示的字素，先补全它。
    if (end == 0 || !iterator.isBoundary(end)) {
        end = iterator.following(end)
        onText(text.substring(0, end))
    }
    if (end == text.length) return
    val started = withFrameNanos { it }
    var frame = started
    while (end < text.length) {
        val latest = latestContent().completeCaptionCharacters()
        if (latest != text) {
            if (!latest.startsWith(text.substring(0, end))) return
            text = latest
            iterator.setText(text)
        }
        val framesLeft = ((320_000_000L - (frame - started)) / 16_000_000L).coerceAtLeast(1L)
        val chars = ((text.length - end + framesLeft - 1L) / framesLeft).toInt()
        end = iterator.following((end + chars - 1).coerceAtMost(text.lastIndex))
        onText(text.substring(0, end))
        if (end < text.length) frame = withFrameNanos { it }
    }
}

private fun String.completeCaptionCharacters(): String = if (lastOrNull()?.isHighSurrogate() == true) dropLast(1) else this
