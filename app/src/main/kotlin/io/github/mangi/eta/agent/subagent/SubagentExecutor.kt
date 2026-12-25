package io.github.mangi.eta.agent.subagent

import io.github.mangi.eta.R
import io.github.mangi.eta.agent.memory.AgentMemoryContext
import io.github.mangi.eta.agent.model.AgentBackgroundResult
import io.github.mangi.eta.agent.model.AgentBackgroundWork
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentModelExecutionException
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.agent.skill.SkillContext
import io.github.mangi.eta.agent.terminal.TerminalExecutionContext
import io.github.mangi.eta.agent.tool.AgentToolCapabilities
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.model.SubagentModelChoice
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * 执行单次 `subagent` 工具调用：管理独立子上下文、过滤工具目录、实时镜像内部步骤，并向父 Agent 返回结构化摘要。
 */
internal class SubagentExecutor(
    private val conversationKey: String,
    private val parentController: AgentRunController,
    private val configProvider: (SubagentModelChoice?) -> AgentModelClient.ModelConfig,
    private val modelListProvider: (Int) -> JSONObject,
    private val capabilitiesProvider: () -> AgentToolCapabilities,
    private val baseToolExecutor: AgentModelClient.ToolExecutor,
    private val skillContext: SkillContext,
    private val memoryContext: AgentMemoryContext,
    private val mcpTools: JSONArray,
    private val executionContext: TerminalExecutionContext?,
    private val onProgress: (AgentEvent.SubagentProgress) -> Unit,
    private val nanoTime: () -> Long = System::nanoTime,
) : AgentBackgroundWork {
    private val stateLock = ReentrantLock()
    private val stateChanged = stateLock.newCondition()
    /** 仍在运行的子代理（前台或后台），按父级工具调用 id 索引，供“转到后台”定位。 */
    private val activeRuns = linkedMapOf<String, ActiveSubagent>()
    private val finishedBackground = mutableListOf<AgentBackgroundResult>()
    /** 已转到后台、结果尚未被主循环取走的子代理数。 */
    private var pendingBackground = 0

    fun execute(
        parentRound: Int,
        toolCall: AgentModelClient.ToolCall,
    ): AgentModelClient.ToolResult {
        parentController.throwIfCancelled()
        val args = runCatching { JSONObject(toolCall.argumentsJson) }.getOrNull()
            ?: return errorResult("INVALID_ARGUMENTS", "subagent 参数必须是合法的 JSON 对象")

        val prompt = args.optString("prompt").trim()
        val description = args.optString("description").trim()
            .replace(Regex("\\s+"), " ")
            .takeUtf16Safe(120)
        if (prompt.isEmpty()) {
            return errorResult("INVALID_ARGUMENTS", "prompt 不能为空")
        }
        if (description.isEmpty()) {
            return errorResult("INVALID_ARGUMENTS", "description 不能为空")
        }

        val resumeId = args.optString("resume").trim()
        val runInBackground = args.optBoolean("run_in_background", false)
        val requestedType = args.optString("subagent_type").trim().lowercase()
        val isResume = resumeId.isNotEmpty()

        if (isResume && requestedType.isNotEmpty()) {
            return errorResult(
                "RESUME_WITH_TYPE_UNAVAILABLE",
                "resume 续接已有子代理时不得同时指定 subagent_type；请仅传递 resume 与 prompt。",
            )
        }

        val choice = try {
            AgentSubagentToolCatalog.modelChoice(args)
        } catch (error: IllegalArgumentException) {
            return errorResult("INVALID_ARGUMENTS", error.message.orEmpty())
        }
        // 先验证模型再占用会话名额，避免无效组合反复重试挤掉可续接的会话。
        val existing = if (isResume) {
            SubagentSessionStore.get(conversationKey, resumeId)
                ?: return errorResult(
                    "SUBAGENT_NOT_FOUND",
                    "未找到可续接的子代理：$resumeId（可能已过期或不属于当前会话）",
                )
        } else null
        val resolvedConfig = runCatching { configProvider(existing?.modelChoice ?: choice) }.getOrElse { throwable ->
            return errorResult("SUBAGENT_CONFIG_ERROR", throwable.message ?: "无法加载子代理模型配置")
        }
        val entry: SubagentSessionStore.Entry
        val priorHistory: List<AgentModelClient.ConversationMessage>
        if (existing != null) {
            if (!existing.running.compareAndSet(false, true)) {
                return errorResult(
                    "SUBAGENT_ALREADY_RUNNING",
                    "子代理 $resumeId 当前正在运行中，无法并发续接",
                )
            }
            entry = existing
            priorHistory = existing.history
        } else {
            val catalog = SubagentProfileCatalog.listAll()
            val customRole = args.optString("role").trim()
            val customTools = args.optJSONArray("tools").toStringList()
            val profile = SubagentProfile.resolve(
                name = requestedType,
                catalog = catalog,
                customRole = customRole,
                customTools = customTools,
            )
            entry = SubagentSessionStore.create(conversationKey, profile, choice)
            priorHistory = emptyList()
        }

        val profile = entry.profile
        val subagentId = entry.subagentId
        val childController = AgentRunController()
        val controllerBinding = parentController.register(childController::cancel)

        val modelLabel = listOf(
            resolvedConfig.providerName,
            resolvedConfig.modelDisplayName.ifBlank { resolvedConfig.model },
        ).filter(String::isNotBlank).joinToString(" / ")
        val tracker = StepTracker(
            subagentId = subagentId,
            subagentType = profile.name,
            description = description,
            prompt = prompt.truncateWithEllipsis(MAX_SNAPSHOT_PROMPT_CHARS),
            model = modelLabel,
            resumed = isResume,
        )
        val active = ActiveSubagent(
            toolCallId = toolCall.id,
            subagentId = subagentId,
            subagentType = profile.name,
            description = description,
            modelLabel = modelLabel,
            childController = childController,
            tracker = tracker,
            publisher = SnapshotPublisher(
                tracker = tracker,
                parentRound = parentRound,
                toolCallId = toolCall.id,
                subagentId = subagentId,
                subagentType = profile.name,
            ),
        )
        stateLock.withLock { activeRuns[toolCall.id] = active }
        // 模型要求后台运行：子代理开始前就转入后台，首帧快照即带后台标记。
        if (runInBackground) moveRunToBackground(active) else active.publisher.publish(force = true)

        val childToolExecutor = AgentModelClient.ToolExecutor { subCall ->
            childController.throwIfCancelled()
            if (!profile.isToolAllowed(subCall.name)) {
                AgentModelClient.ToolResult(
                    content = JSONObject()
                        .put("ok", false)
                        .put("code", "SUBAGENT_TOOL_FORBIDDEN")
                        .put(
                            "message",
                            "当前子代理 (${profile.name}) 不允许调用工具 ${subCall.name}",
                        )
                        .toString(),
                )
            } else {
                baseToolExecutor.execute(subCall)
            }
        }

        val subagentConfig = resolvedConfig.copy(
            systemPrompt = profile.buildSystemPrompt(),
            subagentTools = false,
        )

        // 子代理在独立线程运行，前台调用只等待它结束或被转到后台；转到后台后结果改由 [drainFinished] 送回主循环。
        childPool.execute {
            val result = try {
                runChild(active, subagentConfig, prompt, priorHistory, childToolExecutor, profile)
            } catch (throwable: Throwable) {
                // runChild 自行处理全部失败，这里只兜住意外，避免工作线程异常退出。
                SubagentSessionStore.releaseRunning(conversationKey, subagentId)
                errorResult("SUBAGENT_FAILED", throwable.message ?: throwable.javaClass.simpleName)
            } finally {
                controllerBinding.close()
            }
            finishRun(active, result)
        }

        val foregroundResult = awaitForeground(active) ?: return backgroundAck(active)
        if (parentController.isCancelled) throw AgentRunCancelledException()
        return foregroundResult
    }

    /**
     * 把前台运行中的子代理转到后台（用户点击或模型要求）。父级 `subagent` 调用立即返回，
     * 子代理继续运行，结束后结果在下一个轮次边界送回模型。已结束或已在后台时返回 false。
     */
    fun moveToBackground(toolCallId: String): Boolean {
        val active = stateLock.withLock { activeRuns[toolCallId] } ?: return false
        return moveRunToBackground(active)
    }

    /** 父运行结束时停止仍在后台的子代理：它们的结果已无处送回。 */
    fun stopBackgroundRuns() {
        val background = stateLock.withLock {
            activeRuns.values.filter { it.state == RunState.BACKGROUND }
        }
        background.forEach { it.childController.cancel() }
    }

    override fun drainFinished(): List<AgentBackgroundResult> = stateLock.withLock {
        val drained = finishedBackground.toList()
        finishedBackground.clear()
        pendingBackground = (pendingBackground - drained.size).coerceAtLeast(0)
        drained
    }

    override fun hasPending(): Boolean = stateLock.withLock { pendingBackground > 0 }

    override fun awaitFinished(timeoutMs: Long) {
        stateLock.withLock {
            if (finishedBackground.isEmpty() && pendingBackground > 0) {
                stateChanged.await(timeoutMs, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun moveRunToBackground(active: ActiveSubagent): Boolean {
        val moved = stateLock.withLock {
            if (active.state != RunState.FOREGROUND) return@withLock false
            active.state = RunState.BACKGROUND
            pendingBackground += 1
            // 先标记快照再唤醒前台等待，父级调用返回的快照一定带后台标记，卡片才会继续接收进度。
            active.tracker.markBackground()
            stateChanged.signalAll()
            true
        }
        if (moved) active.publisher.publish(force = true)
        return moved
    }

    private fun finishRun(active: ActiveSubagent, result: AgentModelClient.ToolResult) {
        stateLock.withLock {
            activeRuns.remove(active.toolCallId)
            active.result = result
            if (active.state == RunState.BACKGROUND) {
                finishedBackground += AgentBackgroundResult(
                    id = active.subagentId,
                    label = active.description,
                    content = result.content,
                )
            } else {
                active.state = RunState.DELIVERED
            }
            stateChanged.signalAll()
        }
    }

    /** 等到子代理结束（返回结果）或被转到后台（返回 null）。 */
    private fun awaitForeground(active: ActiveSubagent): AgentModelClient.ToolResult? {
        stateLock.lock()
        try {
            while (active.state == RunState.FOREGROUND) stateChanged.await()
            return if (active.state == RunState.BACKGROUND) {
                null
            } else {
                active.result ?: errorResult("SUBAGENT_FAILED", "子代理没有返回结果")
            }
        } catch (interrupted: InterruptedException) {
            active.childController.cancel()
            Thread.currentThread().interrupt()
            throw AgentRunCancelledException()
        } finally {
            stateLock.unlock()
        }
    }

    private fun backgroundAck(active: ActiveSubagent): AgentModelClient.ToolResult =
        AgentModelClient.ToolResult(
            content = JSONObject()
                .put("ok", true)
                .put("subagent_id", active.subagentId)
                .put("subagent_type", active.subagentType)
                .put("description", active.description)
                .put("model", active.modelLabel)
                .put("status", SubagentActivitySnapshot.RESULT_STATUS_BACKGROUND)
                .put(
                    "message",
                    "子代理已转到后台运行，结束时结果会作为一条消息自动送回给你。这期间可以继续其他工作；" +
                        "不要为同一任务重复派发，结果送达前也不要 resume 它。",
                )
                .toString(),
            command = active.tracker.snapshot().encodeForWire(),
        )

    private fun runChild(
        active: ActiveSubagent,
        subagentConfig: AgentModelClient.ModelConfig,
        prompt: String,
        priorHistory: List<AgentModelClient.ConversationMessage>,
        childToolExecutor: AgentModelClient.ToolExecutor,
        profile: SubagentProfile,
    ): AgentModelClient.ToolResult {
        val subagentId = active.subagentId
        val description = active.description
        val modelLabel = active.modelLabel
        val tracker = active.tracker
        val childController = active.childController
        return try {
            val response = AgentModelClient.complete(
                config = subagentConfig,
                prompt = prompt,
                toolExecutor = childToolExecutor,
                history = priorHistory,
                runController = childController,
                skillContext = skillContext,
                memoryContext = memoryContext,
                additionalTools = profile.filterTools(mcpTools),
                executionContext = executionContext,
                capabilitiesProvider = capabilitiesProvider,
                sessionId = "$conversationKey-$subagentId",
                operationId = "${active.toolCallId}-$subagentId",
                toolFilter = profile::filterTools,
                onEvent = { childEvent ->
                    val force = tracker.onChildEvent(childEvent)
                    active.publisher.publish(force = force)
                },
            )
            val updatedHistory = priorHistory +
                AgentModelClient.buildUserHistoryMessage(prompt, emptyList()) +
                response.transcript
            SubagentSessionStore.complete(conversationKey, subagentId, updatedHistory)
            tracker.markCompleted(response.content)
            val terminalSnapshot = active.publisher.publish(force = true)

            AgentModelClient.ToolResult(
                content = JSONObject()
                    .put("ok", true)
                    .put("subagent_id", subagentId)
                    .put("subagent_type", profile.name)
                    .put("description", description)
                    .put("model", modelLabel)
                    .put("status", SubagentActivitySnapshot.STATUS_COMPLETED)
                    .put("tool_calls", tracker.toolCount())
                    .put("summary", response.content)
                    .put(
                        "resume_hint",
                        "如需在此子代理已有上下文基础上继续追问或深挖，可调用 subagent(resume=\"$subagentId\", prompt=\"...\", description=\"...\")。",
                    )
                    .toString(),
                command = terminalSnapshot,
            )
        } catch (throwable: Throwable) {
            val partial = (throwable as? AgentModelExecutionException)?.let { ex ->
                val partialHistory = priorHistory +
                    AgentModelClient.buildUserHistoryMessage(prompt, emptyList()) +
                    ex.transcript
                SubagentSessionStore.complete(conversationKey, subagentId, partialHistory)
                tracker.partialOutput()
            } ?: run {
                SubagentSessionStore.releaseRunning(conversationKey, subagentId)
                tracker.partialOutput()
            }

            val cancelled = parentController.isCancelled ||
                childController.isCancelled ||
                throwable is AgentRunCancelledException
            val errorMessage = if (cancelled) {
                AppStrings.get(R.string.subagent_status_stopped, "已停止")
            } else {
                throwable.message ?: throwable.javaClass.simpleName
            }
            if (cancelled) {
                tracker.markCancelled(partial)
            } else {
                tracker.markFailed(errorMessage, partial)
            }
            val terminalSnapshot = active.publisher.publish(force = true)

            AgentModelClient.ToolResult(
                content = JSONObject()
                    .put("ok", false)
                    .put("code", if (cancelled) "SUBAGENT_CANCELLED" else "SUBAGENT_FAILED")
                    .put("subagent_id", subagentId)
                    .put("subagent_type", profile.name)
                    .put("description", description)
                    .put("model", modelLabel)
                    .put(
                        "status",
                        if (cancelled) {
                            SubagentActivitySnapshot.STATUS_CANCELLED
                        } else {
                            SubagentActivitySnapshot.STATUS_FAILED
                        },
                    )
                    .put("message", errorMessage)
                    .apply {
                        if (partial.isNotBlank()) put("partial_output", partial)
                        if (!cancelled) {
                            put(
                                "resume_hint",
                                "可调用 subagent(resume=\"$subagentId\", prompt=\"继续完成未完部分\", description=\"$description\") 恢复执行，或由主 Agent 直接接手。",
                            )
                        }
                    }
                    .toString(),
                command = terminalSnapshot,
            )
        }
    }

    private enum class RunState { FOREGROUND, BACKGROUND, DELIVERED }

    private class ActiveSubagent(
        val toolCallId: String,
        val subagentId: String,
        val subagentType: String,
        val description: String,
        val modelLabel: String,
        val childController: AgentRunController,
        val tracker: StepTracker,
        val publisher: SnapshotPublisher,
    ) {
        /** 只在 [stateLock] 内读写。 */
        var state: RunState = RunState.FOREGROUND
        var result: AgentModelClient.ToolResult? = null
    }

    /** 节流发布实时快照；前台调用线程、子代理线程与“转到后台”请求可能同时发布，统一加锁。 */
    private inner class SnapshotPublisher(
        private val tracker: StepTracker,
        private val parentRound: Int,
        private val toolCallId: String,
        private val subagentId: String,
        private val subagentType: String,
    ) {
        private var lastEmitNanos = 0L
        private var lastEmittedJson: String? = null

        @Synchronized
        fun publish(force: Boolean): String {
            val now = nanoTime()
            if (!force && lastEmittedJson != null && now - lastEmitNanos < PROGRESS_THROTTLE_NANOS) {
                return lastEmittedJson.orEmpty()
            }
            val encoded = tracker.snapshot().encodeForWire()
            if (!force && encoded == lastEmittedJson) {
                return encoded
            }
            lastEmitNanos = now
            lastEmittedJson = encoded
            // 后台子代理可能在父运行收尾时才结束，这时进度通道已关闭；快照仍作为工具结果返回，不因此判失败。
            runCatching {
                onProgress(
                    AgentEvent.SubagentProgress(
                        round = parentRound,
                        toolCallId = toolCallId,
                        subagentId = subagentId,
                        subagentType = subagentType,
                        snapshotJson = encoded,
                    ),
                )
            }
            return encoded
        }
    }

    fun executeProfileManagement(toolCall: AgentModelClient.ToolCall): AgentModelClient.ToolResult {
        parentController.throwIfCancelled()
        val args = runCatching { JSONObject(toolCall.argumentsJson) }.getOrNull()
            ?: return errorResult("INVALID_ARGUMENTS", "subagent_profile 参数必须是合法的 JSON 对象")
        return when (val action = args.optString("action").trim().lowercase()) {
            "list_models" -> {
                val offset = args.optInt("offset", 0)
                if (offset < 0) return errorResult("INVALID_ARGUMENTS", "offset must be non-negative.")
                AgentModelClient.ToolResult(content = modelListProvider(offset).toString())
            }

            "list" -> {
                val profiles = SubagentProfileCatalog.listAll()
                val items = JSONArray().also { array ->
                    profiles.forEach { profile ->
                        array.put(
                            JSONObject()
                                .put("name", profile.name)
                                .put("builtin", profile.builtin)
                                .put("description", profile.summary)
                                .put("when_to_use", profile.whenToUse)
                                .put("tools", JSONArray(profile.toolHighlights)),
                        )
                    }
                }
                AgentModelClient.ToolResult(
                    content = JSONObject()
                        .put("ok", true)
                        .put("action", "list")
                        .put("agents_dir", SubagentProfileCatalog.defaultAgentsDir().absolutePath)
                        .put("profiles", items)
                        .toString(),
                )
            }

            "get" -> {
                val name = args.optString("name").trim().lowercase()
                if (name.isEmpty()) return errorResult("INVALID_ARGUMENTS", "get 需要提供 name")
                val profile = SubagentProfileCatalog.get(name)
                    ?: return errorResult("SUBAGENT_NOT_FOUND", "未找到子代理 Profile：$name")
                AgentModelClient.ToolResult(
                    content = JSONObject()
                        .put("ok", true)
                        .put("action", "get")
                        .put("name", profile.name)
                        .put("builtin", profile.builtin)
                        .put("description", profile.summary)
                        .put("when_to_use", profile.whenToUse)
                        .put("tools", JSONArray(profile.toolHighlights))
                        .put("disallowed_tools", JSONArray(profile.disallowedTools.toList()))
                        .put("prompt", profile.roleInstruction)
                        .apply { profile.filePath?.let { put("file_path", it) } }
                        .toString(),
                )
            }

            "save" -> {
                val name = args.optString("name").trim().lowercase()
                val description = args.optString("description").trim()
                val whenToUse = args.optString("when_to_use").trim()
                val prompt = args.optString("prompt").trim()
                val tools = args.optJSONArray("tools").toStringList()
                val disallowedTools = args.optJSONArray("disallowed_tools").toStringList()
                runCatching {
                    SubagentProfileCatalog.saveCustomProfile(
                        name = name,
                        description = description,
                        whenToUse = whenToUse,
                        tools = tools,
                        disallowedTools = disallowedTools,
                        prompt = prompt,
                    )
                }.fold(
                    onSuccess = { saved ->
                        AgentModelClient.ToolResult(
                            content = JSONObject()
                                .put("ok", true)
                                .put("action", "save")
                                .put("name", saved.name)
                                .put("description", saved.summary)
                                .put("tools", JSONArray(saved.toolHighlights))
                                .put("file_path", saved.filePath.orEmpty())
                                .put("message", "已保存自定义子代理 \"${saved.name}\"，现在可直接通过 subagent(subagent_type=\"${saved.name}\", ...) 调用。")
                                .toString(),
                        )
                    },
                    onFailure = { error ->
                        errorResult("SUBAGENT_SAVE_FAILED", error.message ?: "保存自定义子代理失败")
                    },
                )
            }

            "delete" -> {
                val name = args.optString("name").trim().lowercase()
                if (name.isEmpty()) return errorResult("INVALID_ARGUMENTS", "delete 需要提供 name")
                if (name in SubagentProfile.BUILTIN_NAMES) {
                    return errorResult("BUILTIN_SUBAGENT_IMMUTABLE", "内置子代理 ($name) 不可删除")
                }
                val deleted = SubagentProfileCatalog.deleteCustomProfile(name)
                if (!deleted) {
                    return errorResult("SUBAGENT_NOT_FOUND", "未找到可删除的自定义子代理：$name")
                }
                AgentModelClient.ToolResult(
                    content = JSONObject()
                        .put("ok", true)
                        .put("action", "delete")
                        .put("name", name)
                        .toString(),
                )
            }

            else -> errorResult("INVALID_ARGUMENTS", "未知的 action：$action（可选：list, list_models, get, save, delete）")
        }
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return (0 until length())
            .mapNotNull { optString(it)?.trim()?.takeIf(String::isNotEmpty) }
    }

    private fun errorResult(code: String, message: String): AgentModelClient.ToolResult =
        AgentModelClient.ToolResult(
            content = JSONObject()
                .put("ok", false)
                .put("code", code)
                .put("message", message)
                .toString(),
        )

    private class StepTracker(
        private val subagentId: String,
        private val subagentType: String,
        private val description: String,
        private val prompt: String,
        private val model: String,
        private val resumed: Boolean,
    ) {
        private val lock = Any()
        private val steps = mutableListOf<SubagentStepSnapshot>()
        private var totalToolSteps = 0
        private var status = SubagentActivitySnapshot.STATUS_RUNNING
        private var background = false
        private var currentAction = AppStrings.get(R.string.subagent_i18n_action_thinking, "正在思考…")
        private val roundTexts = linkedMapOf<Int, StringBuilder>()
        private var finalOutput = ""
        private var errorText: String? = null
        private var latestTurnUsage: AgentTokenUsage? = null
        private var pendingStepUsage: AgentTokenUsage? = null
        private var compactionInputTokens = 0
        private var compactionCachedTokens = 0
        private var compactionCacheWriteTokens = 0
        private var compactionOutputTokens = 0
        private var compactionReasoningTokens = 0
        private var compactionLlmMs = 0L

        fun onChildEvent(event: AgentEvent): Boolean = synchronized(lock) {
            when (event) {
                is AgentEvent.RoundStarted -> {
                    pendingStepUsage = null
                    currentAction = if (event.round <= 1) {
                        AppStrings.get(R.string.subagent_i18n_action_thinking, "正在思考…")
                    } else {
                        AppStrings.get(R.string.subagent_i18n_action_thinking_round, "第 %1\$d 轮思考…", event.round)
                    }
                    true
                }

                is AgentEvent.AssistantBlockDelta -> when (event.kind) {
                    AgentEvent.AssistantBlockKind.THINKING -> {
                        val stepId = "thinking-${event.round}-${event.index}"
                        val existingIndex = steps.indexOfFirst { it.id == stepId }
                        if (existingIndex >= 0) {
                            val current = steps[existingIndex]
                            steps[existingIndex] = current.copy(
                                detail = (current.detail + event.delta).takeLastUtf16Safe(MAX_STEP_DETAIL_CHARS),
                                status = SubagentStepSnapshot.STATUS_RUNNING,
                            )
                        } else {
                            steps += SubagentStepSnapshot(
                                id = stepId,
                                kind = SubagentStepSnapshot.KIND_THINKING,
                                title = AppStrings.get(R.string.subagent_i18n_step_thinking, "思考"),
                                detail = event.delta.takeLastUtf16Safe(MAX_STEP_DETAIL_CHARS),
                                status = SubagentStepSnapshot.STATUS_RUNNING,
                            )
                        }
                        currentAction = AppStrings.get(R.string.subagent_i18n_action_thinking, "正在思考…")
                        false
                    }

                    AgentEvent.AssistantBlockKind.TEXT -> {
                        roundTexts.getOrPut(event.round) { StringBuilder() }.append(event.delta)
                        currentAction = AppStrings.get(R.string.subagent_i18n_action_summarizing, "正在整理汇报…")
                        false
                    }

                    AgentEvent.AssistantBlockKind.TOOL_CALL -> false
                }

                is AgentEvent.AssistantBlockEnd -> when (event.kind) {
                    AgentEvent.AssistantBlockKind.THINKING -> {
                        val stepId = "thinking-${event.round}-${event.index}"
                        val existingIndex = steps.indexOfFirst { it.id == stepId }
                        if (existingIndex >= 0) {
                            val current = steps[existingIndex]
                            steps[existingIndex] = current.copy(
                                detail = (event.replacementContent ?: current.detail)
                                    .trim()
                                    .takeLastUtf16Safe(MAX_STEP_DETAIL_CHARS),
                                status = SubagentStepSnapshot.STATUS_SUCCESS,
                            )
                        }
                        true
                    }

                    AgentEvent.AssistantBlockKind.TEXT -> {
                        if (event.replacementContent != null) {
                            roundTexts[event.round] = StringBuilder(event.replacementContent)
                        }
                        true
                    }

                    AgentEvent.AssistantBlockKind.TOOL_CALL -> false
                }

                is AgentEvent.ToolStarted -> {
                    finishRunningThinkingSteps()
                    val stepId = "tool-${event.round}-${event.toolCallId}"
                    val title = event.argsPreview.ifBlank { event.name }
                    val detail = event.command?.trim().orEmpty().takeUtf16Safe(MAX_STEP_DETAIL_CHARS)
                    if (steps.none { it.id == stepId }) {
                        totalToolSteps += 1
                        steps += SubagentStepSnapshot(
                            id = stepId,
                            kind = SubagentStepSnapshot.KIND_TOOL,
                            title = title,
                            detail = detail,
                            status = SubagentStepSnapshot.STATUS_RUNNING,
                            toolName = event.name,
                        )
                    }
                    currentAction = title
                    true
                }

                is AgentEvent.ToolFinished -> {
                    val stepId = "tool-${event.round}-${event.toolCallId}"
                    val existingIndex = steps.indexOfLast { it.id == stepId }
                    val stepStatus = if (event.success == false) {
                        SubagentStepSnapshot.STATUS_FAILED
                    } else {
                        SubagentStepSnapshot.STATUS_SUCCESS
                    }
                    if (existingIndex >= 0) {
                        val current = steps[existingIndex]
                        val combinedDetail = listOfNotNull(
                            current.detail.takeIf { it.isNotBlank() },
                            event.resultSummary.trim().takeIf { it.isNotBlank() },
                        ).joinToString("\n").takeUtf16Safe(MAX_STEP_DETAIL_CHARS)
                        steps[existingIndex] = current.copy(
                            status = stepStatus,
                            detail = combinedDetail,
                        )
                    }
                    currentAction = AppStrings.get(R.string.subagent_i18n_action_analyzing, "正在分析结果…")
                    true
                }

                is AgentEvent.UsageReceived -> {
                    if (event.usage.stepCount != null) {
                        latestTurnUsage = event.usage
                        pendingStepUsage = null
                    } else {
                        pendingStepUsage = event.usage
                    }
                    false
                }

                is AgentEvent.ContextCompaction -> {
                    if (event.phase == AgentEvent.ContextCompaction.PHASE_COMPLETED) {
                        event.usage?.let { usage ->
                            compactionInputTokens += usage.inputTokens ?: 0
                            compactionCachedTokens += usage.cachedTokens ?: 0
                            compactionCacheWriteTokens += usage.cacheWriteTokens ?: 0
                            compactionOutputTokens += usage.outputTokens ?: 0
                            compactionReasoningTokens += usage.reasoningTokens ?: 0
                            compactionLlmMs += usage.llmMs ?: 0L
                        }
                    }
                    false
                }

                else -> false
            }
        }

        fun markBackground() = synchronized(lock) {
            background = true
        }

        fun markCompleted(content: String) = synchronized(lock) {
            finishRunningThinkingSteps()
            status = SubagentActivitySnapshot.STATUS_COMPLETED
            finalOutput = content.trim().takeUtf16Safe(MAX_OUTPUT_CHARS)
            val tools = toolCount()
            currentAction = if (tools > 0) {
                AppStrings.get(R.string.subagent_completed_with_tools, "完成 · %1\$d 次工具调用", tools)
            } else {
                AppStrings.get(R.string.subagent_status_completed, "完成")
            }
        }

        fun markFailed(error: String, partial: String) = synchronized(lock) {
            finishAllRunningSteps(SubagentStepSnapshot.STATUS_FAILED)
            status = SubagentActivitySnapshot.STATUS_FAILED
            errorText = error.takeUtf16Safe(1_000)
            if (partial.isNotBlank()) finalOutput = partial.takeUtf16Safe(MAX_OUTPUT_CHARS)
            currentAction = error.lineSequence().firstOrNull()?.takeUtf16Safe(80)
                ?: AppStrings.get(R.string.subagent_i18n_action_failed, "执行失败")
        }

        fun markCancelled(partial: String) = synchronized(lock) {
            finishAllRunningSteps(SubagentStepSnapshot.STATUS_FAILED)
            status = SubagentActivitySnapshot.STATUS_CANCELLED
            val stopped = AppStrings.get(R.string.subagent_status_stopped, "已停止")
            errorText = stopped
            if (partial.isNotBlank()) finalOutput = partial.takeUtf16Safe(MAX_OUTPUT_CHARS)
            currentAction = stopped
        }

        fun partialOutput(): String = synchronized(lock) {
            if (finalOutput.isNotBlank()) return finalOutput
            roundTexts.values
                .map { it.toString().trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n\n")
                .takeLastUtf16Safe(MAX_OUTPUT_CHARS)
        }

        fun toolCount(): Int = synchronized(lock) {
            totalToolSteps
        }

        fun snapshot(): SubagentActivitySnapshot = synchronized(lock) {
            val liveOutput = if (finalOutput.isNotBlank()) {
                finalOutput
            } else {
                roundTexts.values.lastOrNull()?.toString()?.trim().orEmpty().takeLastUtf16Safe(MAX_OUTPUT_CHARS)
            }
            val settled = latestTurnUsage
            val pending = pendingStepUsage
            val totalInput = (settled?.inputTokens ?: 0) + (pending?.inputTokens ?: 0) + compactionInputTokens
            val totalCached = (settled?.cachedTokens ?: 0) + (pending?.cachedTokens ?: 0) + compactionCachedTokens
            val totalCacheWrite = (settled?.cacheWriteTokens ?: 0) + (pending?.cacheWriteTokens ?: 0) + compactionCacheWriteTokens
            val totalOutput = (settled?.outputTokens ?: 0) + (pending?.outputTokens ?: 0) + compactionOutputTokens
            val totalReasoning = (settled?.reasoningTokens ?: 0) + (pending?.reasoningTokens ?: 0) + compactionReasoningTokens
            val totalLlmMs = (settled?.llmMs ?: 0L) + (pending?.llmMs ?: 0L) + compactionLlmMs
            val usageSnapshot = if (
                totalInput > 0 || totalCached > 0 || totalCacheWrite > 0 || totalOutput > 0 || totalLlmMs > 0L
            ) {
                SubagentUsageSnapshot(
                    inputTokens = totalInput,
                    cachedTokens = totalCached,
                    cacheWriteTokens = totalCacheWrite,
                    outputTokens = totalOutput,
                    reasoningTokens = totalReasoning,
                    llmMs = totalLlmMs,
                )
            } else null
            val retainedSteps = steps.takeLast(MAX_STEPS)
            SubagentActivitySnapshot(
                subagentId = subagentId,
                subagentType = subagentType,
                description = description,
                prompt = prompt,
                model = model,
                resumed = resumed,
                background = background,
                status = status,
                currentAction = currentAction,
                steps = retainedSteps,
                output = liveOutput,
                error = errorText,
                usage = usageSnapshot,
                totalToolSteps = totalToolSteps,
                omittedSteps = (steps.size - retainedSteps.size).coerceAtLeast(0),
            )
        }

        private fun finishRunningThinkingSteps() {
            for (index in steps.indices) {
                val step = steps[index]
                if (step.kind == SubagentStepSnapshot.KIND_THINKING &&
                    step.status == SubagentStepSnapshot.STATUS_RUNNING
                ) {
                    steps[index] = step.copy(status = SubagentStepSnapshot.STATUS_SUCCESS)
                }
            }
        }

        private fun finishAllRunningSteps(terminalStatus: String) {
            for (index in steps.indices) {
                val step = steps[index]
                if (step.status == SubagentStepSnapshot.STATUS_RUNNING) {
                    steps[index] = step.copy(status = terminalStatus)
                }
            }
        }
    }

    companion object {
        /** 子代理工作线程：按需创建、空闲回收；守护线程不阻止进程退出。 */
        private val childPool: ExecutorService = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "maple-subagent").apply { isDaemon = true }
        }
        private const val PROGRESS_THROTTLE_NANOS = 200_000_000L
        private const val MAX_SNAPSHOT_PROMPT_CHARS = 4_000
        private const val MAX_STEP_DETAIL_CHARS = 2_000
        private const val MAX_OUTPUT_CHARS = 12_000
        private const val MAX_STEPS = 48
    }
}
