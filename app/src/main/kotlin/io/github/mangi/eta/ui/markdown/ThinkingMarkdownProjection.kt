package io.github.mangi.eta.ui.markdown

import java.text.BreakIterator
import java.util.Locale

/** 只整理显示文本；按句子边界排版，不把 SSE 分片当成句子，也不改模型上下文。 */
internal object ThinkingMarkdownProjection {
    private val fenceStart = Regex("^(`{3,}|~{3,}).*")
    private val structuredLine = Regex("^(?:#{1,6}\\s|[-+*]\\s|\\d+[.)]\\s|>|\\||(?:[-_*]\\s*){3,}$)")

    fun format(source: String): String {
        if (source.isBlank()) return source
        var fence: String? = null
        var displayMath = false
        val sentences = BreakIterator.getSentenceInstance(Locale.ROOT)
        return buildList {
            source.splitToSequence('\n').forEach { line ->
                val trimmed = line.trim()
                val marker = fenceStart.matchEntire(trimmed)?.groupValues?.get(1)
                if (marker != null) {
                    val open = fence
                    if (open == null) fence = marker
                    else if (marker.first() == open.first() && marker.length >= open.length &&
                        trimmed.drop(marker.length).isBlank()
                    ) fence = null
                    add(line)
                } else if (fence != null || trimmed.isBlank()) {
                    add(line)
                } else if (trimmed == "$$" || trimmed == "\\[" || trimmed == "\\]") {
                    displayMath = !displayMath
                    add(line)
                } else if (displayMath || line.first().isWhitespace() || structuredLine.containsMatchIn(trimmed) ||
                    trimmed.startsWith("$$")
                ) {
                    add(line)
                } else if ('`' in line || "](" in line || '$' in line) {
                    // 行内代码、链接与公式不能被句号拆开。
                    add("- $trimmed")
                } else {
                    sentences.setText(trimmed)
                    var start = sentences.first()
                    var end = sentences.next()
                    while (end != BreakIterator.DONE) {
                        trimmed.substring(start, end).trim().takeIf(String::isNotEmpty)?.let { add("- $it") }
                        start = end
                        end = sentences.next()
                    }
                }
            }
        }.joinToString("\n")
    }
}
