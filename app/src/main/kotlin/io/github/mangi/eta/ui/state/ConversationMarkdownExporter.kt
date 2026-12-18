package io.github.mangi.eta.ui.state

import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.AgentFileReferencePromptCodec
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.SystemNoticeCode
import io.github.mangi.eta.ui.model.SystemNoticeMessageUi
import io.github.mangi.eta.ui.model.ThinkingMessageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import io.github.mangi.eta.ui.model.ToolSummaryMessageUi
import io.github.mangi.eta.ui.model.UserMessageUi
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 会话导出：把内存消息流投影为自持的 Markdown 文档。
 * 文案全部由调用方注入，保持可本地化、可纯 JVM 测试。
 */
internal object ConversationMarkdownExporter {

    data class Labels(
        val user: String,
        val assistant: String,
        val thinking: String,
        val toolLineFormat: String,
        val toolsLineFormat: String,
        val argumentsFormat: String,
        val resultFormat: String,
        val imagesFormat: String,
        val toolStatusRunning: String,
        val toolStatusSuccess: String,
        val toolStatusFailed: String,
        val toolStatusUnknown: String,
        val noticeStopped: String,
        val noticeEmptyResult: String,
        val noticeModelRetry: String,
        val noticeRuntimeFailed: String,
        val noticeInterrupted: String,
        val noticeContextCompaction: String = AppStrings.get(R.string.context_compaction, "上下文压缩"),
        val noticeGoalContinued: String = AppStrings.get(R.string.goal_notice_continued, "目标续跑"),
        val noticeBackgroundSubagentsReturned: String =
            AppStrings.get(R.string.subagent_notice_background_returned, "后台子代理结果已送回"),
    ) {
        fun toolStatus(status: ToolActivityStatusUi): String = when (status) {
            ToolActivityStatusUi.Running -> toolStatusRunning
            ToolActivityStatusUi.Success -> toolStatusSuccess
            ToolActivityStatusUi.Failed -> toolStatusFailed
            ToolActivityStatusUi.Unknown -> toolStatusUnknown
        }

        fun notice(code: SystemNoticeCode): String = when (code) {
            SystemNoticeCode.Stopped -> noticeStopped
            SystemNoticeCode.EmptyResult -> noticeEmptyResult
            SystemNoticeCode.ContextCompaction -> noticeContextCompaction
            SystemNoticeCode.GoalContinued -> noticeGoalContinued
            SystemNoticeCode.BackgroundSubagentsReturned -> noticeBackgroundSubagentsReturned
            SystemNoticeCode.ModelRetry -> noticeModelRetry
            SystemNoticeCode.RuntimeFailed -> noticeRuntimeFailed
            SystemNoticeCode.Interrupted -> noticeInterrupted
        }
    }

    fun export(
        title: String,
        messages: List<AgentChatMessageUi>,
        labels: Labels,
    ): String {
        val blocks = messages.mapNotNull { message -> message.toMarkdownBlock(labels) }
        return buildString {
            append("# ").append(title.replace('\n', ' ')).append('\n')
            blocks.forEach { block ->
                append('\n').append(block).append('\n')
            }
        }
    }

    fun defaultFileName(
        title: String,
        fallback: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): String {
        val sanitized = title
            .replace(WHITESPACE_RUNS, " ")
            .replace(FILENAME_UNSAFE_CHARS, "")
            .trim()
            .take(MAX_FILENAME_TITLE_CHARS)
            .trim()
            .ifBlank { fallback }
        val timestamp = SimpleDateFormat(FILENAME_TIMESTAMP_PATTERN, Locale.US).format(Date(nowMillis))
        return "MapleCode-$sanitized-$timestamp.md"
    }

    private fun AgentChatMessageUi.toMarkdownBlock(labels: Labels): String? = when (this) {
        is UserMessageUi -> buildString {
            append("## ").append(labels.user)
            val prompt = AgentFileReferencePromptCodec.parse(content)
            if (prompt.request.isNotBlank()) {
                append("\n\n").append(prompt.request)
            }
            prompt.references.forEach { reference ->
                append("\n\n- ").append(reference.absolutePath)
            }
            if (images.isNotEmpty()) {
                // 图片在消息里是 data URL，体积达 MB 级，导出只保留数量说明。
                append("\n\n_").append(labels.imagesFormat.format(images.size)).append('_')
            }
        }

        is AgentMessageUi -> content.takeIf { it.isNotBlank() }
            ?.let { "## ${labels.assistant}\n\n$it" }

        is ThinkingMessageUi -> content.takeIf { it.isNotBlank() }
            ?.let { "<details>\n<summary>${labels.thinking}</summary>\n\n$it\n\n</details>" }

        is ToolActivityMessageUi -> exportWidget(labels) ?: buildList {
            add(labels.toolLineFormat.format(toolName, labels.toolStatus(status)))
            if (toolName == io.github.mangi.eta.agent.question.UserQuestion.TOOL_NAME) {
                io.github.mangi.eta.agent.question.UserQuestionSnapshot.decode(command)?.request?.questions?.forEach { question ->
                    add(question.question)
                    question.options.forEach { option ->
                        add("- ${option.label}" + option.description.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty())
                    }
                }
            } else if (toolName != io.github.mangi.eta.agent.widget.InlineWidget.TOOL_NAME) {
                command?.takeIf { it.isNotBlank() }?.let(::add)
            }
            argumentsSummary.takeIf { it.isNotBlank() }
                ?.let { add(labels.argumentsFormat.format(it)) }
            resultSummary?.takeIf { it.isNotBlank() }
                ?.let { add(labels.resultFormat.format(it)) }
        }.toBlockquote()

        is ToolSummaryMessageUi -> listOf(labels.toolsLineFormat.format(tools.joinToString(", ")))
            .toBlockquote()

        is SystemNoticeMessageUi -> buildList {
            add(labels.notice(code))
            detail?.takeIf { it.isNotBlank() }?.let(::add)
        }.toBlockquote()

        else -> null
    }

    /** 交互图示导出为标题与完整 HTML 片段；代码块围栏比片段里最长的反引号串更长，不会被提前截断。 */
    private fun ToolActivityMessageUi.exportWidget(labels: Labels): String? {
        if (toolName != io.github.mangi.eta.agent.widget.InlineWidget.TOOL_NAME || status != ToolActivityStatusUi.Success) return null
        val widget = io.github.mangi.eta.agent.widget.InlineWidgetSnapshot.decode(command) ?: return null
        val longestTicks = Regex("`+").findAll(widget.code).maxOfOrNull { it.value.length } ?: 0
        val fence = "`".repeat(maxOf(3, longestTicks + 1))
        val header = listOf(labels.toolLineFormat.format(toolName, labels.toolStatus(status)), widget.title).toBlockquote()
        return "$header\n\n${fence}html\n${widget.code}\n$fence"
    }

    private fun List<String>.toBlockquote(): String =
        joinToString(separator = "\n\n")
            .lines()
            .joinToString(separator = "\n") { line -> if (line.isEmpty()) ">" else "> $line" }

    private fun String.format(vararg args: Any): String = String.format(Locale.ROOT, this, *args)

    private val FILENAME_UNSAFE_CHARS = Regex("[\\\\/:*?\"<>|\\p{C}]")
    private val WHITESPACE_RUNS = Regex("\\s+")
    private const val MAX_FILENAME_TITLE_CHARS = 40
    private const val FILENAME_TIMESTAMP_PATTERN = "yyyyMMdd-HHmm"
}
