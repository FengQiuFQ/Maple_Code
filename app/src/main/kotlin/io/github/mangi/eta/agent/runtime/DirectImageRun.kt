package io.github.mangi.eta.agent.runtime

import io.github.mangi.eta.R
import io.github.mangi.eta.agent.imagegen.ImageGenRuntimeConfig
import io.github.mangi.eta.agent.imagegen.ImageGenToolCatalog
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.format.AgentTraceFormatter
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentModelExecutionException
import io.github.mangi.eta.agent.model.provider.AgentModelFailure
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.agent.runtime.ipc.AgentUiHandoffPayload
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.model.ImageGenBackend
import io.github.mangi.eta.data.model.ImageGenSettings
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.model.ProviderTypes
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

/** A selected image model executes its own request, without a text-model planning round. */
internal object DirectImageRun {
    fun applies(request: AgentRuntimeWire.RunRequest): Boolean =
        request.operation == AgentRuntimeWire.OP_CHAT && request.config.isImageGeneration

    /** Only generation preferences are inherited; identity and credentials belong to the selected model. */
    fun runtimeConfig(
        config: AgentModelClient.ModelConfig,
        settings: ImageGenSettings,
    ): ImageGenRuntimeConfig {
        val host = config.baseUrl.toHttpUrlOrNull()?.host.orEmpty()
        val backend = when {
            config.providerType == ProviderTypes.GEMINI -> ImageGenBackend.GEMINI
            config.providerSourceType == ProviderSourceTypes.XAI -> ImageGenBackend.XAI
            config.providerSourceType == ProviderSourceTypes.BAILIAN -> ImageGenBackend.QWEN
            config.providerSourceType == ProviderSourceTypes.SILICONFLOW -> ImageGenBackend.SILICONFLOW
            host == "ark.cn-beijing.volces.com" || host.endsWith(".volces.com") -> ImageGenBackend.DOUBAO
            else -> ImageGenBackend.OPENAI_COMPATIBLE
        }
        if (backend == ImageGenBackend.GEMINI && config.model.substringAfterLast('/').startsWith("imagen-", ignoreCase = true)) {
            throw AgentModelExecutionException(
                AgentModelFailure(
                    "IMAGE_MODEL_OPERATION_UNSUPPORTED",
                    false,
                    AppStrings.get(R.string.maple_inference_unsupported, "模型服务不支持此操作。"),
                ),
                "",
                emptyList(),
            )
        }
        return ImageGenRuntimeConfig(
            enabled = true,
            backend = backend,
            model = config.model,
            baseUrl = config.baseUrl,
            apiKey = config.apiKey,
            defaultAspectRatio = settings.defaultAspectRatio,
            defaultResolution = settings.defaultResolution,
            customHeaders = config.customHeaders,
            geminiEndpointMode = config.geminiEndpointMode,
            vertexProject = config.vertexProject,
            vertexLocation = config.vertexLocation,
            openAiQuality = settings.openAi.quality,
            watermark = if (backend == ImageGenBackend.QWEN) settings.qwen.watermark else settings.doubao.watermark,
            promptExtend = settings.qwen.promptExtend,
        )
    }

