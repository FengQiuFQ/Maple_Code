package io.github.mangi.eta.agent.model

import io.github.mangi.eta.R
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.agent.lore.ContextExtensionsRunContext
import io.github.mangi.eta.agent.phone.MapleDivePlan
import io.github.mangi.eta.agent.plugin.PluginModelRoute
import io.github.mangi.eta.agent.tool.AgentToolRequirements
import io.github.mangi.eta.agent.roleplay.RoleplayRunContext
import io.github.mangi.eta.agent.skill.SkillReferenceProjection
import io.github.mangi.eta.agent.subagent.AgentSubagentToolCatalog
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.AgentLogger
import io.github.mangi.eta.data.model.ProviderTypes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import org.json.JSONArray
import org.json.JSONObject
import io.github.mangi.eta.agent.model.format.AgentTraceFormatter
import io.github.mangi.eta.agent.model.format.CitationFormatter
import io.github.mangi.eta.agent.model.format.CitationSource
import io.github.mangi.eta.agent.question.UserQuestion
import io.github.mangi.eta.agent.question.UserQuestionSnapshot
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentModelFailure
import io.github.mangi.eta.agent.model.provider.AgentModelRetry
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.AssistantBlockKind
import io.github.mangi.eta.agent.model.provider.AssistantStopReason
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderRequestPurpose
import io.github.mangi.eta.agent.model.provider.ProviderResponse

/** 没有内容的思考行结束时不足这个时长会被界面移除（按整秒显示，0 秒不显示）。 */
private const val THINKING_ROW_MIN_VISIBLE_MS = 1_000L

/** 等后台工作时检查插话与停止的间隔；后台结果到达会立即唤醒，不必等满。 */
private const val BACKGROUND_POLL_MS = 500L

private val screenMutationsWithoutSnapshot = setOf(
    MapleDivePlan.NAME, "launch_app", "open_uri", "open_system_panel", "present_to_user", "set_clipboard",
)

/**
 * 单次 Agent run 的纯编排循环。
 *
 * 一次 assistant 响应及其完整工具批次构成一个 turn；
 * 默认在轮次边界注入补充消息；MapleDive 可以先丢弃未提交的推理，已派发的工具仍须完成核验。
 */
