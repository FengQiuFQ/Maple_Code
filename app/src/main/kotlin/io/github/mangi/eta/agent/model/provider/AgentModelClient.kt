package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.agent.plugin.PluginModelCatalog
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.memory.AgentMemoryContext
import io.github.mangi.eta.agent.skill.SkillContext
import io.github.mangi.eta.agent.skill.SkillReferenceProjection
import io.github.mangi.eta.agent.lore.ContextExtensionsRunContext
import io.github.mangi.eta.agent.roleplay.RoleplayRunContext
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.AgentLogger
import io.github.mangi.eta.agent.tool.AgentToolCapabilities
import io.github.mangi.eta.agent.tool.AgentToolRequirements
import io.github.mangi.eta.data.model.AnthropicProviderSetting
import io.github.mangi.eta.data.model.CustomBody
import io.github.mangi.eta.data.model.CustomHeader
import io.github.mangi.eta.data.model.GeminiEndpointMode
import io.github.mangi.eta.data.model.GeminiProviderSetting
import io.github.mangi.eta.data.model.OpenAiEndpointMode
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderTypes
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.provider.BuiltinProviders
import io.github.mangi.eta.data.provider.GeminiModelCapabilities
import io.github.mangi.eta.data.provider.ProviderSourceRegistry
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import io.github.mangi.eta.agent.terminal.TerminalExecutionContext
import io.github.mangi.eta.agent.terminal.linux.CustomLinuxTool
import io.github.mangi.eta.agent.terminal.linux.CustomLinuxTools
import org.json.JSONArray
import org.json.JSONObject
import io.github.mangi.eta.agent.model.AgentContextSnapshot
import io.github.mangi.eta.agent.model.AgentBackgroundWork
import io.github.mangi.eta.agent.model.AgentGoalContinuation
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.AgentLoop
import io.github.mangi.eta.agent.model.AgentPromptBuilder
import io.github.mangi.eta.agent.model.AgentToolDiscovery
import io.github.mangi.eta.agent.phone.MapleDiveGuidance
import io.github.mangi.eta.agent.phone.MapleDivePlan
import io.github.mangi.eta.agent.model.AgentWorkGuidance
import io.github.mangi.eta.agent.model.AgentToolBatchRecovery
import io.github.mangi.eta.agent.model.AssistantScreenContextProjection
import io.github.mangi.eta.agent.model.catalog.AgentToolCatalog
import io.github.mangi.eta.agent.model.format.AgentTraceFormatter
import io.github.mangi.eta.agent.model.provider.gemini.GeminiEphemeralState

