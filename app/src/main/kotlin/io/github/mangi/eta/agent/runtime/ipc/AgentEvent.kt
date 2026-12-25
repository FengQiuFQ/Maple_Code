package io.github.mangi.eta.agent.runtime.ipc

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.toSafeLogToken
import io.github.mangi.eta.agent.model.format.AgentFileWriteProgress
import io.github.mangi.eta.agent.model.format.CitationSource
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.agent.runtime.GuiControlStatus

internal sealed interface AgentEvent {
    fun toLogLine(): String

    enum class AssistantBlockKind {
        TEXT,
        THINKING,
        TOOL_CALL,
    }

    data class GuiControlChanged(val status: GuiControlStatus) : AgentEvent {
        override fun toLogLine(): String = "gui_control_changed status=${status.wireValue}"
    }

    data class ContextCompaction(
        val operationId: String,
        val phase: String,
        val tokensBefore: Int? = null,
        val tokensAfter: Int? = null,
        val reasonCode: String = "",
        val usage: AgentTokenUsage? = null,
        val archiveId: String = "",
    ) : AgentEvent {
        val displayMessage: String get() = when (phase) {
            PHASE_STARTED -> RUNNING_DETAIL
            PHASE_COMPLETED -> if (archiveId.isNotBlank()) {
                AppStrings.get(
                    R.string.context_compaction_completed_archive,
                    "上下文已压缩（%1\$s），用量将在下一次模型响应后更新。",
                    archiveId,
                )
            } else {
                AppStrings.get(R.string.context_compaction_completed, "上下文已压缩，用量将在下一次模型响应后更新。")
            }
            else -> AppStrings.get(R.string.context_compaction_failed_kept, "上下文压缩失败，原始上下文已保留。")
        }
        override fun toLogLine(): String = buildString {
            append("context_compaction phase=").append(phase.toSafeLogToken())
            append(", before=").append(tokensBefore)
            append(", after=").append(tokensAfter)
            append(", code=").append(reasonCode.toSafeLogToken())
            if (archiveId.isNotBlank()) append(", archive_id=").append(archiveId.toSafeLogToken())
            usage?.let { u ->
                append(", in=").append(u.inputTokens)
                append(", cache=").append(u.cachedTokens)
                append(", cache_write=").append(u.cacheWriteTokens)
                append(", out=").append(u.outputTokens)
            }
        }

        companion object {
            const val PHASE_STARTED = "started"
            const val PHASE_COMPLETED = "completed"
            /** 进行中的展示文案；运行态由 [phase] 判定，不比较这段文字。 */
            val RUNNING_DETAIL: String
                get() = AppStrings.get(R.string.context_compaction_running, "正在压缩上下文…")
        }
    }

    data class RunStarted(
        val initialImages: Int,
        val initialImageBytes: Int,
        val toolCount: Int,
        val terminalTools: Boolean
    ) : AgentEvent {
        override fun toLogLine(): String =
            "run_started images=$initialImages, image_bytes=$initialImageBytes, tools=$toolCount, terminal=$terminalTools"
    }

    data class RoundStarted(
        val round: Int,
        val messageCount: Int
    ) : AgentEvent {
        override fun toLogLine(): String =
            "round_started round=$round, messages=$messageCount"
    }

    data class ModelRetryScheduled(
        val round: Int,
        val attempt: Int,
        val maxAttempts: Int,
        val delayMs: Int,
        val reasonCode: String,
        val reasonDetail: String = "",
    ) : AgentEvent {
        val errorDetail: String
            get() = reasonDetail.ifBlank {
                reasonCode.takeIf { it.isNotBlank() }?.let {
                    AppStrings.get(R.string.model_error_code, "错误码：%1\$s", it)
                }.orEmpty()
            }

        val displayMessage: String
            get() = AppStrings.get(
                R.string.model_retry_scheduled,
                "模型请求暂时中断，%1\$d 秒后重试（%2\$d/%3\$d）；此前工具结果已保留。",
                delayMs / 1000,
                attempt,
                maxAttempts,
            ) + errorDetail.takeIf { it.isNotBlank() }?.let { "\n\n$it" }.orEmpty()

        override fun toLogLine(): String =
            "model_retry_scheduled round=$round, attempt=$attempt, delay_ms=$delayMs, code=${reasonCode.toSafeLogToken()}"
    }