    fun execute(
        request: AgentRuntimeWire.RunRequest,
        runController: AgentRunController,
        executeTool: (AgentModelClient.ToolCall) -> AgentModelClient.ToolResult,
        onTranscript: (List<AgentModelClient.ConversationMessage>) -> Unit = {},
        onEvent: (AgentEvent) -> Unit,
    ): AgentModelClient.ModelResponse.Text {
        require(applies(request))
        runController.throwIfCancelled()
        val traceFormatter = AgentTraceFormatter()
        val transcript = JSONArray()
        val supportsEdit = runtimeConfig(request.config, ImageGenSettings()).capability.supportsEdit
        var previousImageId = lastGeneratedImageId(request.history)
        var prompt = request.prompt
        var latestUserImages = request.images
        var round = 1
        var supplementIndex = request.handoff
            ?.takeIf { it.source == AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE }
            ?.let { AgentUiHandoffPayload.from(it.payload).lastSupplementIndex } ?: 0
        onEvent(AgentEvent.RunStarted(request.images.size, request.images.sumOf { it.bytes }, 1, false))
        try {
            while (true) {
                runController.throwIfCancelled()
                // The UI already writes the initial user message ahead of the run; only supplements are new transcript entries.
                if (round > 1) {
                    transcript.put(
                        AgentConversationCodec.userMessage(prompt, latestUserImages)
                            .put("_eta_message_id", "user-${request.runId}-supplement-$supplementIndex")
                            .put("_eta_steering", true),
                    )
                }
                val args = JSONObject().put("prompt", prompt).put("count", 1)
                when {
                    latestUserImages.isNotEmpty() ->
                        args.put("reference_images", JSONArray().put("latest_user_images"))
                    supportsEdit && previousImageId != null ->
                        args.put("reference_images", JSONArray().put(previousImageId))
                }
                val call = AgentModelClient.ToolCall(
                    id = "image-${request.runId}-$round",
                    name = ImageGenToolCatalog.TOOL_NAME,
                    argumentsJson = args.toString(),
                    round = round,
                )
                transcript.put(
                    AgentConversationCodec.assistantHistoryMessage(JSONObject(), listOf(call))
                        .put("_eta_message_id", "assistant-${request.runId}-$round")
                        .put("_eta_direct_image", true),
                )
                onTranscript(AgentConversationCodec.transcript(transcript, 0))
                onEvent(AgentEvent.RoundStarted(round, request.history.size + transcript.length()))
                onEvent(
                    AgentEvent.ToolStarted(
                        round, call.id, call.name, traceFormatter.summarizeArguments(call),
                        traceFormatter.displayCommand(call),
                    ),
                )
                val result = executeTool(call)
                runController.throwIfCancelled()
                transcript.put(AgentConversationCodec.toolResultMessage(call, result))
                val durable = AgentConversationCodec.transcript(transcript, 0)
                onTranscript(durable)
                val success = traceFormatter.isSuccessResult(result)
                onEvent(
                    AgentEvent.ToolFinished(
                        round = round,
                        toolCallId = call.id,
                        name = call.name,
                        resultSummary = traceFormatter.summarizeResult(call.name, result),
                        imageCount = result.images.size,
                        imageBytes = result.images.sumOf { it.bytes },
                        success = success,
                        command = result.command,
                    ),
                )
                if (!success) throw AgentModelExecutionException(failure(result, request.config), "", durable)
                previousImageId = lastGeneratedImageId(durable) ?: previousImageId
                val supplement = runController.pollSteeringOrSeal()
                if (supplement == null) {
                    val completion = AppStrings.get(R.string.imagegen_card_completed, "图片生成完成")
                    transcript.put(
                        AgentConversationCodec.assistantHistoryMessage(JSONObject().put("content", completion), emptyList())
                            .put("_eta_message_id", "assistant-${request.runId}-result")
                            .put("_eta_direct_image", true),
                    )
                    val completedTranscript = AgentConversationCodec.transcript(transcript, 0)
                    onTranscript(completedTranscript)
                    onEvent(AgentEvent.RunFinished(round, completion.length))
                    return AgentModelClient.ModelResponse.Text(content = completion, transcript = completedTranscript)
                }
                supplementIndex += 1
                onEvent(AgentEvent.UserSupplementReceived(supplementIndex, supplement.text))
                prompt = supplement.text.ifBlank { "请结合用户补充的图片继续生成。" }
                latestUserImages = supplement.images
                round += 1
            }
        } catch (failure: AgentModelExecutionException) {
            throw failure
        } catch (throwable: Throwable) {
            throw AgentModelExecutionException(throwable, "", AgentConversationCodec.transcript(transcript, 0))
        }
    }

    private fun lastGeneratedImageId(history: List<AgentModelClient.ConversationMessage>): String? {
        val imageCalls = history.asSequence().filter { it.role == "assistant" && it.toolCallsJson.isNotBlank() }
            .flatMap { AgentConversationCodec.parseToolCalls(AgentConversationCodec.toJsonObject(it)).asSequence() }
            .filter { it.name == ImageGenToolCatalog.TOOL_NAME }.map { it.id }.toSet()
        for (message in history.asReversed()) {
            if (message.role != "tool" || message.toolCallId !in imageCalls) continue
            val result = runCatching { JSONObject(message.content) }.getOrNull() ?: continue
            if (!result.optBoolean("ok", false)) continue
            val images = result.optJSONArray("images") ?: continue
            for (index in images.length() - 1 downTo 0) {
                val id = images.optJSONObject(index)?.optString("id").orEmpty()
                if (id.matches(Regex("img_[A-Za-z0-9_-]+"))) return id
            }
        }
        return null
    }

    private fun failure(
        result: AgentModelClient.ToolResult,
        config: AgentModelClient.ModelConfig,
    ): AgentModelFailure {
        val json = runCatching { JSONObject(result.content) }.getOrNull()
        val code = json?.optString("code")?.takeIf { it.isNotBlank() } ?: "IMAGE_GEN_ERROR"
        val httpCode = Regex("^HTTP_(\\d{3})(?:_(.+))?$").matchEntire(code)
        val serverCode = httpCode?.groupValues?.get(2)?.ifEmpty { null } ?: code
        val quota = AgentModelFailure.quotaKind(
            httpCode?.groupValues?.get(1)?.toIntOrNull(),
            JSONObject().put("code", serverCode),
        )
        return AgentModelFailure(
            code = code,
            retryable = false,
            message = json?.optString("message")?.takeIf { it.isNotBlank() }
                ?: AppStrings.get(R.string.imagegen_http_error_generic, "服务返回错误"),
            balanceExhausted = quota == AgentModelFailure.Companion.QuotaKind.Balance,
            keyQuotaExhausted = quota == AgentModelFailure.Companion.QuotaKind.KeyQuota,
            showErrorCode = false,
        ).withoutSecrets(config)
    }
}