internal object AgentModelClient {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }
    private val traceFormatter = AgentTraceFormatter()

    fun loadConfig(): ModelConfig {
        val runtimeJson = Prefs.getString(Prefs.Keys.AGENT_RUNTIME_CONFIG_JSON)
        if (runtimeJson.isNotBlank()) {
            runCatching {
                json.decodeFromString<ModelConfig>(runtimeJson)
            }.getOrNull()?.let { runtime ->
                val thinkingAllowed = Prefs.isEnabled(Prefs.Keys.AGENT_THINKING_ENABLED)
                val effort = if (thinkingAllowed) {
                    runtime.effectiveReasoningEffort
                } else {
                    ReasoningEffort.OFF
                }
                return runtime.copy(
                    terminalTools = Prefs.isEnabled(Prefs.Keys.AGENT_TERMINAL_TOOLS),
                    browserTools = Prefs.isEnabled(Prefs.Keys.AGENT_BROWSER_TOOLS),
                    deviceDirectTools = Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_DIRECT_TOOLS),
                    deviceSensitiveReadTools =
                        Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_READ_TOOLS),
                    deviceSensitiveActionTools =
                        Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_ACTION_TOOLS),
                    thinkingEnabled = effort.enablesReasoning,
                    reasoningEffort = effort,
                    autoCompactionEnabled = Prefs.isEnabled(Prefs.Keys.AGENT_AUTO_COMPACTION_ENABLED),
                    subagentTools = Prefs.isEnabled(Prefs.Keys.AGENT_SUBAGENT_ENABLED),
                )
            }
        }
        return ModelConfig(
            providerId = "builtin-openai",
            providerName = "OpenAI",
            providerType = ProviderTypes.OPENAI_COMPATIBLE,
            providerSourceType = ProviderSourceRegistry.resolve(
                providerId = "builtin-openai",
                baseUrl = "https://api.openai.com/v1",
                providerType = ProviderTypes.OPENAI_COMPATIBLE,
            ),
            baseUrl = "https://api.openai.com/v1",
            apiKey = "",
            model = "gpt-5.5",
            modelDisplayName = "GPT-5.5",
            systemPrompt = BuiltinProviders.DEFAULT_SYSTEM_PROMPT,
            autoCompactionEnabled = Prefs.isEnabled(Prefs.Keys.AGENT_AUTO_COMPACTION_ENABLED),
            subagentTools = Prefs.isEnabled(Prefs.Keys.AGENT_SUBAGENT_ENABLED),
            terminalTools = Prefs.isEnabled(Prefs.Keys.AGENT_TERMINAL_TOOLS),
            browserTools = Prefs.isEnabled(Prefs.Keys.AGENT_BROWSER_TOOLS),
            deviceDirectTools = Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_DIRECT_TOOLS),
            deviceSensitiveReadTools =
                Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_READ_TOOLS),
            deviceSensitiveActionTools =
                Prefs.isEnabled(Prefs.Keys.AGENT_DEVICE_SENSITIVE_ACTION_TOOLS),
            thinkingEnabled = Prefs.isEnabled(Prefs.Keys.AGENT_THINKING_ENABLED),
            reasoningEffort = ReasoningEffort.fromLegacy(
                Prefs.isEnabled(Prefs.Keys.AGENT_THINKING_ENABLED)
            ),
        )
    }

    fun complete(
        config: ModelConfig,
        prompt: String,
        toolExecutor: ToolExecutor,
        images: List<ModelImage> = emptyList(),
        history: List<ConversationMessage> = emptyList(),
        provider: AgentProviderClient = ProviderClientFactory.getClient(config),
        runController: AgentRunController = AgentRunController(),
        skillContext: SkillContext = SkillContext.EMPTY,
        skillReferences: SkillReferenceProjection? = null,
        pluginContext: io.github.mangi.eta.agent.plugin.PluginRunContext? = null,
        mcpReferences: io.github.mangi.eta.agent.mcp.McpReferenceProjection? = null,
        memoryContext: AgentMemoryContext = AgentMemoryContext.DISABLED,
        additionalTools: JSONArray = JSONArray(),
        executionContext: TerminalExecutionContext? = null,
        capabilitiesProvider: () -> AgentToolCapabilities = { AgentToolCapabilities(rootAvailable = false) },
        sessionId: String = java.util.UUID.randomUUID().toString(),
        compactOnly: Boolean = false,
        operationId: String = sessionId,
        initialUserMessageId: String = "user-$operationId",
        initialSupplementIndex: Int = 0,
        roleplayContext: RoleplayRunContext? = null,
        extensionContext: ContextExtensionsRunContext? = null,
        rewriteReply: Boolean = false,
        assistantScreenContext: String = "",
        extraSystemContext: String = "",
        mapleDive: Boolean = false,
        logger: AgentLogger? = null,
        toolFilter: ((JSONArray) -> JSONArray)? = null,
        goalContinuation: AgentGoalContinuation? = null,
        backgroundWork: AgentBackgroundWork? = null,
        onContextSnapshot: (AgentContextSnapshot) -> Unit = {},
        onTranscript: (List<ConversationMessage>) -> Unit = {},
        onEvent: (AgentEvent) -> Unit = {}
    ): ModelResponse.Text {
        config.validate()
        val dive = mapleDive && !compactOnly && !rewriteReply
        fun currentCapabilities(): AgentToolCapabilities {
            val current = capabilitiesProvider()
            return if (dive && !current.mapleDive) current.copy(mapleDive = true, phoneControlEnabled = true) else current
        }
        // 缓存仅属于本次运行。动态过滤器仍逐轮执行，实际工具权限仍在调用前复核。
        var catalogCapabilities: AgentToolCapabilities? = null
        var catalogDisabledTools = emptySet<String>()
        var catalogCustomTools = emptyList<CustomLinuxTool>()
        var cachedCatalog: JSONArray? = null
        fun toolsFor(capabilities: AgentToolCapabilities): JSONArray {
            if (rewriteReply) return JSONArray()
            val disabledTools = Prefs.disabledTools()
            val customTools = if (config.terminalTools && Prefs.isToolEnabledInSet("terminal", disabledTools)) {
                CustomLinuxTools.current()
            } else emptyList()
            if (toolFilter == null && catalogCapabilities == capabilities &&
                catalogDisabledTools == disabledTools && catalogCustomTools == customTools
            ) {
                cachedCatalog?.let { return it }
            }
            val tools = AgentToolCatalog.build(
                terminalTools = config.terminalTools,
                browserTools = config.browserTools,
                deviceDirectTools = config.deviceDirectTools,
                deviceSensitiveReadTools = config.deviceSensitiveReadTools,
                deviceSensitiveActionTools = config.deviceSensitiveActionTools,
                skillGitHubDiscovery = true,
                skillGitHubInstall = true,
                memoryTools = memoryContext.enabled,
                memoryWritable = roleplayContext == null,
                capabilities = capabilities,
                localWebSearch = !config.usesHostedWebSearch,
                disabledTools = disabledTools,
                customLinuxTools = customTools,
            )
            for (index in 0 until additionalTools.length()) {
                val tool = additionalTools.optJSONObject(index) ?: continue
                val name = toolName(tool).orEmpty()
                val unavailable = capabilities.unavailableCode(name)
                if (unavailable != "PHONE_CONTROL_OFF" && unavailable != "ACCESSIBILITY_UNAVAILABLE") tools.put(tool)
            }
            if (toolFilter != null) {
                val filtered = toolFilter.invoke(tools)
                return if (dive) MapleDiveGuidance.projectTools(filtered, capabilities.artseek) else filtered
            }
            if (dive) MapleDiveGuidance.projectTools(tools, capabilities.artseek)
            catalogCapabilities = capabilities
            catalogDisabledTools = disabledTools
            catalogCustomTools = customTools
            cachedCatalog = tools
            return tools
        }
        val initialCapabilities = currentCapabilities()
        val tools = toolsFor(initialCapabilities)
        val mcp = mcpReferences?.takeUnless { rewriteReply || compactOnly }
        val discoveryTask = prompt + mcp?.requestedTools(prompt).orEmpty().joinToString(" ", prefix = " ") { "[tool:$it]" }
        val discovery = AgentToolDiscovery(tools, history, discoveryTask,
            directTools = if (dive) MapleDiveGuidance.directTools else AgentToolDiscovery.coreNames,
        ) { selected ->
            AgentWorkGuidance.forDiscoveredTools(config, selected, capabilitiesProvider().rootAvailable, executionContext)
        }
        val initialVisibleTools = discovery.update(tools)
        val references = skillReferences?.takeIf {
            !rewriteReply && !compactOnly && "skills_read" in toolNames(initialVisibleTools)
        }
        val autoUpdateMemory = memoryContext.enabled && roleplayContext == null && !compactOnly && !rewriteReply &&
            Prefs.memoryAutoUpdateEnabled()
        fun systemMessages(capabilities: AgentToolCapabilities, names: Set<String>) = AgentPromptBuilder.buildSystemMessages(
            config, skillContext, memoryContext, capabilities.rootAvailable, names, roleplayContext, executionContext,
            extraSystemContext, rewriteReply = rewriteReply, autoUpdateMemory = autoUpdateMemory,
            dynamicTools = true,
            phoneControlEnabled = capabilities.phoneControlEnabled,
            mapleDive = dive,
            artseek = capabilities.artseek,
        )
        var publishedNames = toolNames(tools)
        var activeNames = publishedNames
        val messages = systemMessages(initialCapabilities, toolNames(initialVisibleTools))
        // 旧 history 中的无效消息可能被跳过，追加前直接记录边界，不再重复构建系统提示。
        val systemCount = messages.length()
        AgentPromptBuilder.appendConversation(messages, prompt, images, history)
        if (rewriteReply) {
            messages.put(messages.length() - 1, AgentConversationCodec.userTextMessage(
                "请只改写下面这条角色回复，保持已有事实与实际工具结果，以当前角色设定改善表达。" +
                    "这不是重新执行任务；不得调用任何工具、重读设备、更新记忆或编造缺失证据。只输出替代正文。\n" +
                    "<reply_to_rewrite>\n$prompt\n</reply_to_rewrite>",
            ))
        } else if (!compactOnly) {
            messages.getJSONObject(messages.length() - 1).put("_eta_message_id", initialUserMessageId)
            references?.bind(initialUserMessageId, prompt)
            mcp?.bind(initialUserMessageId, prompt)
            AssistantScreenContextProjection.attach(messages.getJSONObject(messages.length() - 1), assistantScreenContext)
        }
        if (!compactOnly && config.providerType == ProviderTypes.GEMINI) {
            GeminiEphemeralState.markRunStart(messages.getJSONObject(messages.length() - 1))
        }
        if (compactOnly) messages.remove(messages.length() - 1)
        val transcript = JSONArray()
        onEvent(
            AgentEvent.RunStarted(
                initialImages = images.size,
                initialImageBytes = images.sumOf { it.bytes },
                toolCount = initialVisibleTools.length(),
                terminalTools = config.terminalTools
            )
        )
        // 工具目录与系统提示都是请求前缀，按轮重算会让一次瞬时状态抖动废掉整段缓存。
        // Root 授权或手机操控开关真正变化时整体重建；其余能力只增不减，执行时再核对。
        var promptRootAvailable = initialCapabilities.rootAvailable
        var promptPhoneControlEnabled = initialCapabilities.phoneControlEnabled
        var publishedTools = tools
        var comparedTools = tools
        fun toolsForRound(): JSONArray {
            val capabilities = currentCapabilities()
            val fresh = toolsFor(capabilities)
            if (toolFilter == null && fresh === comparedTools) return discovery.update(publishedTools)
            comparedTools = fresh
            activeNames = toolNames(fresh)
            publishedTools = if (dive || capabilities.rootAvailable != promptRootAvailable ||
                capabilities.phoneControlEnabled != promptPhoneControlEnabled
            ) {
                fresh
            } else {
                val added = (0 until fresh.length()).map(fresh::getJSONObject).filter { toolName(it) !in publishedNames }
                if (added.isEmpty()) return discovery.update(publishedTools)
                JSONArray(publishedTools.toString()).also { merged -> added.forEach(merged::put) }
            }
            promptRootAvailable = capabilities.rootAvailable
            promptPhoneControlEnabled = capabilities.phoneControlEnabled
            publishedNames = toolNames(publishedTools)
            val visible = discovery.update(publishedTools)
            val prefix = systemMessages(capabilities, toolNames(visible))
            check(prefix.length() == systemCount)
            for (index in 0 until systemCount) messages.put(index, prefix.getJSONObject(index))
            return visible
        }
        val loop = AgentLoop(
            transcript = transcript,
            systemCount = systemCount,
            operationId = operationId,
            onContextSnapshot = if (rewriteReply) ({ _ -> }) else onContextSnapshot,
            onTranscript = onTranscript,
            sessionId = sessionId,
            config = config,
            messages = messages,
            tools = initialVisibleTools,
            provider = provider,
            // 目录可能保留短暂失效的能力，可见不等于可用：执行前用同一规则复核，
            // 中途失去的能力返回与目录过滤一致的错误码，而不是让底层接口给出含糊的失败。
            toolExecutor = AgentModelClient.ToolExecutor { call ->
                val disabled = Prefs.disabledTools()
                if (call.name == AgentToolDiscovery.SEARCH) {
                    val current = currentCapabilities()
                    return@ToolExecutor discovery.search(call.argumentsJson) { name ->
                        val unavailable = current.unavailableCode(name)
                        name in activeNames && Prefs.isToolEnabledInSet(name, disabled) &&
                            (unavailable == null || unavailable == "UNKNOWN_TOOL")
                    }
                }
                if (!Prefs.isToolEnabledInSet(call.name, disabled)) {
                    return@ToolExecutor ToolResult(JSONObject().put("ok", false).put("code", "TOOL_DISABLED")
                        .put("message", "该工具已关闭，本次未执行").toString())
                }
                val unavailable = if (AgentToolRequirements.find(call.name) != null || call.name == "android_shell") {
                    currentCapabilities().unavailableCode(call.name).takeUnless { it == "UNKNOWN_TOOL" }
                } else null
                if (unavailable == null && call.name !in activeNames) {
                    ToolResult(JSONObject().put("ok", false).put("code", "TOOL_NOT_AVAILABLE")
                        .put("message", "该工具当前不可用，本次未执行").toString())
                } else if (unavailable == null) {
                    if (dive && call.name == MapleDivePlan.NAME) {
                        toolExecutor.execute(call.copy(planLaunchAvailable = "launch_app" in activeNames &&
                            Prefs.isToolEnabledInSet("launch_app", disabled)))
                    } else toolExecutor.execute(call)
                } else {
                    ToolResult(
                        JSONObject().put("ok", false).put("code", unavailable)
                            .put("message", if (dive && unavailable == "ACCESSIBILITY_UNAVAILABLE") {
                                AppStrings.get(R.string.maple_dive_accessibility_required, "无障碍服务未连接，请在系统设置中开启。")
                            } else if (unavailable == "PHONE_CONTROL_OFF") {
                                AppStrings.get(R.string.maple_phone_mode_need_switch, "手机操控未开启。打开后才会执行屏幕操作。")
                            } else "该工具当前不可用（$unavailable），本次未执行").toString(),
                    )
                }
            },
            runController = runController,
            traceFormatter = traceFormatter,
            onEvent = onEvent,
            purpose = if (rewriteReply) ProviderRequestPurpose.REPLY_REWRITE else ProviderRequestPurpose.CHAT,
            roleplayContext = roleplayContext,
            extensionContext = extensionContext,
            skillReferences = references,
            pluginContext = pluginContext.takeUnless { rewriteReply || compactOnly },
            mcpReferences = mcp,
            initialSupplementIndex = initialSupplementIndex,
            toolsForRound = ::toolsForRound,
            executionToolNames = discovery::executionNames,
            resolveToolCall = discovery::resolve,
            goalContinuation = goalContinuation.takeUnless { rewriteReply || compactOnly },
            backgroundWork = backgroundWork.takeUnless { rewriteReply || compactOnly },
            mapleDive = dive,
            logger = logger,
        )
        val result = try {
            if (compactOnly) loop.compactOnly() else loop.run()
        } catch (throwable: Throwable) {
            throw AgentModelExecutionException(
                cause = throwable,
                contextSnapshot = if (rewriteReply) null else loop.contextSnapshot(),
                reasoningContent = loop.reasoningSnapshot(),
                transcript = AgentToolBatchRecovery.completeInterrupted(AgentConversationCodec.transcript(
                    transcript,
                    0,
                    loop.sensitiveToolCallIdsSnapshot(),
                )),
            )
        }
        return ModelResponse.Text(
            content = result.content,
            showCaption = result.showCaption,
            contextSnapshot = if (rewriteReply) null else loop.contextSnapshot(),
            reasoningContent = result.reasoningContent,
            transcript = AgentConversationCodec.transcript(
                transcript,
                0,
                result.sensitiveToolCallIds,
            ),
        )
    }

    private fun toolName(tool: JSONObject): String? = tool.optJSONObject("function")?.optString("name")

    private fun toolNames(tools: JSONArray): Set<String> =
        (0 until tools.length()).mapNotNullTo(mutableSetOf()) { toolName(tools.getJSONObject(it)) }

    private fun ModelConfig.validate() {
        require(authMode == PluginModelCatalog.AUTH_MODE || baseUrl.isNotBlank()) {
            AppStrings.get(R.string.model_err_base_url_required, "请先配置 API 地址")
        }
        when {
            authMode == PluginModelCatalog.AUTH_MODE -> require(
                apiKey.isEmpty() && baseUrl.isEmpty() &&
                    PluginModelCatalog.route(PluginStore.installed.value, providerId, model) != null
            ) { AppStrings.get(R.string.maple_plugin_store_stale, "The plugin is no longer available.") }
            authMode == ProviderAuthModes.API_KEY -> require(apiKey.isNotBlank()) {
                AppStrings.get(R.string.model_err_api_key_required, "请先配置 API Key")
            }
            ProviderAuthModes.isOAuth(authMode) -> {
                require(providerId.isNotBlank()) {
                    AppStrings.get(
                        R.string.model_err_oauth_provider_required,
                        "账号登录缺少服务商标识，请重新选择服务商",
                    )
                }
                require(apiKey.isEmpty()) {
                    AppStrings.get(
                        R.string.model_err_oauth_api_key_forbidden,
                        "账号登录配置不能包含 API Key",
                    )
                }
            }
            else -> error(
                AppStrings.get(R.string.model_err_auth_mode_unsupported, "不支持的服务商认证方式")
            )
        }
        require(model.isNotBlank()) {
            AppStrings.get(R.string.model_err_model_required, "请先配置模型名")
        }
        require(
            reasoningCapabilities?.mandatory != true ||
                effectiveReasoningEffort != ReasoningEffort.OFF
        ) {
            AppStrings.get(
                R.string.model_err_mandatory_thinking,
                "当前模型强制启用思考，不能选择 Off 或禁用思考权限",
            )
        }
        if (extraBodyJson.isNotBlank()) {
            runCatching { JSONObject(extraBodyJson) }
                .getOrElse { throwable ->
                    error(
                        AppStrings.get(
                            R.string.model_err_extra_body_invalid,
                            "额外请求体 JSON 无效：%1\$s",
                            throwable.message ?: throwable.javaClass.simpleName,
                        )
                    )
                }
        }
    }

    fun buildUserHistoryMessage(
        text: String,
        images: List<ModelImage>,
    ): ConversationMessage =
        AgentConversationCodec.durableMessage(AgentConversationCodec.userMessage(text, images))

    internal fun summarizeOpenUriArguments(argumentsJson: String): String =
        traceFormatter.summarizeOpenUriArguments(argumentsJson)

    internal fun summarizeBrowserToolArguments(argumentsJson: String): String =
        traceFormatter.summarizeBrowserArguments(argumentsJson)

    internal fun summarizeToolResult(toolName: String, result: ToolResult): String =
        traceFormatter.summarizeResult(toolName, result)

    @Serializable
    data class ModelConfig(
        val providerId: String = "",
        val providerName: String = "",
        val providerType: String = ProviderTypes.OPENAI_COMPATIBLE,
        val providerSourceType: String = "",
        val baseUrl: String,
        val apiKey: String,
        val model: String,
        val modelDisplayName: String = "",
        val contextWindow: Int? = null,
        val systemPrompt: String,
        val anthropicVersion: String = AnthropicProviderSetting.DEFAULT_ANTHROPIC_VERSION,
        val openAiEndpointMode: String = OpenAiEndpointMode.CHAT_COMPLETIONS,
        val geminiEndpointMode: String = GeminiEndpointMode.AI_STUDIO,
        val vertexProject: String = "",
        val vertexLocation: String = GeminiProviderSetting.DEFAULT_VERTEX_LOCATION,
        val hostedWebSearchEnabled: Boolean = false,
        val terminalTools: Boolean = false,
        val browserTools: Boolean = true,
        val deviceDirectTools: Boolean = true,
        val deviceSensitiveReadTools: Boolean = false,
        val deviceSensitiveActionTools: Boolean = false,
        val thinkingEnabled: Boolean = false,
        val reasoningEffort: ReasoningEffort? = null,
        val reasoningCapabilities: ModelReasoningCapabilities? = null,
        val extraBodyJson: String = "",
        val customHeaders: List<CustomHeader> = emptyList(),
        val customBody: List<CustomBody> = emptyList(),
        val autoCompactionEnabled: Boolean = Prefs.Keys.BOOLEAN_DEFAULTS.getValue(Prefs.Keys.AGENT_AUTO_COMPACTION_ENABLED),
        val subagentTools: Boolean = Prefs.Keys.BOOLEAN_DEFAULTS.getValue(Prefs.Keys.AGENT_SUBAGENT_ENABLED),
        val authMode: String = ProviderAuthModes.API_KEY,
        /** 本轮按 Ultra 编排：最高思考强度、开放子代理委派，并在系统上下文追加编排指引。 */
        val ultraMode: Boolean = false,
        val isImageGeneration: Boolean = false,
        val supportsImageInput: Boolean = false,
    ) {
        val usesHostedWebSearch: Boolean
            get() = hostedWebSearchEnabled && when (providerType) {
                ProviderTypes.OPENAI_COMPATIBLE -> openAiEndpointMode == OpenAiEndpointMode.RESPONSES
                ProviderTypes.GEMINI -> GeminiEndpointMode.normalize(geminiEndpointMode) == GeminiEndpointMode.AI_STUDIO &&
                    GeminiModelCapabilities.supportsHostedSearch(model)
                else -> false
            }

        val hostedWebSearchToolName: String
            get() = if (providerType == ProviderTypes.GEMINI) "google_search" else "web_search"

        val effectiveReasoningEffort: ReasoningEffort
            get() = reasoningEffort ?: ReasoningEffort.fromLegacy(thinkingEnabled)

        /** 未知窗口不阻断对话：只关闭依赖窗口的自动压缩，手动压缩与服务商溢出错误照常可用。 */
        val knownContextWindow: Int?
            get() = contextWindow?.takeIf { it > 0 }
    }

    @Serializable
    data class ConversationMessage(
        val role: String,
        val content: String = "",
        val contentJson: String = "",
        val toolCallId: String = "",
        val reasoningContent: String = "",
        val toolCallsJson: String = "",
        val contextSummary: Boolean = false,
        val compactedUserTurns: Int = 0,
        val summaryThroughUserTurn: Int = 0,
        val messageId: String = "",
        val compactionArchiveId: String = "",
        val directImageGeneration: Boolean = false,
    )

    fun interface ToolExecutor {
        fun execute(toolCall: ToolCall): ToolResult
    }

    data class ToolCall(
        val id: String,
        val name: String,
        val argumentsJson: String,
        val round: Int = 1,
        /** 仅供本地计划校验，非模型参数；保留完整观察而不请求模型专用的布局补充。 */
        val planObservation: Boolean = false,
        /** 当前流内完整参数的纯解析结果；不序列化、不持久化。 */
        val preparedPlan: MapleDivePlan.Prepared? = null,
        /** 仅执行端按本轮工具目录赋值；模型参数无权启用启动入口。 */
        val planLaunchAvailable: Boolean = false,
        /** 计划需要下一轮推理时，只在最后一个写操作同时采集画面。 */
        val planFeedback: Boolean = false,
    )

    data class ToolResult(
        val content: String,
        val images: List<ModelImage> = emptyList(),
        /**
         * 敏感结果仍会供当前 Agent loop 使用，但工具参数与原始结果不会进入持久会话。
         * 最终 assistant 自己组织的答复不受此标记影响。
         */
        val sensitive: Boolean = false,
        val command: String? = null,
        val isError: Boolean = false,
        /** 仅供第一方界面回放的声明式快照，不进入模型协议。 */
        val presentationJson: String? = null,
        /** 仅由本地计划或主屏前台窗口核验后生成，不从工具返回的 JSON 中解析。 */
        val verifiedPlanReply: String? = null,
    )

    /** 图片引用：入口侧可为本地 URI/路径，进入模型协议前必须解析为远程 URL 或 data URL。 */
    data class ModelImage(
        val reference: String,
        val mimeType: String,
        val bytes: Int,
        val width: Int? = null,
        val height: Int? = null,
        val source: String = "unknown",
        /** 截图已具有可上传编码，跨进程物化时保留字节，不走附件转码。 */
        val preserveOriginal: Boolean = false,
    )

    sealed interface ModelResponse {
        data class Text(
            val content: String,
            val reasoningContent: String = "",
            val transcript: List<ConversationMessage> = emptyList(),
            val contextSnapshot: AgentContextSnapshot? = null,
            val showCaption: Boolean = true,
        ) : ModelResponse
    }

}

internal class AgentModelExecutionException(
    cause: Throwable,
    val reasoningContent: String,
    val transcript: List<AgentModelClient.ConversationMessage>,
    val contextSnapshot: AgentContextSnapshot? = null,
) : RuntimeException((cause as? AgentModelFailure)?.displayMessage ?: cause.message ?: cause.javaClass.simpleName, cause)