    data class ProviderRequestStarted(
        val round: Int
    ) : AgentEvent {
        override fun toLogLine(): String =
            "provider_request_started round=$round"
    }

    data class ProviderResponseStarted(
        val round: Int,
        val httpCode: Int
    ) : AgentEvent {
        override fun toLogLine(): String =
            "provider_response_started round=$round, http_code=$httpCode"
    }

    data class AssistantBlockStart(
        val round: Int,
        val kind: AssistantBlockKind,
        val index: Int,
        val blockId: String? = null,
        val name: String? = null,
        val startedAtEpochMs: Long? = null,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "assistant_block_start round=$round, kind=$kind, index=$index, " +
                "name=${name.toSafeLogToken()}"
    }

    data class AssistantBlockDelta(
        val round: Int,
        val kind: AssistantBlockKind,
        val index: Int,
        val deltaChars: Int,
        val delta: String,
        /** 写文件工具参数生成中的路径与行数（不含正文）；其他块与旧版本 Runtime 为 null。 */
        val writeProgress: AgentFileWriteProgress? = null,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "assistant_block_delta round=$round, kind=$kind, index=$index, chars=$deltaChars"
    }

    data class AssistantBlockEnd(
        val round: Int,
        val kind: AssistantBlockKind,
        val index: Int,
        val blockId: String? = null,
        val name: String? = null,
        val contentChars: Int,
        val replacementContent: String? = null,
        val elapsedMs: Long? = null,
        val sources: List<CitationSource> = emptyList(),
    ) : AgentEvent {
        override fun toLogLine(): String =
            "assistant_block_end round=$round, kind=$kind, index=$index, " +
                "name=${name.toSafeLogToken()}, chars=$contentChars" +
                if (sources.isNotEmpty()) ", sources=${sources.size}" else ""
    }

    data class AssistantReceived(
        val round: Int,
        val contentChars: Int,
        val reasoningContent: String,
        val toolNames: List<String>
    ) : AgentEvent {
        override fun toLogLine(): String =
            "assistant_received round=$round, content_chars=$contentChars, " +
                "reasoning_chars=${reasoningContent.length}, tool_count=${toolNames.size}, " +
                "tools=${toolNames.take(MAX_LOGGED_TOOL_NAMES).map { it.toSafeLogToken() }}"
    }

    data class UsageReceived(
        val round: Int,
        val usage: AgentTokenUsage,
        /** Provider usage for this request; [usage] remains the accumulated UI projection. */
        val requestUsage: AgentTokenUsage? = null,
        val requestModel: String? = null,
        val requestProvider: String? = null,
        val requestInputIncludesCache: Boolean? = null,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "usage_received round=$round, kind=${(usage.requestKind ?: AgentTokenUsage.REQUEST_KIND_CHAT).toSafeLogToken()}, " +
                "ctx=${usage.contextTokens}, in=${usage.inputTokens}, out=${usage.outputTokens}, " +
                "reasoning=${usage.reasoningTokens}, cache=${usage.cachedTokens}, cache_write=${usage.cacheWriteTokens}"
    }

    data class UserSupplementReceived(
        val index: Int,
        val text: String,
        val images: List<String> = emptyList(),
        val clientMessageId: String = "",
        val sentAtMillis: Long = 0L,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "user_supplement_received index=$index, chars=${text.length}"
    }

    /** 后台子代理结束，[count] 个结果作为第 [index] 条后台结果消息送回模型，下一轮从 [round] 开始。 */
    data class BackgroundSubagentsReturned(
        val round: Int,
        val index: Int,
        val count: Int,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "background_subagents_returned round=$round, index=$index, count=$count"
    }

