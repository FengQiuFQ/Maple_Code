package io.github.mangi.eta.ui.state

import android.os.SystemClock
import io.github.mangi.eta.agent.model.format.CitationFormatter
import io.github.mangi.eta.agent.model.format.CitationSource
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.agent.subagent.AgentSubagentToolCatalog
import io.github.mangi.eta.agent.subagent.SubagentActivitySnapshot
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.MessageSourceUi
import io.github.mangi.eta.ui.model.SystemNoticeCode
import io.github.mangi.eta.ui.model.SystemNoticeMessageUi
import io.github.mangi.eta.ui.model.ThinkingMessageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.TokenUsageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import io.github.mangi.eta.ui.model.ToolPreparationUi
import io.github.mangi.eta.ui.model.UserMessageUi
import io.github.mangi.eta.ui.model.pluginToolPresentation
import io.github.mangi.eta.agent.question.UserQuestion
import io.github.mangi.eta.agent.question.UserQuestionSnapshot

internal class AgentRunMessageProjector(
    private val nowElapsedRealtime: () -> Long = { SystemClock.elapsedRealtime() },
) {
    private val thinkingStartedAt = mutableMapOf<String, Long>()
    // 连续增量沿用已完成块切换的列表；列表身份变化时重新核对，兼容恢复与交错事件。
    private var visibleMessages: List<AgentChatMessageUi>? = null
    private var visibleRunId: String? = null
    private var visibleRound = -1
    private var visibleKind: AgentEvent.AssistantBlockKind? = null
    private var visibleIndex = -1
    // 还有进行中重试提示的运行；流式增量很密，只有在这里的运行才去核对提示是否该收起。
    private val pendingRetryRuns = mutableSetOf<String>()

    /**
     * App 与系统助手浮层共用的事件到消息投影。无可见变化的事件原样返回同一列表，
     * 调用方据此跳过保存与时间戳更新；补充输入的插入位置与持久化由调用方决定，这里不处理。
     */
    fun applyEvent(
        runId: String,
        event: AgentEvent,
        messages: List<AgentChatMessageUi>,
        replayEpochMs: Long? = null,
    ): List<AgentChatMessageUi> {
        val projected = projectEvent(runId, event, messages, replayEpochMs)
        if (runId !in pendingRetryRuns) return projected
        // 重试后的请求拿到正常响应或开始产出、或整个运行结束：收起重试提示。
        return when (event) {
            is AgentEvent.RunFinished, is AgentEvent.RunFailed -> resolveModelRetry(runId, projected) { true }
            else -> event.retrySucceededRound()?.let { round ->
                resolveModelRetry(runId, projected) { noticeRound -> noticeRound < round }
            } ?: projected
        }
    }

    private fun projectEvent(
        runId: String,
        event: AgentEvent,
        messages: List<AgentChatMessageUi>,
        replayEpochMs: Long?,
    ): List<AgentChatMessageUi> = when (event) {
        is AgentEvent.GuiControlChanged -> messages
        is AgentEvent.AssistantBlockStart ->
            startAssistantBlock(runId, event, messages, replayEpochMs = replayEpochMs)
        is AgentEvent.AssistantBlockDelta -> when (event.kind) {
            AgentEvent.AssistantBlockKind.TEXT ->
                appendTextDelta(runId, event.round, event.index, event.delta, messages)
            AgentEvent.AssistantBlockKind.THINKING ->
                appendReasoningDelta(
                    runId,
                    event.round,
                    event.index,
                    event.delta,
                    messages,
                    // 回放历史事件时“现在”不是文字到达的时刻，沿用记录的开始时间，结束时以 Runtime 用时为准。
                    restartTimerOnFirstText = replayEpochMs == null,
                )
            AgentEvent.AssistantBlockKind.TOOL_CALL -> {
                val prepared = prepareTool(runId, event.round, event.index, messages)
                val target = prepared.indexOfLast { it.id == preparationId(runId, event.round, event.index) }
                val message = prepared[target] as ToolActivityMessageUi
                val preparation = requireNotNull(message.preparation)
                prepared.replacing(target, message.copy(
                    preparation = preparation.copy(
                        receivedChars = preparation.receivedChars + event.deltaChars.coerceAtLeast(0),
                    ),
                    writeProgress = event.writeProgress ?: message.writeProgress,
                ))
            }
        }
        is AgentEvent.AssistantBlockEnd -> when (event.kind) {
            AgentEvent.AssistantBlockKind.TEXT ->
                finalizeTextBlock(runId, event.round, event.index, event.replacementContent, messages, event.sources)
            AgentEvent.AssistantBlockKind.THINKING ->
                finalizeThinkingBlock(
                    runId = runId,
                    round = event.round,
                    index = event.index,
                    replacementContent = event.replacementContent,
                    messages = messages,
                    elapsedMs = event.elapsedMs,
                ).let { finalized ->
                    if (finalized.lastOrNull()?.id == thinkingMessageId(runId, event.round, event.index)) {
                        prepareTool(runId, event.round, -1, finalized)
                    } else finalized
                }
            AgentEvent.AssistantBlockKind.TOOL_CALL -> prepareTool(
                runId, event.round, event.index, messages, event.blockId, event.name,
                receivedChars = event.contentChars.toLong(),
            )
        }
        is AgentEvent.UsageReceived -> attachUsage(runId, event.round, event.usage.toUi(), messages)
        is AgentEvent.ToolStarted ->
            startTool(runId, event, finalizeTextRound(runId, event.round, finalizeThinkingRound(runId, event.round, messages)))
        is AgentEvent.ToolFinished -> finishTool(runId, event, messages)
        is AgentEvent.SubagentProgress -> updateSubagentProgress(runId, event, messages)
        is AgentEvent.HostedToolStarted ->
            startHostedTool(runId, event, finalizeTextRound(runId, event.round, finalizeThinkingRound(runId, event.round, messages)))
        is AgentEvent.HostedToolFinished -> finishHostedTool(runId, event, messages)
        is AgentEvent.ContextCompaction -> {
            val id = "assistant-$runId-compaction-${event.operationId}"
            withoutPreparations(runId, messages).filterNot { it.id == id } + SystemNoticeMessageUi(
                id = id,
                code = SystemNoticeCode.ContextCompaction,
                detail = event.displayMessage,
                contextTokens = event.tokensAfter,
                running = event.phase == AgentEvent.ContextCompaction.PHASE_STARTED,
                usage = event.usage?.takeUnless { it.isEmpty }?.toUi()?.copy(
                    requestKind = AgentTokenUsage.REQUEST_KIND_COMPACTION,
                ),
                archiveId = event.archiveId,
                tokensBefore = event.tokensBefore,
            )
        }
        is AgentEvent.BackgroundSubagentsReturned -> {
            // 后台子代理的结果送回模型、运行继续：放一个分隔标记，回放时同一条结果消息只插入一次。
            val id = backgroundReturnNoticeId(runId, event.index, event.count)
            if (messages.any { it.id == id }) messages
            else messages + SystemNoticeMessageUi(id = id, code = SystemNoticeCode.BackgroundSubagentsReturned)
        }
        is AgentEvent.GoalContinued -> {
            // 目标未完成、运行自动继续：在两轮之间放一个分隔标记，回放时同一续跑轮次只插入一次。
            val id = goalContinuationNoticeId(runId, event.turn)
            if (messages.any { it.id == id }) messages
            else messages + SystemNoticeMessageUi(id = id, code = SystemNoticeCode.GoalContinued)
        }
        is AgentEvent.ModelRetryScheduled -> scheduleModelRetry(runId, event, messages)
        is AgentEvent.RunFailed -> failRunningTools(event.reason, finalizeText(runId, finalizeThinking(runId, messages)))
        is AgentEvent.AssistantReceived -> if (event.reasoningContent.isBlank()) messages else {
            ensureCompletedThinking(runId, event.round, event.reasoningContent, messages)
        }
        is AgentEvent.RunFinished -> finalizeText(runId, finalizeThinking(runId, withoutPreparations(runId, messages)))
        is AgentEvent.UserSupplementReceived,
        is AgentEvent.RunStarted,
        is AgentEvent.ProviderRequestStarted,
        is AgentEvent.ProviderResponseStarted,
        is AgentEvent.ToolImagesAttached,
        is AgentEvent.RoundStarted,
        -> messages
    }

    /**
     * 只补充 token 用量，不触碰 isStreaming：用量事件紧跟文本块结束，
     * 改回流式会让渲染在流式/静态视图间反复切换并整段重渲染。
     */
    private fun attachUsage(
        runId: String,
        round: Int,
        usage: TokenUsageUi,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> {
        if (usage.isEmpty) return messages
        val targetIndex = messages.indexOfLast { message ->
            message is AgentMessageUi && isAssistantMessageForRound(message.id, runId, round)
        }
        if (targetIndex < 0) return messages
        val turnStartIndex = messages.indexOfLast { message ->
            message is UserMessageUi ||
                (message is SystemNoticeMessageUi && message.code == SystemNoticeCode.ModelRetry && message.id.startsWith("assistant-$runId-retry-"))
        }
        val target = messages[targetIndex] as AgentMessageUi
        var next = if (target.usage == usage) null else messages.toMutableList().apply {
            set(targetIndex, target.copy(usage = usage))
        }
        for (index in (turnStartIndex + 1) until targetIndex) {
            val message = messages[index]
            if (message is AgentMessageUi && isAssistantMessageForRun(message.id, runId) && message.usage != null) {
                val updated = next ?: messages.toMutableList().also { next = it }
                updated[index] = message.copy(usage = null)
            }
        }
        return next ?: messages
    }

    /** 回放从该 run 的空轨迹重建；仅重排有回放事件的补充输入，旧 handoff 独有的输入必须保留。 */
    fun resetForReplay(
        runId: String,
        messages: List<AgentChatMessageUi>,
        replaySupplementIndexes: Set<Int> = emptySet(),
        replayQuestionCallIds: Set<String> = emptySet(),
    ): List<AgentChatMessageUi> {
        if (runId.isBlank()) return messages
        clearRun(runId)
        val replaySupplementIds = replaySupplementIndexes.mapTo(mutableSetOf()) { index ->
            AgentPendingResultRecovery.supplementMessageId(runId, index)
        }
        val replayQuestionIds = replayQuestionCallIds.mapTo(mutableSetOf()) { UserQuestion.answerMessageId(runId, it) }
        return messages.filterNot { message ->
            when (message) {
                is AgentMessageUi -> isAssistantMessageForRun(message.id, runId)
                is ThinkingMessageUi -> message.id.startsWith("$runId-thinking-")
                is ToolActivityMessageUi -> message.id.startsWith("$runId-tool-")
                is SystemNoticeMessageUi ->
                    isAssistantMessageForRun(message.id, runId) || message.id == "interrupted-$runId"
                is UserMessageUi -> message.id in replaySupplementIds || message.id in replayQuestionIds
                else -> false
            }
        }
    }

    fun finishContextCompaction(
        runId: String,
        messages: List<AgentChatMessageUi>,
        detail: String,
    ): List<AgentChatMessageUi> = messages.mapChanged { message ->
        if (message is SystemNoticeMessageUi && message.code == SystemNoticeCode.ContextCompaction &&
            message.id.startsWith("assistant-$runId-compaction-") && message.running) {
            message.copy(detail = detail, running = false)
        } else message
    }

    fun scheduleModelRetry(
        runId: String,
        event: AgentEvent.ModelRetryScheduled,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> {
        val finalized = finalizeTextRound(
            runId, event.round, finalizeThinkingRound(runId, event.round, withoutPreparations(runId, messages)),
        )
        val noticeId = "assistant-$runId-retry-${event.round}"
        val existing = finalized.firstOrNull { it.id == noticeId } as? SystemNoticeMessageUi
        val notice = SystemNoticeMessageUi(
            id = noticeId,
            code = SystemNoticeCode.ModelRetry,
            detail = event.displayMessage,
            running = true,
            retryAttempt = event.attempt,
            retryMaxAttempts = event.maxAttempts,
            retryErrorDetail = event.errorDetail,
            // 同一次重试的重复事件沿用已有的倒计时终点，不让倒计时重新开始。
            retryAtElapsedMs = existing
                ?.takeIf { it.running && it.retryAttempt == event.attempt }
                ?.retryAtElapsedMs
                ?: (nowElapsedRealtime() + event.delayMs),
        )
        // 新的一次重试接替之前的提示：同一时刻只显示一个。
        val superseded = resolveModelRetry(runId, finalized) { noticeRound -> noticeRound != event.round }
        pendingRetryRuns += runId
        return superseded.filterNot { it.id == noticeId } + notice
    }

    /**
     * 收起本次运行里满足条件的进行中重试提示。条目本身留在列表里（不显示）：
     * 终态补全依赖“最后一次重试”之后的位置，不能覆盖失败尝试留下的半截输出。
     */
    private inline fun resolveModelRetry(
        runId: String,
        messages: List<AgentChatMessageUi>,
        shouldResolve: (noticeRound: Int) -> Boolean,
    ): List<AgentChatMessageUi> {
        val prefix = "assistant-$runId-retry-"
        var stillPending = false
        val next = messages.mapChanged { message ->
            if (message is SystemNoticeMessageUi && message.running &&
                message.code == SystemNoticeCode.ModelRetry && message.id.startsWith(prefix)
            ) {
                val noticeRound = message.id.removePrefix(prefix).toIntOrNull()
                if (noticeRound == null || shouldResolve(noticeRound)) {
                    message.copy(running = false)
                } else {
                    stillPending = true
                    message
                }
            } else {
                message
            }
        }
        if (!stillPending) pendingRetryRuns -= runId
        return next
    }

    fun startAssistantBlock(
        runId: String,
        event: AgentEvent.AssistantBlockStart,
        messages: List<AgentChatMessageUi>,
        replayEpochMs: Long? = null,
    ): List<AgentChatMessageUi> {
        if (event.kind == AgentEvent.AssistantBlockKind.TOOL_CALL) {
            return prepareTool(runId, event.round, event.index, messages, event.blockId, event.name,
                startedAtEpochMs = event.startedAtEpochMs, replayEpochMs = replayEpochMs)
        }
        val visible = withoutPreparations(runId, messages, genericOnly = true)
        if (event.kind == AgentEvent.AssistantBlockKind.THINKING) {
            val thinkingId = thinkingMessageId(runId, event.round, event.index)
            recordThinkingStart(
                thinkingId = thinkingId,
                startedAtEpochMs = event.startedAtEpochMs,
                replayEpochMs = replayEpochMs,
            )
            val transitioned = transitionVisibleBlock(
                runId = runId,
                round = event.round,
                kind = event.kind,
                index = event.index,
                messages = visible,
            )
            // 思考块一开始就出现“思考中”：加密推理整段没有文字增量，不能等第一段文字才显示。
            if (transitioned.any { it.id == thinkingId }) return transitioned
            return rememberVisibleBlock(runId, event.round, event.kind, event.index, transitioned + ThinkingMessageUi(
                id = thinkingId,
                content = "",
                isStreaming = true,
                elapsedSeconds = elapsedSeconds(thinkingId),
                collapsed = false,
                startedAtElapsedMs = thinkingStartedAt[thinkingId],
            ))
        }
        return transitionVisibleBlock(
            runId = runId,
            round = event.round,
            kind = event.kind,
            index = event.index,
            messages = visible,
        )
    }

    private fun preparationId(runId: String, round: Int, index: Int): String =
        "$runId-tool-preparing-$round-$index"

    private fun prepareTool(
        runId: String,
        round: Int,
        index: Int,
        messages: List<AgentChatMessageUi>,
        callId: String? = null,
        name: String? = null,
        receivedChars: Long = 0,
        startedAtEpochMs: Long? = null,
        replayEpochMs: Long? = null,
    ): List<AgentChatMessageUi> {
        if (callId != null && messages.any { it.id == toolActivityMessageId(runId, round, callId) }) return messages
        val id = preparationId(runId, round, index)
        val target = messages.indexOfLast { it.id == id }.takeIf { it >= 0 }
            ?: messages.indexOfLast { it.id == preparationId(runId, round, -1) }
        val previous = messages.getOrNull(target) as? ToolActivityMessageUi
        val old = previous?.preparation
        val startedAt = old?.startedAtElapsedMs ?: (nowElapsedRealtime() -
            if (startedAtEpochMs != null && replayEpochMs != null) (replayEpochMs - startedAtEpochMs).coerceAtLeast(0) else 0)
        val message = ToolActivityMessageUi(
            id = id,
            toolName = name?.takeIf(String::isNotBlank) ?: previous?.toolName.orEmpty(),
            status = ToolActivityStatusUi.Running,
            argumentsSummary = "",
            preparation = ToolPreparationUi(index, callId ?: old?.callId,
                maxOf(receivedChars, old?.receivedChars ?: 0), startedAt),
            writeProgress = previous?.writeProgress,
            // 通用占位（块序号 -1）换成具体工具块时也保持同一条目身份。
            slotId = previous?.let { it.slotId ?: it.id.takeIf { previousId -> previousId != id } },
        )
        return if (target >= 0) messages.replacing(target, message) else messages + message
    }

    private fun withoutPreparations(
        runId: String?,
        messages: List<AgentChatMessageUi>,
        genericOnly: Boolean = false,
    ): List<AgentChatMessageUi> {
        // 已投影的可见块没有通用占位；连续文字增量沿用现有缓存，不再扫描整段历史。
        if (genericOnly && messages === visibleMessages && visibleRunId == runId) return messages
        fun pending(message: AgentChatMessageUi): Boolean = message is ToolActivityMessageUi &&
            message.preparation != null && (runId == null || message.id.startsWith("$runId-tool-preparing-")) &&
            (!genericOnly || message.preparation.blockIndex == -1)
        return if (messages.any(::pending)) messages.filterNot(::pending) else messages
    }

    /** 多段正文属于同一轮回答；工具、推理及其他轮次均不投影到屏幕。 */
    fun captionText(runId: String, round: Int, messages: List<AgentChatMessageUi>): String {
        val prefix = "${assistantMessagePrefix(runId)}$round"
        return messages.asSequence().filterIsInstance<AgentMessageUi>()
            .filter { it.id == prefix || it.id.startsWith("$prefix-") }
            .filter { it.content.isNotEmpty() }.joinToString("\n") { it.content }
    }

    fun appendTextDelta(
        runId: String,
        round: Int,
        index: Int,
        delta: String,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> {
        if (delta.isEmpty()) return messages

        val transitioned = transitionVisibleBlock(
            runId = runId,
            round = round,
            kind = AgentEvent.AssistantBlockKind.TEXT,
            index = index,
            messages = withoutPreparations(runId, messages, genericOnly = true),
        )
        val assistantId = assistantMessageId(runId, round, index)
        val targetIndex = transitioned.indexOfLast { it is AgentMessageUi && it.id == assistantId }
        val next = if (targetIndex >= 0) {
            val message = transitioned[targetIndex] as AgentMessageUi
            transitioned.replacing(targetIndex, message.copy(
                content = message.content + delta,
                isStreaming = true,
                renderMarkdown = false,
            ))
        } else transitioned + AgentMessageUi(
            id = assistantId,
            content = delta,
            isStreaming = true,
            renderMarkdown = false,
        )
        return rememberVisibleBlock(runId, round, AgentEvent.AssistantBlockKind.TEXT, index, next)
    }

    fun appendReasoningDelta(
        runId: String,
        round: Int,
        index: Int,
        delta: String,
        messages: List<AgentChatMessageUi>,
        restartTimerOnFirstText: Boolean = true,
    ): List<AgentChatMessageUi> {
        if (delta.isEmpty()) return messages

        val transitioned = transitionVisibleBlock(
            runId = runId,
            round = round,
            kind = AgentEvent.AssistantBlockKind.THINKING,
            index = index,
            messages = withoutPreparations(runId, messages, genericOnly = true),
        )
        val thinkingId = thinkingMessageId(runId, round, index)
        val targetIndex = transitioned.indexOfLast { it is ThinkingMessageUi && it.id == thinkingId }
        // 思考链出现：占位的“思考中”行此前一直没有文字，计时从第一段思考文字重新开始，
        // 与 Runtime 的思考用时、输出速度口径一致（加密推理没有文字，不受影响）。
        if (restartTimerOnFirstText &&
            targetIndex >= 0 &&
            (transitioned[targetIndex] as ThinkingMessageUi).let { it.isStreaming && it.content.isEmpty() }
        ) {
            thinkingStartedAt[thinkingId] = nowElapsedRealtime()
        }
        val elapsedSeconds = elapsedSeconds(thinkingId)
        val next = if (targetIndex >= 0) {
            val message = transitioned[targetIndex] as ThinkingMessageUi
            transitioned.replacing(targetIndex, message.copy(
                content = message.content + delta,
                isStreaming = true,
                elapsedSeconds = elapsedSeconds,
                collapsed = false,
                startedAtElapsedMs = thinkingStartedAt[thinkingId],
            ))
        } else transitioned + ThinkingMessageUi(
            id = thinkingId,
            content = delta,
            isStreaming = true,
            elapsedSeconds = elapsedSeconds,
            collapsed = false,
            startedAtElapsedMs = thinkingStartedAt[thinkingId],
        )
        return rememberVisibleBlock(runId, round, AgentEvent.AssistantBlockKind.THINKING, index, next)
    }

    fun ensureCompletedThinking(
        runId: String,
        round: Int,
        content: String,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> {
        val roundThinking = messages.filter {
            it is ThinkingMessageUi && isThinkingMessageForRound(it.id, runId, round)
        }
        if (roundThinking.isNotEmpty()) {
            val finalized = finalizeThinkingRound(runId, round, messages)
            // 只开过占位块、全程没有文字增量时，用最终回复携带的推理文字补上。
            if (roundThinking.any { (it as ThinkingMessageUi).content.isNotBlank() }) return finalized
            val targetId = roundThinking.last().id
            return finalized.mapChanged { message ->
                if (message is ThinkingMessageUi && message.id == targetId) message.copy(content = content) else message
            }
        }

        val thinkingId = thinkingFallbackMessageId(runId, round)
        return messages.insertBeforeFirstAssistant(
            runId = runId,
            round = round,
            message = ThinkingMessageUi(
                id = thinkingId,
                content = content,
                isStreaming = false,
                elapsedSeconds = 0,
                collapsed = true,
            )
        )
    }

    fun finalizeThinking(runId: String, messages: List<AgentChatMessageUi>): List<AgentChatMessageUi> {
        if (messages.none { it is ThinkingMessageUi && it.isStreaming && it.id.startsWith("$runId-thinking-") }) {
            return messages
        }
        return messages.mapChanged { message ->
            if (message is ThinkingMessageUi && message.isStreaming && message.id.startsWith("$runId-thinking-")) {
                message.finished()
            } else {
                message
            }
        }
    }

    /** 终态不依赖各块结束事件全部到齐；缺少工具结果时只能标为未知，不能推断执行成功。 */
    fun finalizeRun(runId: String, messages: List<AgentChatMessageUi>): List<AgentChatMessageUi> {
        val finalized = finalizeText(runId, finalizeThinking(runId, withoutPreparations(runId, messages))).mapChanged { message ->
            if (
                message is ToolActivityMessageUi &&
                message.id.startsWith("$runId-tool-") &&
                message.status == ToolActivityStatusUi.Running
            ) {
                message.copy(status = ToolActivityStatusUi.Unknown)
            } else {
                message
            }
        }
        // 运行结束后不再有待发的重试：成功时提示收起，失败时由失败提示说明原因。
        return resolveModelRetry(runId, finalized) { true }
    }

    fun finalizeThinkingRound(
        runId: String,
        round: Int,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> {
        if (messages.none { it is ThinkingMessageUi && it.isStreaming && isThinkingMessageForRound(it.id, runId, round) }) {
            return messages
        }
        return messages.mapChanged { message ->
            if (message is ThinkingMessageUi && message.isStreaming && isThinkingMessageForRound(message.id, runId, round)) {
                message.finished()
            } else {
                message
            }
        }
    }

    fun finalizeThinkingBlock(
        runId: String,
        round: Int,
        index: Int,
        replacementContent: String?,
        messages: List<AgentChatMessageUi>,
        elapsedMs: Long? = null,
    ): List<AgentChatMessageUi> {
        val thinkingId = thinkingMessageId(runId, round, index)
        var changed = false
        val next = messages.mapChanged { message ->
            if (message is ThinkingMessageUi && message.id == thinkingId) {
                val updated = if (message.isStreaming) {
                    message.finished(replacementContent, elapsedMs)
                } else {
                    thinkingStartedAt.remove(thinkingId)
                    val nextContent = replacementContent ?: message.content
                    val nextElapsed = elapsedMs
                        ?.let { (it / 1000L).toInt().coerceAtLeast(0) }
                        ?: message.elapsedSeconds
                    if (nextContent != message.content || nextElapsed != message.elapsedSeconds) {
                        message.copy(content = nextContent, elapsedSeconds = nextElapsed)
                    } else {
                        message
                    }
                }
                if (updated !== message) changed = true
                updated
            } else {
                message
            }
        }
        // 按请求参数开出的思考块：不到一秒就结束且没有任何文字，说明模型没有思考，直接移除，
        // 不留下一条空的“已思考”。
        val settled = next.firstOrNull { it.id == thinkingId } as? ThinkingMessageUi
        if (settled != null && !settled.isStreaming && settled.content.isBlank() && (settled.elapsedSeconds ?: 0) == 0) {
            return next.filterNot { it.id == thinkingId }
        }
        return if (changed) next else messages
    }

    fun finalizeText(
        runId: String,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> =
        messages.mapChanged { message ->
            if (message is AgentMessageUi && isAssistantMessageForRun(message.id, runId)) {
                message.finished()
            } else {
                message
            }
        }

    fun finalizeTextRound(
        runId: String,
        round: Int,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> {
        // 定稿时裁掉尾部空白：模型输出常以换行收尾，Markdown 渲染会把每个尾部
        // 换行节点变成一段固定间距，在正文与后续工具卡片之间形成莫名的空行。
        return messages.mapChanged { message ->
            if (message is AgentMessageUi && isAssistantMessageForRound(message.id, runId, round)) {
                message.finished()
            } else {
                message
            }
        }
    }

    fun finalizeTextBlock(
        runId: String,
        round: Int,
        index: Int,
        replacementContent: String?,
        messages: List<AgentChatMessageUi>,
        sources: List<CitationSource> = emptyList(),
    ): List<AgentChatMessageUi> {
        val assistantId = assistantMessageId(runId, round, index)
        return messages.mapChanged { message ->
            if (message is AgentMessageUi && message.id == assistantId) {
                val mergedSources = if (sources.isEmpty()) {
                    message.sources
                } else {
                    CitationFormatter.merge(
                        message.sources.map { CitationSource(it.url, it.title) },
                        sources,
                    ).map { MessageSourceUi(url = it.url, title = it.title) }
                }
                message.copy(
                    content = replacementContent?.trimEnd() ?: message.content.trimEnd(),
                    isStreaming = false,
                    renderMarkdown = true,
                    sources = mergedSources,
                )
            } else {
                message
            }
        }
    }

    fun startTool(
        runId: String,
        event: AgentEvent.ToolStarted,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> {
        // 工具执行发生在对应 assistant 工具块完整返回之后；此时直接追加即可保留
        // 工具前说明、工具活动与下一轮结果的真实时间顺序。
        val message = ToolActivityMessageUi(
            id = toolActivityMessageId(runId, event.round, event.toolCallId),
            toolName = event.name,
            status = ToolActivityStatusUi.Running,
            argumentsSummary = event.argsPreview,
            command = event.command,
        )
        val visible = withoutPreparations(runId, messages, genericOnly = true)
        if (visible.any { it.id == message.id }) return visible
        val pending = visible.indexOfFirst { it is ToolActivityMessageUi &&
            it.id.startsWith("$runId-tool-preparing-${event.round}-") &&
            it.preparation?.let { preparation ->
                if (preparation.callId != null) preparation.callId == event.toolCallId else it.toolName == event.name
            } == true }
        if (pending < 0) return visible + message
        // 接替参数准备占位：沿用它的条目身份与写入进度，工具行在原位继续过渡。
        val placeholder = visible[pending] as ToolActivityMessageUi
        return visible.replacing(pending, message.copy(
            writeProgress = placeholder.writeProgress,
            slotId = placeholder.slotId ?: placeholder.id,
        ))
    }

    fun finishTool(
        runId: String,
        event: AgentEvent.ToolFinished,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> {
        val targetId = toolActivityMessageId(runId, event.round, event.toolCallId)
        // success 字段优先；旧版本 Runtime/归档事件缺省时回退到摘要文本判断
        val status = when (event.success) {
            true -> ToolActivityStatusUi.Success
            false -> ToolActivityStatusUi.Failed
            null -> if (event.resultSummary.contains("ok=false", ignoreCase = true)) {
                ToolActivityStatusUi.Failed
            } else {
                ToolActivityStatusUi.Success
            }
        }
        val targetIndex = messages.indexOfLast { it is ToolActivityMessageUi && it.id == targetId }
        if (targetIndex < 0) return messages

        val message = messages[targetIndex] as ToolActivityMessageUi
        val nextCommand = if (message.toolName == AgentSubagentToolCatalog.TOOL_NAME) {
            val incoming = event.command
            when {
                incoming == null -> message.command
                SubagentActivitySnapshot.decode(incoming) != null -> incoming
                else -> message.command
            }
        } else {
            event.command ?: message.command
        }
        val updated = messages.replacing(targetIndex, message.copy(
            status = status,
            command = nextCommand,
            resultSummary = event.resultSummary,
            imageCount = event.imageCount,
            presentationJson = event.presentationJson?.takeIf { raw ->
                event.name == message.toolName &&
                    pluginToolPresentation(raw, message.toolName, event.toolCallId) != null
            },
        ))
        if (event.name == UserQuestion.TOOL_NAME && status == ToolActivityStatusUi.Success) {
            val snapshot = UserQuestionSnapshot.decode(nextCommand) ?: return updated
            val answer = snapshot.answer ?: return updated
            val answerId = UserQuestion.answerMessageId(runId, event.toolCallId)
            if (updated.any { it.id == answerId }) return updated
            return updated.toMutableList().apply {
                add(targetIndex + 1, UserMessageUi(id = answerId, content = answer.message, sentAtMillis = snapshot.answeredAtMillis))
            }
        }
        return updated
    }

    fun updateSubagentProgress(
        runId: String,
        event: AgentEvent.SubagentProgress,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> {
        val targetId = toolActivityMessageId(runId, event.round, event.toolCallId)
        val targetIndex = messages.indexOfLast { it is ToolActivityMessageUi && it.id == targetId }
        if (targetIndex < 0) return messages
        val target = messages[targetIndex] as? ToolActivityMessageUi ?: return messages
        // 忽略终态后迟到进度、重复进度与损坏快照，避免把正常详情覆盖回退态。
        // 转到后台的子代理例外：父级调用已经返回，卡片按快照继续更新，直到子代理自己结束。
        if (target.status != ToolActivityStatusUi.Running && !target.isBackgroundSubagentRunning()) return messages
        if (target.command == event.snapshotJson) return messages
        if (SubagentActivitySnapshot.decode(event.snapshotJson) == null) return messages
        return messages.replacing(targetIndex, target.copy(command = event.snapshotJson))
    }

    fun startHostedTool(
        runId: String,
        event: AgentEvent.HostedToolStarted,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> {
        val message = ToolActivityMessageUi(
            id = toolActivityMessageId(runId, event.round, event.toolCallId),
            toolName = event.name,
            status = ToolActivityStatusUi.Running,
            argumentsSummary = "",
        )
        val visible = withoutPreparations(runId, messages, genericOnly = true)
        return if (visible.any { it.id == message.id }) visible else visible + message
    }

    fun finishHostedTool(
        runId: String,
        event: AgentEvent.HostedToolFinished,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> {
        val targetId = toolActivityMessageId(runId, event.round, event.toolCallId)
        return messages.mapChanged { message ->
            if (message is ToolActivityMessageUi && message.id == targetId) {
                message.copy(
                    status = if (event.success) ToolActivityStatusUi.Success else ToolActivityStatusUi.Failed,
                    resultSummary = null,
                )
            } else {
                message
            }
        }
    }

    fun failRunningTools(
        reason: String,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> =
        withoutPreparations(null, messages).mapChanged { message ->
            if (message is ToolActivityMessageUi && message.status == ToolActivityStatusUi.Running) {
                message.copy(
                    status = ToolActivityStatusUi.Failed,
                    resultSummary = reason.take(MAX_TOOL_RESULT_PREVIEW_CHARS),
                )
            } else if (message is ToolActivityMessageUi) {
                message.settledBackgroundSubagent()
            } else {
                message
            }
        }

    fun interruptRunningTools(
        reason: String,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> =
        withoutPreparations(null, messages).mapChanged { message ->
            if (message is ToolActivityMessageUi && message.status == ToolActivityStatusUi.Running) {
                message.copy(
                    status = ToolActivityStatusUi.Unknown,
                    resultSummary = reason.take(MAX_TOOL_RESULT_PREVIEW_CHARS),
                )
            } else if (message is ToolActivityMessageUi) {
                message.settledBackgroundSubagent()
            } else {
                message
            }
        }

    /**
     * 运行已经结束（失败、停止或中断）但后台子代理的最后一帧快照没送到：它随父运行一起停止，
     * 卡片改为已停止，不留一直“后台运行中”的状态。
     */
    private fun ToolActivityMessageUi.settledBackgroundSubagent(): ToolActivityMessageUi {
        if (!isBackgroundSubagentRunning()) return this
        val snapshot = SubagentActivitySnapshot.decode(command) ?: return this
        return copy(
            command = snapshot.copy(
                status = SubagentActivitySnapshot.STATUS_CANCELLED,
                currentAction = "",
            ).encodeForWire(),
        )
    }

    fun clearRun(runId: String) {
        thinkingStartedAt.keys.removeAll { it.startsWith("$runId-thinking-") }
        pendingRetryRuns -= runId
        if (visibleRunId == runId) visibleMessages = null
    }

    private fun AgentMessageUi.finished(): AgentMessageUi {
        val nextContent = content.trimEnd()
        return if (!isStreaming && renderMarkdown && nextContent == content) this else copy(
            content = nextContent,
            isStreaming = false,
            renderMarkdown = true,
        )
    }

    private fun ThinkingMessageUi.finished(
        authoritativeContent: String? = null,
        authoritativeElapsedMs: Long? = null,
    ): ThinkingMessageUi {
        val startedAt = thinkingStartedAt.remove(id) ?: startedAtElapsedMs
        val settledElapsedSeconds = authoritativeElapsedMs
            ?.let { (it / 1000L).toInt().coerceAtLeast(0) }
            ?: if (isStreaming) {
                startedAt?.let {
                    ((nowElapsedRealtime() - it) / 1000L).toInt().coerceAtLeast(0)
                } ?: elapsedSeconds
            } else {
                elapsedSeconds
            }
        return copy(
            content = authoritativeContent ?: content,
            isStreaming = false,
            elapsedSeconds = settledElapsedSeconds,
            collapsed = true,
            startedAtElapsedMs = null,
        )
    }

    private fun recordThinkingStart(
        thinkingId: String,
        startedAtEpochMs: Long?,
        replayEpochMs: Long?,
    ) {
        val nowElapsed = nowElapsedRealtime()
        val startedElapsed = if (replayEpochMs != null && startedAtEpochMs != null) {
            nowElapsed - (replayEpochMs - startedAtEpochMs).coerceAtLeast(0L)
        } else {
            nowElapsed
        }
        thinkingStartedAt.putIfAbsent(thinkingId, startedElapsed)
    }

    private fun elapsedSeconds(thinkingId: String): Int {
        val startedAt = thinkingStartedAt.getOrPut(thinkingId, nowElapsedRealtime)
        return ((nowElapsedRealtime() - startedAt) / 1000).toInt().coerceAtLeast(0)
    }

    private fun transitionVisibleBlock(
        runId: String,
        round: Int,
        kind: AgentEvent.AssistantBlockKind,
        index: Int,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> {
        if (visibleMessages === messages && visibleRunId == runId && visibleRound == round &&
            visibleKind == kind && visibleIndex == index) return messages
        val activeAssistantId = if (kind == AgentEvent.AssistantBlockKind.TEXT) {
            assistantMessageId(runId, round, index)
        } else {
            null
        }
        val activeThinkingId = if (kind == AgentEvent.AssistantBlockKind.THINKING) {
            thinkingMessageId(runId, round, index)
        } else {
            null
        }
        val next = messages.mapChanged { message ->
            when {
                message is AgentMessageUi &&
                    message.isStreaming &&
                    isAssistantMessageForRound(message.id, runId, round) &&
                    message.id != activeAssistantId ->
                    message.finished()

                message is ThinkingMessageUi &&
                    message.isStreaming &&
                    isThinkingMessageForRound(message.id, runId, round) &&
                    message.id != activeThinkingId ->
                    message.finished()

                else -> message
            }
        }
        return rememberVisibleBlock(runId, round, kind, index, next)
    }

    private fun rememberVisibleBlock(
        runId: String,
        round: Int,
        kind: AgentEvent.AssistantBlockKind,
        index: Int,
        messages: List<AgentChatMessageUi>,
    ): List<AgentChatMessageUi> {
        visibleRunId = runId
        visibleRound = round
        visibleKind = kind
        visibleIndex = index
        visibleMessages = messages
        return messages
    }

    private fun List<AgentChatMessageUi>.replacing(index: Int, message: AgentChatMessageUi): List<AgentChatMessageUi> =
        if (this[index] == message) this else toMutableList().apply { set(index, message) }

    private inline fun List<AgentChatMessageUi>.mapChanged(
        transform: (AgentChatMessageUi) -> AgentChatMessageUi,
    ): List<AgentChatMessageUi> {
        var result: MutableList<AgentChatMessageUi>? = null
        for (index in indices) {
            val message = this[index]
            val next = transform(message)
            if (next !== message && next != message) {
                val updated = result ?: toMutableList().also { result = it }
                updated[index] = next
            }
        }
        return result ?: this
    }

    private fun List<AgentChatMessageUi>.insertBeforeFirstAssistant(
        runId: String,
        round: Int,
        message: AgentChatMessageUi,
    ): List<AgentChatMessageUi> {
        val assistantIndex = indexOfFirst {
            it is AgentMessageUi && isAssistantMessageForRound(it.id, runId, round)
        }
        return if (assistantIndex >= 0) {
            toMutableList().apply { add(assistantIndex, message) }
        } else {
            this + message
        }
    }

    private fun assistantMessageId(runId: String, round: Int, index: Int): String =
        "${assistantMessagePrefix(runId)}$round-$index"

    private fun thinkingMessageId(runId: String, round: Int, index: Int): String =
        "$runId-thinking-$round-$index"

    private fun thinkingFallbackMessageId(runId: String, round: Int): String =
        "$runId-thinking-$round-fallback"

    private fun isAssistantMessageForRound(messageId: String, runId: String, round: Int): Boolean {
        val legacyId = "${assistantMessagePrefix(runId)}$round"
        return messageId == legacyId || messageId.startsWith("$legacyId-")
    }

    private fun isThinkingMessageForRound(messageId: String, runId: String, round: Int): Boolean {
        val prefix = "$runId-thinking-$round"
        return messageId == prefix || messageId.startsWith("$prefix-")
    }

    private fun toolActivityMessageId(runId: String, round: Int, toolCallId: String): String =
        "$runId-tool-$round-${toolCallId.ifBlank { "unknown" }}"

    companion object {
        private const val GOAL_NOTICE_MARKER = "-goal-"
        private const val BACKGROUND_NOTICE_MARKER = "-background-"
        private val toolActivityIdPattern = Regex("^(.+?)-tool-(\\d+)-(.+)$")

        fun backgroundReturnNoticeId(runId: String, index: Int, count: Int): String =
            "assistant-$runId$BACKGROUND_NOTICE_MARKER$index-$count"

        /** 后台结果标记 id 末尾的结果个数；不是该标记时返回 null。 */
        fun backgroundReturnCount(noticeId: String): Int? =
            noticeId.substringAfterLast(BACKGROUND_NOTICE_MARKER, missingDelimiterValue = "")
                .substringAfter('-', missingDelimiterValue = "")
                .toIntOrNull()

        /** 工具行 id（`<runId>-tool-<round>-<toolCallId>`）拆出运行与调用 id；格式不符时返回 null。 */
        fun toolActivityRunAndCall(messageId: String): Pair<String, String>? =
            toolActivityIdPattern.matchEntire(messageId)?.let { match ->
                match.groupValues[1] to match.groupValues[3]
            }

        fun toolActivityRound(messageId: String): Int? =
            toolActivityIdPattern.matchEntire(messageId)?.groupValues?.get(2)?.toIntOrNull()

        /** 转到后台、仍在运行的子代理：父级工具调用已返回，状态以快照为准。 */
        fun ToolActivityMessageUi.isBackgroundSubagentRunning(): Boolean =
            toolName == AgentSubagentToolCatalog.TOOL_NAME &&
                SubagentActivitySnapshot.decode(command)?.let { snapshot ->
                    snapshot.background && snapshot.status == SubagentActivitySnapshot.STATUS_RUNNING
                } == true

        fun goalContinuationNoticeId(runId: String, turn: Int): String = "assistant-$runId$GOAL_NOTICE_MARKER$turn"

        /** 续跑标记 id 末尾的轮次序号；不是续跑标记时返回 null。 */
        fun goalContinuationTurn(noticeId: String): Int? =
            noticeId.substringAfterLast(GOAL_NOTICE_MARKER, missingDelimiterValue = "").toIntOrNull()

        /**
         * 手动压缩 run 的结果与压缩事件共用同一条时间线标记：事件标记已携带压缩前后的
         * token 信息，成功时原样保留；仍在进行中、失败或事件缺失时才改写或补写。
         */
        fun mergeCompactionResultNotice(
            runId: String,
            messages: List<AgentChatMessageUi>,
            ok: Boolean,
            detail: String,
        ): List<AgentChatMessageUi> {
            val index = messages.indexOfLast {
                it is SystemNoticeMessageUi && it.code == SystemNoticeCode.ContextCompaction &&
                    it.id.startsWith("assistant-$runId-compaction-")
            }
            if (index < 0) {
                return messages + SystemNoticeMessageUi(
                    id = "assistant-$runId-compaction-result",
                    code = SystemNoticeCode.ContextCompaction,
                    detail = detail,
                )
            }
            val notice = messages[index] as SystemNoticeMessageUi
            if (ok && !notice.running) return messages
            return messages.mapIndexed { i, message ->
                if (i == index && message is SystemNoticeMessageUi) {
                    message.copy(detail = detail, running = false)
                } else {
                    message
                }
            }
        }

        /** 终态只能补全最后一次重试之后的回答，不能覆盖已标记失败的半截输出。 */
        fun resultTargetIndex(
            runId: String,
            messages: List<AgentChatMessageUi>,
            includeNotices: Boolean = false,
        ): Int {
            val retryIndex = lastRetryIndex(runId, messages)
            return messages.indices.lastOrNull { index ->
                val message = messages[index]
                index > retryIndex &&
                    (message is AgentMessageUi || includeNotices && message is SystemNoticeMessageUi) &&
                    isAssistantMessageForRun(message.id, runId)
            } ?: -1
        }

        fun resultFallbackId(runId: String, messages: List<AgentChatMessageUi>): String {
            val retry = messages.getOrNull(lastRetryIndex(runId, messages))
            if (retry == null) return "assistant-$runId-1"
            val round = retry.id.substringAfterLast('-').toIntOrNull()?.plus(1) ?: 1
            return "assistant-$runId-$round-result"
        }

        /**
         * 用终态补全最后一条回答：notice 为 null 时写入正文，否则替换为系统提示。
         * 同一轮已有多个文本块时，流式内容已完整，终态正文只在当前块为空时补写。
         */
        fun applyResult(
            runId: String,
            messages: List<AgentChatMessageUi>,
            content: String,
            notice: SystemNoticeCode?,
            detail: String? = null,
            balanceExhausted: Boolean = false,
        ): List<AgentChatMessageUi> {
            val targetIndex = resultTargetIndex(runId, messages)
            if (targetIndex < 0) {
                val id = resultFallbackId(runId, messages)
                return messages + if (notice == null) {
                    AgentMessageUi(id = id, content = content, isStreaming = false, renderMarkdown = true)
                } else {
                    SystemNoticeMessageUi(id, notice, detail, balanceExhausted = balanceExhausted)
                }
            }
            val target = messages[targetIndex] as AgentMessageUi
            val replacement = if (notice != null) {
                SystemNoticeMessageUi(target.id, notice, detail, balanceExhausted = balanceExhausted)
            } else {
                val round = target.id.assistantRound(runId)
                val sameRoundBlocks = round?.let {
                    messages.count { message -> message is AgentMessageUi && message.id.assistantRound(runId) == it }
                } ?: 0
                target.copy(
                    content = if (sameRoundBlocks <= 1) content else target.content.ifBlank { content },
                    isStreaming = false,
                    renderMarkdown = true,
                )
            }
            return messages.mapIndexed { index, message -> if (index == targetIndex) replacement else message }
        }

        private fun String.assistantRound(runId: String): Int? =
            removePrefix(assistantMessagePrefix(runId))
                .takeIf { it != this }
                ?.substringBefore('-')
                ?.toIntOrNull()

        private fun lastRetryIndex(runId: String, messages: List<AgentChatMessageUi>): Int =
            messages.indexOfLast {
                it is SystemNoticeMessageUi && it.code == SystemNoticeCode.ModelRetry &&
                    it.id.startsWith("assistant-$runId-retry-")
            }

        private fun assistantMessagePrefix(runId: String): String =
            "assistant-$runId-"

        private fun isAssistantMessageForRun(messageId: String, runId: String): Boolean =
            messageId == "assistant-$runId" ||
                messageId.startsWith(assistantMessagePrefix(runId))
    }

}

private const val MAX_TOOL_RESULT_PREVIEW_CHARS = 48

/** 这些事件说明某一轮请求已经拿到正常响应或开始产出（占位思考块在请求发出时就开，不算）。 */
private fun AgentEvent.retrySucceededRound(): Int? = when (this) {
    is AgentEvent.ProviderResponseStarted -> round.takeIf { httpCode in 200..299 }
    is AgentEvent.AssistantBlockStart -> round.takeIf { kind != AgentEvent.AssistantBlockKind.THINKING }
    is AgentEvent.AssistantBlockDelta -> round
    is AgentEvent.UsageReceived -> round
    is AgentEvent.ToolStarted -> round
    is AgentEvent.HostedToolStarted -> round
    else -> null
}

internal fun AgentTokenUsage.toUi(): TokenUsageUi =
    TokenUsageUi(
        contextTokens = contextTokens,
        inputTokens = inputTokens,
        outputTokens = outputTokens,
        reasoningTokens = reasoningTokens,
        cachedTokens = cachedTokens,
        cacheWriteTokens = cacheWriteTokens,
        requestKind = requestKind,
        stepCount = stepCount,
        llmMs = llmMs,
        toolMs = toolMs,
        ttftMs = ttftMs,
        ttftSteps = ttftSteps,
        decodeMs = decodeMs,
        decodeTokens = decodeTokens,
    )