internal class AgentLoop(
    private val config: AgentModelClient.ModelConfig,
    private val messages: JSONArray,
    private val tools: JSONArray,
    private val provider: AgentProviderClient,
    private val toolExecutor: AgentModelClient.ToolExecutor,
    private val runController: AgentRunController,
    private val traceFormatter: AgentTraceFormatter,
    private val onEvent: (AgentEvent) -> Unit,
    private val toolsForRound: (() -> JSONArray)? = null,
    private val executionToolNames: (() -> Set<String>)? = null,
    private val resolveToolCall: ((AgentModelClient.ToolCall) -> AgentModelClient.ToolCall)? = null,
    private val modelRetry: AgentModelRetry = AgentModelRetry(),
    private val sessionId: String = java.util.UUID.randomUUID().toString(),
    private val transcript: JSONArray = JSONArray(),
    private val systemCount: Int = 0,
    private val operationId: String = sessionId,
    private val onContextSnapshot: (AgentContextSnapshot) -> Unit = {},
    private val onTranscript: (List<AgentModelClient.ConversationMessage>) -> Unit = {},
    private val purpose: ProviderRequestPurpose = ProviderRequestPurpose.CHAT,
    private val roleplayContext: RoleplayRunContext? = null,
    private val extensionContext: ContextExtensionsRunContext? = null,
    private val skillReferences: SkillReferenceProjection? = null,
    private val pluginContext: io.github.mangi.eta.agent.plugin.PluginRunContext? = null,
    private val mcpReferences: io.github.mangi.eta.agent.mcp.McpReferenceProjection? = null,
    initialSupplementIndex: Int = 0,
    /** 目标模式：模型自然结束一轮后决定是否自动续跑；null 表示本次运行没有目标续跑。 */
    private val goalContinuation: AgentGoalContinuation? = null,
    /** 转到后台的子代理：结果在轮次边界送回模型；null 表示本次运行没有后台工作。 */
    private val backgroundWork: AgentBackgroundWork? = null,
    private val mapleDive: Boolean = false,
    private val logger: AgentLogger? = null,
) {
    data class Result(
        val content: String,
        val reasoningContent: String,
        val sensitiveToolCallIds: Set<String>,
        val showCaption: Boolean = true,
    )

    private data class ToolOutcome(
        val call: AgentModelClient.ToolCall,
        val result: AgentModelClient.ToolResult,
    )

    private var availableToolNames = emptySet<String>()
    private val accumulatedReasoning = StringBuilder()
    private val thinkingBlockStartMs = mutableMapOf<Pair<Int, Int>, Long>()

    /** 写文件工具参数块的行数扫描（按轮次与块序号）；只留计数与路径，块结束即丢弃。 */
    private val fileWriteScanners =
        mutableMapOf<Pair<Int, Int>, io.github.mangi.eta.agent.model.format.AgentFileWriteArgumentScanner>()
    private val streamedInvocationNames = mutableMapOf<Pair<Int, Int>, String>()

    /** 思考块的显示分段（按轮次与块序号）：停顿后再传回的思考另起一行；块结束即丢弃，不影响模型上下文。 */
    private val thinkingSplitters =
        mutableMapOf<Pair<Int, Int>, io.github.mangi.eta.agent.model.format.AgentThinkingPauseSplitter>()
    private val sensitiveToolCallIds = linkedSetOf<String>()
    private val toolBatchLock = Any()
    private var pendingToolImageMessage: JSONObject? = null
    private var pendingToolResultImages = emptyMap<String, List<AgentModelClient.ModelImage>>()
    private val turnMetrics = TurnMetricsAccumulator()
    private val fetchedWebSources = mutableListOf<CitationSource>()
    private val searchedWebSources = mutableListOf<CitationSource>()
    private var precedingTools: JSONArray? = null
    private val context = AgentContextSession(
        config, messages, systemCount, operationId, provider, runController,
        { sensitiveToolCallIds }, onEvent, onContextSnapshot, { transcript.length() },
        roleplay = roleplayContext != null,
        mainToolsProvider = { precedingTools ?: tools },
        mainSessionId = sessionId,
        messageProjector = ::projectRequestMessages,
        enableCacheReuse = true,
    )
    private var supplementIndex = initialSupplementIndex
    private var backgroundResultIndex = 0
    /** 当前目标回合（上一条用户、补充或续跑消息之后）调用过的工具，供续跑判断有没有实质进展。 */
    private val turnToolNames = mutableListOf<String>()
    private val deliveredQuestionAnswers = mutableSetOf<String>()

    /** 角色设定与世界书 / 正则只投影到请求；主请求与压缩摘要请求用同一投影，保持相同前缀。 */
    private fun projectRequestMessages(source: JSONArray): JSONArray {
        val roleplayProjected = roleplayContext?.projectMessages(source) ?: source
        val projected = extensionContext?.project(roleplayProjected) ?: roleplayProjected
        val skills = skillReferences?.project(projected) ?: projected
        return mcpReferences?.project(skills) ?: skills
    }

    fun contextSnapshot(): AgentContextSnapshot? = context.snapshot()

    private fun appendMessage(message: JSONObject) {
        messages.put(message)
        transcript.put(message)
    }

    /**
     * 运行中插话等持久消息必须落在瞬态工具观察截图（`_eta_observation`）之前，
     * 避免下轮摘除尾部截图时改变该消息的前缀位置并击穿提示缓存断点。
     */
    private fun appendMessageBeforePendingObservation(message: JSONObject) {
        val pending = pendingToolImageMessage
        var inserted = false
        if (pending != null) {
            for (index in messages.length() - 1 downTo 0) {
                if (messages.optJSONObject(index) === pending) {
                    for (shift in messages.length() downTo index + 1) {
                        messages.put(shift, messages.get(shift - 1))
                    }
                    messages.put(index, message)
                    inserted = true
                    break
                }
            }
        }
        if (!inserted) {
            messages.put(message)
        }
        transcript.put(message)
    }

    private var publishedTranscriptSize = 0

    private fun publishTranscript() {
        if (publishedTranscriptSize == transcript.length()) return
        onTranscript(AgentConversationCodec.transcript(transcript, 0, sensitiveToolCallIds))
        publishedTranscriptSize = transcript.length()
    }

    fun compactOnly(): Result {
        context.compact(force = true)
        return Result("", "", emptySet())
    }

    fun reasoningSnapshot(): String = accumulatedReasoning.toString().trim()

    fun sensitiveToolCallIdsSnapshot(): Set<String> = sensitiveToolCallIds.toSet()

    fun run(): Result {
        var round = 1
        var toolStep = 0
        var canFinishPlan = mapleDive && roleplayContext == null && purpose == ProviderRequestPurpose.CHAT
        val pluginRoute = if (pluginContext != null && config.providerId.isNotBlank() && config.model.isNotBlank()) {
            PluginModelRoute(config.providerId, config.model, config.reasoningEffort?.wireValue)
        } else null

        while (true) {
            runController.throwIfCancelled()
            if (purpose.allowsTools) {
                // 连续口述可能在一次网络请求内到达多句；同一轮按顺序交付，避免每句空跑一轮。
                if (mapleDive) {
                    while (runController.hasPendingSteering && appendPendingSteeringMessage()) runController.throwIfCancelled()
                } else appendPendingSteeringMessage()
                appendBackgroundResults(round)
            }

            // 带签名的工具链沿用发出调用时的请求前缀，工具链完成后再刷新目录。
            val signed = SignedToolContext.hasPendingResponse(messages)
            val roundTools = if (signed) {
                precedingTools ?: tools
            } else if (purpose.allowsTools) {
                toolsForRound?.invoke() ?: tools
            } else {
                JSONArray()
            }
            precedingTools = roundTools
            availableToolNames = executionToolNames?.invoke() ?: (0 until roundTools.length()).mapNotNullTo(mutableSetOf()) { index ->
                roundTools.optJSONObject(index)?.optJSONObject("function")?.optString("name")
            }
            publishTranscript()
            if (purpose.allowsTools) context.compact()
            val projected = AssistantScreenContextProjection.project(projectRequestMessages(messages))
            val requestMessages = pluginContext?.project(projected, toolStep, signed, pluginRoute) ?: projected
            runController.throwIfCancelled()
            var roundInputTokens: Int? = null
            var roundUsage: AgentTokenUsage? = null
            var stepStartedAtMs = monotonicNowMs()
            var firstTokenAtMs: Long? = null
            // 输出速度按“开始思考 → 输出结束”计：思考块开始的时刻、响应头到达的时刻分别记下。
            var thinkingStartedAtMs: Long? = null
            // 按请求参数开出的占位思考块（请求发出时界面就显示“思考中”）的开始、结束时刻与块序号。
            // 输出速度从界面开始显示思考时算起：部分服务在首个 token 生成前不返回响应头，
            // 响应头与第一段文字都晚于用户看到的思考开始。
            var speculativeThinkingAtMs: Long? = null
            var speculativeThinkingEndedAtMs: Long? = null
            var speculativeThinkingIndex: Int? = null
            // 第一段思考文字到达的时刻。思考文字可见的模型（非加密推理）从这里重新计时：
            // 占位行出现到文字到达之间是排队与预填充，不计入思考用时与输出速度。
            var reasoningTextAtMs: Long? = null
            var responseStartedAtMs: Long? = null
            var lastTextBlockIndex: Int? = null
            var lastTextBlockChars = 0
            val diveStream = if (mapleDive) MapleDiveStream() else null
            val reasoningLengthBeforeRound = accumulatedReasoning.length
            val inference = if (mapleDive && purpose.allowsTools && !config.usesHostedWebSearch)
                runController.DiveInference() else null
            var interrupted = false
            var attempt = round
            val completedRound = try {
                modelRetry.complete(
                    initialRound = round,
                    request = ProviderRequest(config, requestMessages, roundTools, sessionId, purpose, pendingToolResultImages),
                    provider = provider,
                    controller = inference?.request ?: runController,
                    onEvent = { event ->
                        diveStream?.flush(onEvent)
                        if (event is AgentEvent.RoundStarted) {
                            attempt = event.round
                            diveStream?.reset()
                            roundInputTokens = null
                            roundUsage = null
                            stepStartedAtMs = monotonicNowMs()
                            firstTokenAtMs = null
                            thinkingStartedAtMs = null
                            speculativeThinkingAtMs = null
                            speculativeThinkingEndedAtMs = null
                            speculativeThinkingIndex = null
                            reasoningTextAtMs = null
                            responseStartedAtMs = null
                            lastTextBlockIndex = null
                            lastTextBlockChars = 0
                        }
                        onEvent(event)
                    },
                    onProviderEvent = { attemptRound, providerEvent ->
                        if (providerEvent is ProviderEvent.HostedToolStarted) inference?.commit()
                        if (inference?.request?.isCancelled == true) inference.request.throwIfCancelled()
                        if (!purpose.allowsTools && (providerEvent is ProviderEvent.HostedToolStarted ||
                                providerEvent is ProviderEvent.BlockStart && providerEvent.kind == AssistantBlockKind.TOOL_CALL)) {
                            throw AgentModelFailure(
                                "REPLY_REWRITE_TOOL_CALL",
                                false,
                                AppStrings.get(
                                    R.string.loop_err_reply_rewrite_tool_call,
                                    "改写回复时模型请求了工具，已停止；原回复未改变。",
                                ),
                            )
                        }
                        if (providerEvent is ProviderEvent.RequestStarted) {
                            stepStartedAtMs = monotonicNowMs()
                            firstTokenAtMs = null
                            thinkingStartedAtMs = null
                            speculativeThinkingAtMs = null
                            speculativeThinkingEndedAtMs = null
                            speculativeThinkingIndex = null
                            reasoningTextAtMs = null
                            responseStartedAtMs = null
                        }
                        if (responseStartedAtMs == null && providerEvent is ProviderEvent.ResponseHeaders) {
                            responseStartedAtMs = monotonicNowMs()
                        }
                        if (speculativeThinkingAtMs == null &&
                            providerEvent is ProviderEvent.BlockStart &&
                            providerEvent.kind == AssistantBlockKind.THINKING &&
                            providerEvent.speculative
                        ) {
                            speculativeThinkingAtMs = monotonicNowMs()
                            speculativeThinkingIndex = providerEvent.index
                        }
                        if (providerEvent is ProviderEvent.BlockEnd &&
                            providerEvent.kind == AssistantBlockKind.THINKING &&
                            providerEvent.index == speculativeThinkingIndex
                        ) {
                            if (providerEvent.discarded) {
                                speculativeThinkingAtMs = null
                                speculativeThinkingEndedAtMs = null
                                speculativeThinkingIndex = null
                            } else if (speculativeThinkingEndedAtMs == null) {
                                speculativeThinkingEndedAtMs = monotonicNowMs()
                            }
                        }
                        if (thinkingStartedAtMs == null &&
                            (providerEvent is ProviderEvent.BlockStart && providerEvent.kind == AssistantBlockKind.THINKING && !providerEvent.speculative ||
                                providerEvent is ProviderEvent.BlockDelta && providerEvent.kind == AssistantBlockKind.THINKING)
                        ) {
                            thinkingStartedAtMs = monotonicNowMs()
                        }
                        // 首 Token：第一段非空内容（思考、正文或工具参数）到达的时刻。只开了块、还没有内容不算；
                        // 不分段流式返回的接口在块结束时才带回内容，以那一刻为准。
                        if (firstTokenAtMs == null &&
                            (providerEvent is ProviderEvent.BlockDelta && providerEvent.delta.isNotEmpty() ||
                                providerEvent is ProviderEvent.BlockEnd && providerEvent.content.isNotEmpty())
                        ) {
                            firstTokenAtMs = monotonicNowMs()
                        }
                        if (reasoningTextAtMs == null &&
                            providerEvent is ProviderEvent.BlockDelta &&
                            providerEvent.kind == AssistantBlockKind.THINKING &&
                            providerEvent.delta.isNotEmpty()
                        ) {
                            val now = monotonicNowMs()
                            reasoningTextAtMs = now
                            // 占位思考块等到真正的思考文字才开始计时，思考用时从这一刻重新算。
                            if (providerEvent.index == speculativeThinkingIndex) {
                                thinkingBlockStartMs[attemptRound to providerEvent.index] = now
                            }
                        }
                        if (providerEvent is ProviderEvent.Usage) {
                            roundUsage = providerEvent.usage
                            roundInputTokens = providerEvent.contextInputTokens ?: roundInputTokens
                        }
                        if (providerEvent is ProviderEvent.BlockStart &&
                            providerEvent.kind == AssistantBlockKind.THINKING
                        ) {
                            thinkingBlockStartMs[attemptRound to providerEvent.index] = monotonicNowMs()
                        }
                        if (providerEvent is ProviderEvent.BlockDelta &&
                            providerEvent.kind == AssistantBlockKind.THINKING
                        ) {
                            thinkingBlockStartMs.putIfAbsent(attemptRound to providerEvent.index, monotonicNowMs())
                            accumulatedReasoning.append(providerEvent.delta)
                        }
                        if (providerEvent is ProviderEvent.BlockDelta &&
                            providerEvent.kind == AssistantBlockKind.TEXT
                        ) {
                            if (lastTextBlockIndex != providerEvent.index) {
                                lastTextBlockIndex = providerEvent.index
                                lastTextBlockChars = 0
                            }
                            lastTextBlockChars += providerEvent.delta.length
                        }
                        if (providerEvent is ProviderEvent.BlockEnd &&
                            providerEvent.kind == AssistantBlockKind.TEXT
                        ) {
                            lastTextBlockIndex = providerEvent.index
                            lastTextBlockChars = providerEvent.content.length
                        }
                        if (providerEvent is ProviderEvent.RequestStarted) {
                            diveStream?.reset()
                            fileWriteScanners.clear()
                            streamedInvocationNames.clear()
                            thinkingSplitters.clear()
                        }
                        if (providerEvent !is ProviderEvent.Usage) {
                            providerEvent.toAgentEvent(attemptRound, diveStream)?.let { projected ->
                                if (diveStream == null) onEvent(projected)
                                else diveStream.publish(projected, monotonicNowMs(), onEvent)
                            }
                        }
                        if (providerEvent is ProviderEvent.BlockEnd && providerEvent.kind == AssistantBlockKind.TOOL_CALL) {
                            diveStream?.endTool(attemptRound, providerEvent)
                            fileWriteScanners.remove(attemptRound to providerEvent.index)
                            streamedInvocationNames.remove(attemptRound to providerEvent.index)
                        }
                    },
                    discardAttemptReasoning = { accumulatedReasoning.setLength(reasoningLengthBeforeRound) },
                ).also { response ->
                    diveStream?.flush(onEvent)
                    rejectContentFilter(response.response)
                    if (purpose == ProviderRequestPurpose.CHAT) validateChatResponse(response.response)
                }
            } catch (cancelled: AgentRunCancelledException) {
                runController.throwIfCancelled()
                if (inference?.request?.isCancelled != true || !runController.hasPendingSteering) throw cancelled
                interrupted = true
                accumulatedReasoning.setLength(reasoningLengthBeforeRound)
                thinkingBlockStartMs.keys.removeAll { it.first >= round }
                round = attempt + 1
                continue
            } finally {
                inference?.close()
                // 改口后的请求继续消费最后一次真实观察，避免重放动作或重复读屏。
                if (!interrupted) clearPendingToolImages()
            }
            val completedAtMs = monotonicNowMs()
            val stepLlmMs = (completedAtMs - stepStartedAtMs).coerceAtLeast(0L)
            // 首个输出：思考开始或第一段文字，取更早者。
            val firstOutputAtMs = listOfNotNull(thinkingStartedAtMs, firstTokenAtMs).minOrNull()
            // 输出速度 = 输出 token ÷（开始输出 → 输出结束）。输出 token 取 completion_tokens，
            // 其中已含 reasoning_tokens，不再相加。
            // 思考文字可见（非加密推理）：思考链一出现就重新计时，从第一段输出算起，占位行等待的时间不计入。
            // 思考全程没有文字、请求开出的“正在思考”行确有思考（用量报告了推理 token）或停留 1 秒以上时，
            // 从这一行出现时算起；推理全程不可见又没有这一行时（其他接口），从响应开始算起，
            // 免得隐藏思考的 token 摊进只覆盖正文的时间里。
            val reportedReasoningTokens = roundUsage?.reasoningTokens ?: 0
            val shownThinkingAtMs = speculativeThinkingAtMs?.takeIf { startedAt ->
                reasoningTextAtMs == null && (
                    reportedReasoningTokens > 0 ||
                        (speculativeThinkingEndedAtMs ?: completedAtMs) - startedAt >= THINKING_ROW_MIN_VISIBLE_MS
                    )
            }
            val hiddenReasoning = thinkingStartedAtMs == null && reportedReasoningTokens > 0
            val decodeStartedAtMs = listOfNotNull(
                shownThinkingAtMs,
                firstOutputAtMs,
                (responseStartedAtMs ?: stepStartedAtMs).takeIf { hiddenReasoning },
            ).minOrNull()
            // 首 Token 用时只看第一段内容真正到达的时刻，思考块开了但还没有文字的等待计入首 Token。
            val stepTtftMs = firstTokenAtMs?.let { (it - stepStartedAtMs).coerceAtLeast(0L) }
            val stepDecodeMs = decodeStartedAtMs?.let { (completedAtMs - it).coerceAtLeast(0L) }
            context.observeInputTokens(roundInputTokens)
            round = completedRound.round
            val providerResponse = completedRound.response
            pluginContext?.onModelResponse(pluginRoute)

            runController.throwIfCancelled()
            val assistantMessage = providerResponse.assistantMessage
            val parsedCalls = AgentConversationCodec.parseToolCalls(assistantMessage)
            val toolCalls = if (diveStream != null && providerResponse.stopReason == AssistantStopReason.TOOL_USE) {
                diveStream.bind(round, parsedCalls)
            } else parsedCalls
            if (diveStream != null) logger?.debug {
                "MapleDive round=$round llm_ms=$stepLlmMs ttft_ms=$stepTtftMs decode_ms=$stepDecodeMs " +
                    "skipped_deltas=${diveStream.skippedDeltas} prepared=${toolCalls.singleOrNull()?.preparedPlan != null}"
            }
            if (!purpose.allowsTools && toolCalls.isNotEmpty()) {
                throw AgentModelFailure(
                    "REPLY_REWRITE_TOOL_CALL",
                    false,
                    AppStrings.get(
                        R.string.loop_err_reply_rewrite_tool_call,
                        "改写回复时模型请求了工具，已停止；原回复未改变。",
                    ),
                )
            }
            if (purpose == ProviderRequestPurpose.REPLY_REWRITE && providerResponse.stopReason != AssistantStopReason.END_TURN) {
                throw AgentModelFailure(
                    "REPLY_REWRITE_INCOMPLETE",
                    false,
                    AppStrings.get(
                        R.string.loop_err_reply_rewrite_incomplete,
                        "模型未返回完整的改写回复；原回复未改变。",
                    ),
                )
            }
            val assistantReasoning = assistantMessage.optString("reasoning_content")
            if (
                assistantReasoning.isNotBlank() &&
                accumulatedReasoning.length == reasoningLengthBeforeRound
            ) {
                accumulatedReasoning.append(assistantReasoning)
            }

            appendMessage(
                AgentConversationCodec.assistantHistoryMessage(
                    source = assistantMessage,
                    toolCalls = toolCalls,
                ).put("_eta_message_id", "assistant-$operationId-$round")
            )
            onEvent(
                AgentEvent.AssistantReceived(
                    round = round,
                    contentChars = assistantMessage.optString("content").length,
                    reasoningContent = assistantReasoning,
                    toolNames = toolCalls.map { it.name },
                )
            )
            val accumulatedUsage = turnMetrics.recordStep(
                stepLlmMs = stepLlmMs,
                stepTtftMs = stepTtftMs,
                stepDecodeMs = stepDecodeMs,
                stepUsage = roundUsage,
                stepPromptTokens = roundInputTokens,
            )
            if (!accumulatedUsage.isEmpty) {
                onEvent(AgentEvent.UsageReceived(
                    round = round,
                    usage = accumulatedUsage,
                    requestUsage = roundUsage,
                    requestModel = config.model,
                    requestProvider = config.providerId.takeIf { it.isNotBlank() },
                    requestInputIncludesCache = when (config.providerType) {
                        ProviderTypes.OPENAI_COMPATIBLE, ProviderTypes.GEMINI -> true
                        ProviderTypes.ANTHROPIC -> false
                        else -> null
                    },
                ))
            }

            var planReply: String? = null
            var showCaption = true
            if (toolCalls.isNotEmpty()) {
                val outcomes = executeToolBatch(round, toolCalls, providerResponse.stopReason)
                toolStep++
                outcomes.map { it.call.name }
                    .filterNot { it == AgentToolDiscovery.SEARCH || it == AgentToolDiscovery.INVOKE }
                    .let(turnToolNames::addAll)
                outcomes.forEach { outcome ->
                    collectLocalWebSources(outcome)
                    appendMessage(AgentConversationCodec.toolResultMessage(outcome.call, outcome.result))
                }
                publishTranscript()
                appendToolImages(round, outcomes)
                outcomes.filter { it.call.name == UserQuestion.TOOL_NAME }.forEach { outcome ->
                    UserQuestionSnapshot.decode(outcome.result.command)?.answer?.let { answer ->
                        if (!deliveredQuestionAnswers.add(outcome.call.id)) return@let
                        appendMessageBeforePendingObservation(
                            AgentConversationCodec.userTextMessage(answer.message).put(
                                "_eta_message_id", UserQuestion.answerMessageId(operationId, outcome.call.id),
                            ),
                        )
                        context.userAppended(supplement = false)
                    }
                }
                publishTranscript()
                // 只允许单独的已验证计划，前面至多一次单独读屏。正文、插话和签名链仍交回模型。
                val single = outcomes.singleOrNull()
                canFinishPlan = canFinishPlan && single != null && !single.result.isError &&
                    (assistantMessage.isNull("content") || assistantMessage.optString("content").isBlank()) &&
                    lastTextBlockChars == 0 && supplementIndex == 0 && backgroundResultIndex == 0 &&
                    !runController.hasPendingSteering && backgroundWork?.hasPending() != true &&
                    !signed && !SignedToolContext.hasPendingResponse(messages)
                if (canFinishPlan && single != null && single.result.images.isEmpty() &&
                    toolCalls.single().name == single.call.name &&
                    (single.call.name == MapleDivePlan.NAME || single.call.name == "launch_app" && round == 1)
                ) {
                    planReply = single.result.verifiedPlanReply
                    if (planReply != null) {
                        showCaption = runCatching { JSONObject(single.call.argumentsJson).opt("show_caption") != false }
                            .getOrDefault(true)
                    }
                }
                canFinishPlan = canFinishPlan && round == 1 && single?.call?.name == "observe_screen"
                if (planReply == null) {
                    round += 1
                    continue
                }
            }

            if (lastTextBlockIndex != null && (fetchedWebSources.isNotEmpty() || searchedWebSources.isNotEmpty())) {
                val localSources = CitationFormatter.merge(fetchedWebSources, searchedWebSources)
                if (localSources.isNotEmpty()) {
                    onEvent(
                        AgentEvent.AssistantBlockEnd(
                            round = round,
                            kind = AgentEvent.AssistantBlockKind.TEXT,
                            index = lastTextBlockIndex!!,
                            contentChars = lastTextBlockChars,
                            sources = localSources,
                        ),
                    )
                }
                fetchedWebSources.clear()
                searchedWebSources.clear()
            }

            publishTranscript()

            // 后台子代理的结果优先于目标续跑：先送回已结束的结果；仍有后台工作时等它结束再继续，
            // 等待期间用户插话会先处理插话。
            if (purpose.allowsTools && backgroundWork != null) {
                if (appendBackgroundResults(round + 1) || awaitBackgroundWork(round + 1)) {
                    round += 1
                    continue
                }
            }

            // 目标续跑必须在关闭补充指令入口之前判断：续跑期间用户仍能插话，插话优先于续跑。
            if (purpose.allowsTools && goalContinuation != null) {
                if (appendPendingSteeringMessage()) {
                    round += 1
                    continue
                }
                val step = goalContinuation.next(turnToolNames.toList())
                if (step != null) {
                    appendGoalContinuation(round + 1, step)
                    round += 1
                    continue
                }
            }

            // assistant 已自然结束时再检查 steering。这样补充消息不会丢掉刚完成的回答。
            if (purpose.allowsTools && appendPendingSteeringOrSeal()) {
                round += 1
                continue
            }

            // 与普通结束共用后台、目标和插话的原子收尾。仅投影正文，不虚构模型请求或用量。
            if (planReply != null) {
                runController.throwIfCancelled()
                round += 1
                appendMessage(JSONObject().put("role", "assistant").put("content", planReply)
                    .put("_eta_message_id", "assistant-$operationId-$round"))
                if (showCaption) {
                    val kind = AgentEvent.AssistantBlockKind.TEXT
                    onEvent(AgentEvent.AssistantBlockStart(round, kind, 0))
                    onEvent(AgentEvent.AssistantBlockDelta(round, kind, 0, planReply.length, planReply))
                    onEvent(AgentEvent.AssistantBlockEnd(round, kind, 0, contentChars = planReply.length))
                }
            }
            val content = planReply ?: assistantMessage.optString("content").trim()
            if (content.isBlank() || content == "null") {
                val finishReason = assistantMessage.optString("finish_reason")
                val message = if (finishReason.isNotBlank()) {
                    AppStrings.get(
                        R.string.loop_err_empty_response_reason,
                        "模型接口第 %1\$d 轮返回为空：%2\$s",
                        round,
                        finishReason,
                    )
                } else {
                    AppStrings.get(
                        R.string.loop_err_empty_response,
                        "模型接口第 %1\$d 轮返回为空",
                        round,
                    )
                }
                error(message)
            }

            publishTranscript()
            if (purpose.allowsTools) context.compact(final = true)
            onEvent(AgentEvent.RunFinished(round = round, contentChars = content.length))
            return Result(
                content = content,
                reasoningContent = reasoningSnapshot(),
                sensitiveToolCallIds = sensitiveToolCallIds.toSet(),
                showCaption = showCaption,
            )
        }
    }

    /**
     * 拒答或过滤会在流中途截断回复，半截正文、思考块和工具调用都不能进入上下文：
     * 带着被截断的签名块继续请求会被模型服务判定为改动了 thinking 块，同一会话随后每轮都会 400。
     * 因此不写入 history、不执行工具，直接结束本次运行，由用户改写请求或换模型。
     */
    private fun rejectContentFilter(response: ProviderResponse) {
        if (response.stopReason != AssistantStopReason.CONTENT_FILTER) return
        val stopDetails = response.assistantMessage.optJSONObject("stop_details")
        val explanation = stopDetails
            ?.let { details -> details.optString("explanation").takeUnless { details.isNull("explanation") } }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        if (AgentModelFailure.isCyberCategory(stopDetails)) throw AgentModelFailure.cyberBlocked(explanation)
        throw AgentModelFailure(
            "MODEL_CONTENT_FILTER",
            false,
            if (explanation != null) {
                AppStrings.get(
                    R.string.loop_err_content_filter_detail,
                    "模型服务商拦截了本次回复，未完成的内容已丢弃。服务商说明：%1\$s请修改或删除触发拦截的请求后重试，或换用其他模型。",
                    explanation,
                )
            } else {
                AppStrings.get(
                    R.string.loop_err_content_filter,
                    "模型服务商拦截了本次回复，未完成的内容已丢弃。请修改或删除触发拦截的请求后重试，或换用其他模型。",
                )
            },
        )
    }

    private fun validateChatResponse(response: ProviderResponse) {
        val message = response.assistantMessage
        if ((message.optJSONArray("tool_calls")?.length() ?: 0) > 0) return
        val content = message.optString("content").trim()
        if (content.isNotBlank() && content != "null") return
        throw when (response.stopReason) {
            AssistantStopReason.OUTPUT_LIMIT ->
                AgentModelFailure(
                    "MODEL_OUTPUT_LIMIT",
                    false,
                    AppStrings.get(
                        R.string.loop_err_output_limit,
                        "模型输出额度已耗尽但未生成正文，请检查输出上限或降低思考强度。",
                    ),
                )
            else -> AgentModelFailure(
                "MODEL_EMPTY_RESPONSE",
                false,
                AppStrings.get(
                    R.string.loop_err_empty_model_response,
                    "模型未返回正文或工具调用，请检查服务商状态。",
                ),
            )
        }
    }

    private fun appendPendingSteeringMessage(): Boolean {
        val supplement = runController.pollSteeringMessage() ?: return false
        appendMessageBeforePendingObservation(steeringMessage(supplement))
        context.userAppended()
        turnToolNames.clear()
        turnMetrics.reset()
        fetchedWebSources.clear()
        searchedWebSources.clear()
        return true
    }

    private fun appendPendingSteeringOrSeal(): Boolean {
        val supplement = runController.pollSteeringOrSeal() ?: return false
        appendMessageBeforePendingObservation(steeringMessage(supplement))
        context.userAppended()
        turnToolNames.clear()
        turnMetrics.reset()
        fetchedWebSources.clear()
        searchedWebSources.clear()
        return true
    }

    private fun collectLocalWebSources(outcome: ToolOutcome) {
        val name = outcome.call.name
        if (name != "fetch_url" && name != "web_search") return
        val payload = runCatching { JSONObject(outcome.result.content) }.getOrNull() ?: return
        if (!payload.optBoolean("ok", false)) return
        if (name == "fetch_url") {
            val url = payload.optString("final_url").ifBlank { payload.optString("requested_url") }
            val title = if (payload.isNull("title")) "" else payload.optString("title")
            if (url.isNotBlank()) fetchedWebSources += CitationSource(url = url, title = title)
            return
        }
        val results = payload.optJSONArray("results") ?: return
        for (index in 0 until results.length()) {
            val item = results.optJSONObject(index) ?: continue
            val url = item.optString("url")
            val title = if (item.isNull("title")) "" else item.optString("title")
            if (url.isNotBlank()) searchedWebSources += CitationSource(url = url, title = title)
        }
    }

    /**
     * 续跑消息与运行内补充指令一样不推进 Anthropic 的当前轮起点（`_eta_steering`），保留此前轮次的思考签名与缓存；
     * 它不是用户输入，不计入已消费的补充指令。token 用量继续按整次运行累计。
     */
    private fun appendGoalContinuation(nextRound: Int, step: AgentGoalContinuationStep) {
        appendMessageBeforePendingObservation(
            AgentConversationCodec.userTextMessage(step.prompt)
                .put("_eta_message_id", AgentGoalContinuationStep.messageId(operationId, step.turn))
                .put("_eta_steering", true),
        )
        turnToolNames.clear()
        onEvent(AgentEvent.GoalContinued(round = nextRound, turn = step.turn))
    }

    /**
     * 已结束的后台结果合并成一条运行内消息。与目标续跑一样标为 `_eta_steering`、不计入补充指令；
     * 它承接上一轮的工作，不清空本目标回合的工具记录。
     */
    private fun appendBackgroundResults(nextRound: Int): Boolean {
        val work = backgroundWork ?: return false
        val finished = work.drainFinished()
        if (finished.isEmpty()) return false
        appendMessageBeforePendingObservation(
            AgentConversationCodec.userTextMessage(AgentBackgroundResults.prompt(finished))
                .put("_eta_message_id", AgentBackgroundResults.messageId(operationId, ++backgroundResultIndex))
                .put("_eta_steering", true),
        )
        onEvent(
            AgentEvent.BackgroundSubagentsReturned(
                round = nextRound,
                index = backgroundResultIndex,
                count = finished.size,
            ),
        )
        return true
    }

    /** 模型已自然结束但仍有后台工作：等到结果送达或用户插话；停止与暂停由 [AgentRunController] 处理。 */
    private fun awaitBackgroundWork(nextRound: Int): Boolean {
        val work = backgroundWork ?: return false
        while (true) {
            runController.throwIfCancelled()
            if (appendPendingSteeringMessage()) return true
            if (appendBackgroundResults(nextRound)) return true
            if (!work.hasPending()) return false
            work.awaitFinished(BACKGROUND_POLL_MS)
        }
    }

    private fun steeringPrompt(supplement: AgentRunController.SteeringMessage): String {
        val instruction = supplement.text.ifBlank { "请结合附图继续处理。" }
        return "用户补充指令：$instruction\n\n以这次补充为准。若用户取消、暂停或改变方向，停止不再适用的工作；其余部分复用仍有效的结果，操作状态不明时先核实。"
    }

    private fun steeringMessage(supplement: AgentRunController.SteeringMessage): JSONObject =
        AgentConversationCodec.userMessage(steeringPrompt(supplement), supplement.images)
            .put("_eta_message_id", "user-$operationId-supplement-${++supplementIndex}")
            .also {
                skillReferences?.bind(it.getString("_eta_message_id"), supplement.text)
                mcpReferences?.bind(it.getString("_eta_message_id"), supplement.text)
            }
            .put("_eta_steering", true)

    private fun executeToolBatch(
        round: Int,
        toolCalls: List<AgentModelClient.ToolCall>,
        stopReason: AssistantStopReason,
    ): List<ToolOutcome> {
        if (stopReason != AssistantStopReason.TOOL_USE) {
            return toolCalls.map { call ->
                when (stopReason) {
                    AssistantStopReason.OUTPUT_LIMIT -> rejectedToolOutcome(
                        round, call, "TRUNCATED_TOOL_CALL",
                        "模型输出达到长度上限，工具参数可能不完整；本次调用未执行，请重新提交完整参数。",
                    )
                    else -> rejectedToolOutcome(
                        round, call, "UNEXPECTED_TOOL_CALL",
                        "模型在 ${stopReason.name} 终止状态下返回了工具调用；本批调用未执行，请重新规划。",
                    )
                }
            }
        }

        val outcomes = mutableListOf<ToolOutcome>()
        val resolvedCalls = toolCalls.map { call -> runCatching { resolveToolCall?.invoke(call) ?: call } }
        var screenActionIssued = false
        var index = 0
        while (index < toolCalls.size) {
            val current = resolvedCalls[index].getOrElse { error ->
                outcomes += rejectedToolOutcome(round, toolCalls[index], "INVALID_TOOL_ARGUMENTS", error.message ?: "Invalid tool invocation")
                index += 1
                return@getOrElse null
            } ?: continue
            if (mapleDive && (current.name == MapleDivePlan.NAME || AgentToolRequirements.requiresGuiControl(current.name))) {
                runController.throwIfCancelled()
                val action = current.name in screenMutationsWithoutSnapshot || AgentToolRequirements.requiresFreshObservation(current.name)
                val interrupted = runController.hasPendingSteering
                if (interrupted || (action && screenActionIssued)) {
                    outcomes += if (interrupted) {
                        rejectedToolOutcome(round, current, "PLAN_INTERRUPTED",
                            AppStrings.get(R.string.maple_dive_step_interrupted, "已收到新指令，未执行这一步。"))
                    } else {
                        rejectedToolOutcome(round, current, "FRESH_SCREEN_REQUIRED",
                            AppStrings.get(R.string.maple_dive_fresh_screen, "未执行这一步。请先核对上一步结果和当前页面。"))
                    }
                    index++
                    continue
                }
                if (action) screenActionIssued = true
            }
            if (current.name == AgentSubagentToolCatalog.TOOL_NAME && current.name in availableToolNames) {
                val parallelBatch = mutableListOf<AgentModelClient.ToolCall>()
                while (
                    index < toolCalls.size &&
                    resolvedCalls[index].getOrNull()?.name == AgentSubagentToolCatalog.TOOL_NAME &&
                    resolvedCalls[index].getOrNull()?.name in availableToolNames
                ) {
                    parallelBatch += resolvedCalls[index].getOrThrow().copy(round = round)
                    index += 1
                }
                if (parallelBatch.size == 1) {
                    outcomes += executeTool(round, parallelBatch.single())
                } else {
                    outcomes += executeParallelSubagents(round, parallelBatch)
                }
            } else {
                outcomes += executeTool(round, current.copy(round = round))
                index += 1
            }
        }
        return outcomes
    }

    private fun executeParallelSubagents(
        round: Int,
        calls: List<AgentModelClient.ToolCall>,
    ): List<ToolOutcome> {
        runController.throwIfCancelled()
        calls.forEach { toolCall ->
            synchronized(toolBatchLock) {
                onEvent(
                    AgentEvent.ToolStarted(
                        round = round,
                        toolCallId = toolCall.id,
                        name = toolCall.name,
                        argsPreview = traceFormatter.summarizeArguments(toolCall),
                        command = traceFormatter.displayCommand(toolCall),
                    ),
                )
            }
        }
        val outcomes = runBlocking(Dispatchers.IO) {
            supervisorScope {
                calls.map { toolCall ->
                    async {
                        val toolStartMs = monotonicNowMs()
                        val result = try {
                            toolExecutor.execute(toolCall)
                        } catch (throwable: Exception) {
                            if (runController.isCancelled) {
                                AgentModelClient.ToolResult(
                                    content = JSONObject()
                                        .put("ok", false)
                                        .put("code", "SUBAGENT_CANCELLED")
                                        .put("message", "已停止")
                                        .toString(),
                                )
                            } else {
                                AgentModelClient.ToolResult(
                                    content = JSONObject()
                                        .put("ok", false)
                                        .put("code", "TOOL_ERROR")
                                        .put("message", throwable.message ?: throwable.javaClass.simpleName)
                                        .toString(),
                                )
                            }
                        }
                        val elapsedMs = (monotonicNowMs() - toolStartMs).coerceAtLeast(0L)
                        synchronized(toolBatchLock) {
                            if (result.sensitive || AgentSensitiveToolPolicy.isSensitive(toolCall.name)) {
                                sensitiveToolCallIds += toolCall.id
                            }
                            if (!runController.isCancelled) {
                                turnMetrics.recordToolMs(elapsedMs)
                                emitToolFinished(round, toolCall, result)
                            }
                        }
                        ToolOutcome(toolCall, result)
                    }
                }.awaitAll()
            }
        }
        runController.throwIfCancelled()
        return outcomes
    }

    private fun executeTool(
        round: Int,
        toolCall: AgentModelClient.ToolCall,
    ): ToolOutcome {
        runController.throwIfCancelled()
        if (toolCall.name !in availableToolNames) {
            return rejectedToolOutcome(
                round = round,
                toolCall = toolCall,
                code = "TOOL_NOT_AVAILABLE",
                message = "工具未在本轮能力目录中提供，请使用当前可用工具",
            )
        }
        val roundCall = if (toolCall.round == round) toolCall else toolCall.copy(round = round)
        onEvent(
            AgentEvent.ToolStarted(
                round = round,
                toolCallId = roundCall.id,
                name = roundCall.name,
                argsPreview = traceFormatter.summarizeArguments(roundCall),
                command = traceFormatter.displayCommand(roundCall),
            )
        )

        val toolStartMs = monotonicNowMs()
        val result = try {
            toolExecutor.execute(roundCall)
        } catch (throwable: Exception) {
            runController.throwIfCancelled()
            AgentModelClient.ToolResult(
                content = JSONObject()
                    .put("ok", false)
                    .put("code", "TOOL_ERROR")
                    .put("message", throwable.message ?: throwable.javaClass.simpleName)
                    .toString(),
            )
        }
        runController.throwIfCancelled()
        turnMetrics.recordToolMs((monotonicNowMs() - toolStartMs).coerceAtLeast(0L))
        if (result.sensitive || AgentSensitiveToolPolicy.isSensitive(roundCall.name)) {
            sensitiveToolCallIds += roundCall.id
        }

        emitToolFinished(round, roundCall, result)
        return ToolOutcome(roundCall, result)
    }

    private fun rejectedToolOutcome(
        round: Int,
        toolCall: AgentModelClient.ToolCall,
        code: String,
        message: String,
    ): ToolOutcome {
        onEvent(
            AgentEvent.ToolStarted(
                round = round,
                toolCallId = toolCall.id,
                name = toolCall.name,
                argsPreview = traceFormatter.summarizeArguments(toolCall),
                command = traceFormatter.displayCommand(toolCall),
            )
        )
        val result = AgentModelClient.ToolResult(
            content = JSONObject()
                .put("ok", false)
                .put("code", code)
                .put("message", message)
                .toString(),
            sensitive = AgentSensitiveToolPolicy.isSensitive(toolCall.name),
        )
        if (result.sensitive) sensitiveToolCallIds += toolCall.id
        emitToolFinished(round, toolCall, result)
        return ToolOutcome(toolCall, result)
    }

    private fun emitToolFinished(
        round: Int,
        toolCall: AgentModelClient.ToolCall,
        result: AgentModelClient.ToolResult,
    ) {
        onEvent(
            AgentEvent.ToolFinished(
                round = round,
                toolCallId = toolCall.id,
                name = toolCall.name,
                resultSummary = traceFormatter.summarizeResult(toolCall.name, result),
                imageCount = result.images.size,
                imageBytes = result.images.sumOf { it.bytes },
                success = traceFormatter.isSuccessResult(result),
                // 写文件工具把解析后的路径与改动摘要带回界面，供工具行的增删统计、预览、
                // “打开”与每轮文件汇总使用。
                command = result.command
                    ?: io.github.mangi.eta.agent.model.format.AgentFileChange
                        .command(toolCall.name, toolCall.argumentsJson, result.content),
                presentationJson = result.presentationJson,
            )
        )
    }

    private fun appendToolImages(
        round: Int,
        outcomes: List<ToolOutcome>,
    ) {
        // 每个已完成结果立即落盘；图片观察仍统一放在完整工具批次之后。
        val imageOutcomes = outcomes.filter { outcome -> outcome.result.images.isNotEmpty() }
        if (imageOutcomes.isEmpty()) {
            return
        }

        // 工具截图是瞬时观察，不是会话资产。下一次思考消费后立即删除。
        if (provider.capabilities.toolResultImages) {
            pendingToolResultImages = imageOutcomes.associate { it.call.id to it.result.images }
        } else {
            val toolNames = imageOutcomes.map { it.call.name }.distinct().joinToString(", ")
            pendingToolImageMessage = AgentConversationCodec.userMessage(
                text = "Latest observation image(s) returned by tool(s): $toolNames.",
                images = imageOutcomes.flatMap { it.result.images },
            ).put("_eta_observation", true).also(messages::put)
        }

        imageOutcomes.forEach { outcome ->
            onEvent(
                AgentEvent.ToolImagesAttached(
                    round = round,
                    toolName = outcome.call.name,
                    imageCount = outcome.result.images.size,
                    imageBytes = outcome.result.images.sumOf { it.bytes },
                )
            )
        }
    }

    private fun clearPendingToolImages() {
        pendingToolResultImages = emptyMap()
        val pending = pendingToolImageMessage ?: return
        pendingToolImageMessage = null
        for (index in messages.length() - 1 downTo 0) {
            if (messages.optJSONObject(index) === pending) {
                messages.remove(index)
                return
            }
        }
    }

    private fun ProviderEvent.toAgentEvent(round: Int, dive: MapleDiveStream?): AgentEvent? {
        return when (this) {
            ProviderEvent.RequestStarted -> AgentEvent.ProviderRequestStarted(round)
            is ProviderEvent.ResponseHeaders -> AgentEvent.ProviderResponseStarted(round, httpCode)
            is ProviderEvent.BlockStart -> {
                // 同一轮重试会重新开块：写文件工具（或还不知道名字的工具块）从零开始数行。
                if (kind == AssistantBlockKind.TOOL_CALL && (name.isNullOrBlank() || name == AgentToolDiscovery.INVOKE ||
                        name in io.github.mangi.eta.agent.model.format.AgentFileReference.WRITING_TOOLS)
                ) {
                    fileWriteScanners[round to index] =
                        io.github.mangi.eta.agent.model.format.AgentFileWriteArgumentScanner(wrapped = name == AgentToolDiscovery.INVOKE)
                } else {
                    fileWriteScanners.remove(round to index)
                }
                streamedInvocationNames.remove(round to index)
                if (kind == AssistantBlockKind.THINKING) thinkingSplitters.remove(round to index)
                AgentEvent.AssistantBlockStart(
                    round = round,
                    kind = kind.toRuntimeKind(),
                    index = index,
                    blockId = blockId,
                    name = name,
                    startedAtEpochMs = if (kind != AssistantBlockKind.TEXT) System.currentTimeMillis() else null,
                )
            }
            is ProviderEvent.BlockDelta -> {
                val scanner = if (kind == AssistantBlockKind.TOOL_CALL) fileWriteScanners[round to index] else null
                val writeProgress = scanner?.consume(delta)
                scanner?.toolName?.takeIf { it in availableToolNames && streamedInvocationNames[round to index] != it }?.let { actualName ->
                    streamedInvocationNames[round to index] = actualName
                    onEvent(AgentEvent.AssistantBlockStart(round, kind.toRuntimeKind(), index, name = actualName))
                }
                // 工具名可能迟到，或由 tool_invoke 包裹。只传写入进度和块尾字数，不把参数分片送入 IPC。
                val toolStream = dive?.takeIf { kind == AssistantBlockKind.TOOL_CALL }
                if (toolStream != null && writeProgress == null) {
                    toolStream.skipDelta()
                    return null
                }
                // 思考按到达停顿分条显示（见 AgentThinkingPauseSplitter）；模型上下文仍用原始增量。
                val shown = if (kind == AssistantBlockKind.THINKING) {
                    thinkingSplitters
                        .getOrPut(round to index) { io.github.mangi.eta.agent.model.format.AgentThinkingPauseSplitter() }
                        .accept(delta, monotonicNowMs())
                } else {
                    delta
                }
                AgentEvent.AssistantBlockDelta(
                    round = round,
                    kind = kind.toRuntimeKind(),
                    index = index,
                    deltaChars = shown.length,
                    delta = if (toolStream != null) "" else shown,
                    writeProgress = writeProgress,
                )
            }
            is ProviderEvent.BlockEnd -> AgentEvent.AssistantBlockEnd(
                round = round,
                kind = kind.toRuntimeKind(),
                index = index,
                blockId = blockId,
                name = streamedInvocationNames[round to index] ?: name,
                contentChars = content.length,
                replacementContent = content.takeIf { replaceContent && (dive == null || kind != AssistantBlockKind.TOOL_CALL) },
                elapsedMs = if (kind == AssistantBlockKind.THINKING) {
                    thinkingSplitters.remove(round to index)
                    val startedAt = thinkingBlockStartMs.remove(round to index)
                    // 撤下的占位块按 0 秒结束：没有内容又是 0 秒的思考行由投影层移除。
                    if (discarded) {
                        0L
                    } else {
                        startedAt?.let { (monotonicNowMs() - it).coerceAtLeast(0L) }
                    }
                } else {
                    null
                },
                sources = sources,
            )
            is ProviderEvent.Usage -> AgentEvent.UsageReceived(round = round, usage = usage)
            is ProviderEvent.HostedToolStarted -> AgentEvent.HostedToolStarted(
                round = round,
                toolCallId = id,
                name = name,
            )
            is ProviderEvent.HostedToolFinished -> AgentEvent.HostedToolFinished(
                round = round,
                toolCallId = id,
                name = name,
                success = success,
            )
            is ProviderEvent.Completed -> null
        }
    }

    private fun AssistantBlockKind.toRuntimeKind(): AgentEvent.AssistantBlockKind =
        when (this) {
            AssistantBlockKind.TEXT -> AgentEvent.AssistantBlockKind.TEXT
            AssistantBlockKind.THINKING -> AgentEvent.AssistantBlockKind.THINKING
            AssistantBlockKind.TOOL_CALL -> AgentEvent.AssistantBlockKind.TOOL_CALL
        }

    private fun monotonicNowMs(): Long = System.nanoTime() / 1_000_000L

    private class TurnMetricsAccumulator {
        private var stepCount: Int = 0
        private var llmMs: Long = 0L
        private var toolMs: Long = 0L
        private var ttftMs: Long = 0L
        private var ttftSteps: Int = 0
        private var decodeMs: Long = 0L
        private var decodeTokens: Int = 0
        private var contextTokens: Int? = null
        private var inputTokens: Int? = null
        private var outputTokens: Int? = null
        private var reasoningTokens: Int? = null
        private var cachedTokens: Int? = null
        private var cacheWriteTokens: Int? = null

        fun reset() {
            stepCount = 0
            llmMs = 0L
            toolMs = 0L
            ttftMs = 0L
            ttftSteps = 0
            decodeMs = 0L
            decodeTokens = 0
            contextTokens = null
            inputTokens = null
            outputTokens = null
            reasoningTokens = null
            cachedTokens = null
            cacheWriteTokens = null
        }

        fun recordStep(
            stepLlmMs: Long,
            stepTtftMs: Long?,
            stepDecodeMs: Long?,
            stepUsage: AgentTokenUsage?,
            stepPromptTokens: Int? = null,
        ): AgentTokenUsage {
            stepCount += 1
            llmMs += stepLlmMs.coerceAtLeast(0L)
            if (stepTtftMs != null) {
                ttftMs += stepTtftMs.coerceAtLeast(0L)
                ttftSteps += 1
            }
            val stepOut = stepUsage?.outputTokens
            if (stepDecodeMs != null && stepOut != null && stepOut > 0) {
                decodeMs += stepDecodeMs.coerceAtLeast(0L)
                decodeTokens += stepOut
            }
            stepUsage?.contextTokens?.let { contextTokens = it }
            (stepPromptTokens ?: stepUsage?.inputTokens)?.let { inputTokens = (inputTokens ?: 0) + it }
            stepUsage?.outputTokens?.let { outputTokens = (outputTokens ?: 0) + it }
            stepUsage?.reasoningTokens?.let { reasoningTokens = (reasoningTokens ?: 0) + it }
            stepUsage?.cachedTokens?.let { cachedTokens = (cachedTokens ?: 0) + it }
            stepUsage?.cacheWriteTokens?.let { cacheWriteTokens = (cacheWriteTokens ?: 0) + it }
            return AgentTokenUsage(
                contextTokens = contextTokens,
                inputTokens = inputTokens,
                outputTokens = outputTokens,
                reasoningTokens = reasoningTokens,
                cachedTokens = cachedTokens,
                cacheWriteTokens = cacheWriteTokens,
                requestKind = AgentTokenUsage.REQUEST_KIND_CHAT,
                stepCount = stepCount.takeIf { it > 0 },
                llmMs = llmMs.takeIf { stepCount > 0 },
                toolMs = toolMs.takeIf { it > 0L },
                ttftMs = ttftMs.takeIf { ttftSteps > 0 },
                ttftSteps = ttftSteps.takeIf { it > 0 },
                decodeMs = decodeMs.takeIf { decodeTokens > 0 && it > 0L },
                decodeTokens = decodeTokens.takeIf { decodeMs > 0L && it > 0 },
            )
        }

        fun recordToolMs(elapsedMs: Long) {
            toolMs += elapsedMs.coerceAtLeast(0L)
        }
    }
}