    /** 目标仍在进行中，Runtime 在模型自然结束一轮后自动续跑；[turn] 是本次运行内的续跑序号。 */
    data class GoalContinued(
        val round: Int,
        val turn: Int,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "goal_continued round=$round, turn=$turn"
    }

    data class ToolStarted(
        val round: Int,
        val toolCallId: String,
        val name: String,
        val argsPreview: String,
        val command: String? = null,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "tool_started round=$round, name=${name.toSafeLogToken()}, " +
                "args_chars=${argsPreview.length}, command_chars=${command?.length ?: 0}"
    }

    data class ToolFinished(
        val round: Int,
        val toolCallId: String,
        val name: String,
        val resultSummary: String,
        val imageCount: Int,
        val imageBytes: Int,
        /** 可选：旧版本 Runtime 不发送，消费端缺省时回退到摘要文本判断。 */
        val success: Boolean? = null,
        val command: String? = null,
        val presentationJson: String? = null,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "tool_finished round=$round, name=${name.toSafeLogToken()}, " +
                "${resultSummary.toSafeResultLogFields()}, images=$imageCount, image_bytes=$imageBytes"
    }

    data class SubagentProgress(
        val round: Int,
        val toolCallId: String,
        val subagentId: String,
        val subagentType: String,
        val snapshotJson: String,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "subagent_progress round=$round, id=${subagentId.toSafeLogToken()}, " +
                "type=${subagentType.toSafeLogToken()}, chars=${snapshotJson.length}"
    }

    data class HostedToolStarted(
        val round: Int,
        val toolCallId: String,
        val name: String,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "hosted_tool_started round=$round, name=${name.toSafeLogToken()}"
    }

    data class HostedToolFinished(
        val round: Int,
        val toolCallId: String,
        val name: String,
        val success: Boolean,
    ) : AgentEvent {
        override fun toLogLine(): String =
            "hosted_tool_finished round=$round, name=${name.toSafeLogToken()}, success=$success"
    }

    data class ToolImagesAttached(
        val round: Int,
        val toolName: String,
        val imageCount: Int,
        val imageBytes: Int
    ) : AgentEvent {
        override fun toLogLine(): String =
            "tool_images_attached round=$round, name=${toolName.toSafeLogToken()}, " +
                "images=$imageCount, image_bytes=$imageBytes"
    }

    data class RunFinished(
        val round: Int,
        val contentChars: Int
    ) : AgentEvent {
        override fun toLogLine(): String =
            "run_finished round=$round, content_chars=$contentChars"
    }

    data class RunFailed(
        val reason: String
    ) : AgentEvent {
        override fun toLogLine(): String =
            "run_failed reason_chars=${reason.length}"
    }
}

private const val MAX_LOGGED_TOOL_NAMES = 8
private const val RESULT_CODE_MARKER = "code="

/** 摘要字段分隔符：旧格式用逗号，人文化摘要用间隔号。 */
private val RESULT_FIELD_SEPARATORS = listOf(", ", " · ")

private fun String.toSafeResultLogFields(): String = buildString {
    append("summary_chars=").append(this@toSafeResultLogFields.length)
    extractResultCode()?.let { resultCode ->
        append(", code=").append(resultCode.toSafeLogToken())
    }
}

private fun String.extractResultCode(): String? {
    val fieldStart = when {
        startsWith(RESULT_CODE_MARKER) -> 0
        else -> RESULT_FIELD_SEPARATORS
            .mapNotNull { separator ->
                indexOf(separator + RESULT_CODE_MARKER)
                    .takeIf { it >= 0 }
                    ?.plus(separator.length)
            }
            .minOrNull() ?: return null
    }
    val valueStart = fieldStart + RESULT_CODE_MARKER.length
    val valueEnd = RESULT_FIELD_SEPARATORS
        .mapNotNull { separator ->
            indexOf(separator, startIndex = valueStart).takeIf { it >= 0 }
        }
        .minOrNull() ?: length
    return substring(valueStart, valueEnd)
}
