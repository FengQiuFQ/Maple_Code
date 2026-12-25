package io.github.mangi.eta.agent.voice.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import io.github.mangi.eta.ui.markdown.MarkdownAlert
import io.github.mangi.eta.ui.markdown.MarkdownBlock
import io.github.mangi.eta.ui.markdown.MarkdownCode
import io.github.mangi.eta.ui.markdown.MarkdownHeading
import io.github.mangi.eta.ui.markdown.MarkdownInlineStyle
import io.github.mangi.eta.ui.markdown.MarkdownList
import io.github.mangi.eta.ui.markdown.MarkdownMath
import io.github.mangi.eta.ui.markdown.MarkdownQuote
import io.github.mangi.eta.ui.markdown.MarkdownRule
import io.github.mangi.eta.ui.markdown.MarkdownTable
import io.github.mangi.eta.ui.markdown.MarkdownTextBlock
import io.github.mangi.eta.ui.markdown.StreamingGfmParserSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

// 普通短句首字直接上屏；结构化消息沿用聊天的流式补全和块缓存，串行解析，不积压分片。
private val markup = Regex("""[*_`~#>\[|\\$]|(?m)^\s*(?:[-+]|\d+[.)])\s""")

@Composable
internal fun rememberDiveMarkdown(text: String, complete: Boolean): Pair<AnnotatedString, Boolean> {
    val plain = remember(text) { !markup.containsMatchIn(text) }
    val latest by rememberUpdatedState(text to complete)
    var rendered by remember { mutableStateOf(AnnotatedString("") to false) }
    LaunchedEffect(plain) {
        if (plain) return@LaunchedEffect
        val parser = StreamingGfmParserSession()
        snapshotFlow { latest }.conflate().collect { (source, done) ->
            val body = withContext(Dispatchers.Default) { parser.caption(source, done) }
            rendered = body to (done && source == latest.first)
        }
    }
    if (plain) {
        val body = remember(text) { AnnotatedString(text) }
        // 首个标记出现在正文中途时，等待解析期间继续显示已发布的纯文字。
        SideEffect { rendered = body to false }
        return body to complete
    }
    return rendered
}

internal fun StreamingGfmParserSession.caption(source: String, complete: Boolean): AnnotatedString {
    val doc = parse(source, complete, MarkdownInlineStyle.Default.copy(linkColor = Color.Unspecified)).document
    val body = buildAnnotatedString { blocks(doc.blocks) }
    return if (complete && body.isBlank()) AnnotatedString(source) else body
}

// 悬浮字幕不接收触摸，不把聊天的链接回调带到其他应用上方。
private fun AnnotatedString.Builder.rich(text: AnnotatedString) {
    val start = length
    append(text.text)
    text.spanStyles.forEach { addStyle(it.item, start + it.start, start + it.end) }
    text.getLinkAnnotations(0, text.length).forEach {
        addStyle(SpanStyle(textDecoration = TextDecoration.Underline), start + it.start, start + it.end)
    }
}

private fun AnnotatedString.Builder.blocks(blocks: List<MarkdownBlock>) {
    blocks.forEachIndexed { i, block ->
        if (i > 0) append('\n')
        when (block) {
            is MarkdownHeading -> withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold, fontSize = 1.1.em)) {
                rich(block.text)
            }
            is MarkdownCode -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { rich(block.text) }
            is MarkdownTextBlock -> rich(block.text)
            is MarkdownMath -> append(block.latex)
            is MarkdownQuote -> { append("│ "); blocks(block.blocks) }
            is MarkdownAlert -> { append("! "); blocks(block.blocks) }
            is MarkdownRule -> append("───")
            is MarkdownList -> block.items.forEachIndexed { index, item ->
                if (index > 0) append('\n')
                append(when (item.checked) {
                    true -> "☑ "
                    false -> "☐ "
                    null -> item.number?.let { "$it. " } ?: "• "
                })
                blocks(item.blocks)
            }
            is MarkdownTable -> (listOf(block.header) + block.rows).forEachIndexed { row, cells ->
                if (row > 0) append('\n')
                cells.forEachIndexed { col, cell ->
                    if (col > 0) append(" · ")
                    rich(cell.text)
                }
            }
        }
    }
}
