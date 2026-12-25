package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.ChatToolCallHistory
import io.github.mangi.eta.agent.model.provider.openai.ChatReasoningReplay
import io.github.mangi.eta.agent.model.provider.openai.OpenAiRequestMessages
import io.github.mangi.eta.agent.model.provider.openai.OpenAiToolSchema
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.model.ReasoningEffort
import java.util.UUID
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/** The plugin owns its provider credentials. Only project the selected conversation and function schemas. */
internal object PluginProviderClient : AgentProviderClient {
    override val id = "plugin_model"
    override val capabilities = ProviderCapabilities(
        endpoint = EndpointKind.CHAT_COMPLETIONS,
        streamingText = true,
        streamingToolCalls = false,
        imageInput = false,
        toolResultImages = false,
        strictTools = false,
        parallelToolCalls = true,
    )

    override fun complete(
        request: ProviderRequest,
        runController: AgentRunController,
        onEvent: (ProviderEvent) -> Unit,
    ): ProviderResponse {
        runController.throwIfCancelled()
        val params = buildParams(request)
        val stream = Blocks(onEvent)
        onEvent(ProviderEvent.RequestStarted)
        val result = try {
            runBlocking {
                val job = coroutineContext.job
                val binding = runController.register { job.cancel() }
                try {
                    runController.throwIfCancelled()
                    PluginStore.completePluginModel(request.config, params) { chunk ->
                        runController.throwIfCancelled()
                        stream.delta(chunk)
                    }
                } finally {
                    binding.close()
                }
            }
        } finally {
            runController.throwIfCancelled()
        }
        val message = assistant(result.optJSONObject("message") ?: invalid(), params)
        if (message.has("reasoning_content")) {
            ChatReasoningReplay.attach(message, request.config, "reasoning_content", JSONArray(), false)
        }
        stream.finish(message)
        result.optJSONObject("usage")?.let(::usage)?.takeUnless { it.isEmpty }?.let { onEvent(ProviderEvent.Usage(it)) }
        onEvent(ProviderEvent.Completed(message.getString("finish_reason")))
        return ProviderResponse(message)
    }

    internal fun buildParams(request: ProviderRequest): JSONObject {
        if (request.toolResultImages.values.any { it.isNotEmpty() }) unsupported("image_url")
        for (i in 0 until request.messages.length()) {
            val message = request.messages.optJSONObject(i) ?: unsupported("message")
            if (!message.isNull("function_call")) unsupported("function_call")
            val content = message.opt("content")
            if (content is JSONArray) {
                for (j in 0 until content.length()) {
                    val part = content.optJSONObject(j) ?: unsupported("content")
                    if (part.optString("type") !in textTypes || part.opt("text") !is String) {
                        unsupported(if (part.opt("type") == "image_url") "image_url" else "content")
                    }
                }
            } else if (!message.isNull("content") && content !is String) unsupported("content")
        }
        val messages = OpenAiRequestMessages.forChatCompletions(request.messages, request.config)
        for (i in 0 until messages.length()) {
            val source = messages.getJSONObject(i)
            val message = JSONObject(source, arrayOf("role", "tool_call_id", "reasoning_content"))
                .put("content", providerMessageText(source.opt("content")))
            source.optJSONArray("tool_calls")?.let { message.put("tool_calls", functions(it, calls = true)) }
            messages.put(i, message)
        }
        val tools = if (request.purpose.allowsTools) functions(request.tools, calls = false) else JSONArray()
        return JSONObject().put("messages", messages).put("tools", tools).apply {
            OpenAiToolSchema.normalizeChatTools(this)
            val effort = request.config.effectiveReasoningEffort
            if (effort != ReasoningEffort.DEFAULT && request.config.reasoningCapabilities?.selectableEfforts?.contains(effort) == true) {
                put("reasoningEffort", effort.wireValue)
            }
            request.maxOutputTokens?.let { put("maxTokens", it) }
        }
    }

    private fun functions(source: JSONArray, calls: Boolean): JSONArray = JSONArray().apply {
        for (i in 0 until source.length()) {
            val item = source.optJSONObject(i) ?: invalid()
            val function = item.optJSONObject("function") ?: invalid()
            if (item.opt("type") != "function" || (function.opt("name") as? String).isNullOrBlank()) invalid()
            val fields = if (calls) arrayOf("name", "arguments") else arrayOf("name", "description", "parameters")
            val entry = JSONObject().put("type", "function").put("function", JSONObject(function, fields))
            if (calls) {
                if (function.opt("arguments") !is String) invalid()
                entry.put("id", item.opt("id") as? String)
            }
            put(entry)
        }
    }

    private fun assistant(source: JSONObject, params: JSONObject): JSONObject {
        val reason = source.opt("finish_reason") as? String ?: invalid()
        val stop = AssistantStopReason.fromWireValue(reason)
        if (source.opt("role") != "assistant" || stop == AssistantStopReason.UNKNOWN ||
            !source.isNull("function_call")) invalid()
        val content = source.opt("content") as? String ?: if (source.isNull("content")) "" else invalid()
        val message = JSONObject().put("role", "assistant").put("content", content).put("finish_reason", reason)
        if (!source.isNull("reasoning_content")) {
            message.put("reasoning_content", source.opt("reasoning_content") as? String ?: invalid())
        }
        val calls = if (source.isNull("tool_calls")) JSONArray() else source.optJSONArray("tool_calls") ?: invalid()
        if (calls.length() == 0 && stop == AssistantStopReason.TOOL_USE) invalid()
        if (calls.length() > 0) {
            if (stop != AssistantStopReason.TOOL_USE && stop != AssistantStopReason.OUTPUT_LIMIT) invalid()
            if (params.getJSONArray("tools").length() == 0) invalid()
            val ids = ChatToolCallHistory.referencedIds(params.getJSONArray("messages")).toMutableSet()
            val clean = functions(calls, calls = true)
            for (i in 0 until clean.length()) {
                val call = clean.getJSONObject(i)
                val id = call.optString("id")
                if (id.isBlank() || !ids.add(id)) call.put("id", "call_eta_${UUID.randomUUID()}")
                val args = call.getJSONObject("function").getString("arguments")
                if (runCatching { JSONObject(args) }.isFailure) invalid()
            }
            message.put("tool_calls", clean)
        }
        return message
    }

    private class Blocks(val emit: (ProviderEvent) -> Unit) {
        // The bridge joins closed blocks by kind. Use the same grouping for replacement at finish.
        private data class Block(val index: Int, val text: StringBuilder = StringBuilder())
        private val blocks = linkedMapOf<AssistantBlockKind, Block>()

        fun delta(chunk: JSONObject) {
            val kind = when (chunk.opt("kind")) {
                "text" -> AssistantBlockKind.TEXT
                "thinking" -> AssistantBlockKind.THINKING
                else -> invalid()
            }
            val index = chunk.optInt("index", -1)
            if (index < 0 || index == Int.MAX_VALUE) invalid()
            append(kind, chunk.opt("delta") as? String ?: invalid(), index)
        }

        private fun append(kind: AssistantBlockKind, text: String, index: Int) {
            if (text.isEmpty()) return
            val block = blocks.getOrPut(kind) {
                if (blocks.values.any { it.index == index }) invalid()
                emit(ProviderEvent.BlockStart(kind, index))
                Block(index)
            }
            block.text.append(text)
            emit(ProviderEvent.BlockDelta(kind, block.index, text))
        }

        fun finish(message: JSONObject) {
            val final = mapOf(
                AssistantBlockKind.THINKING to message.optString("reasoning_content"),
                AssistantBlockKind.TEXT to message.getString("content"),
            )
            var nextIndex = (blocks.values.maxOfOrNull { it.index } ?: -1) + 1
            for ((kind, value) in final) {
                val block = blocks[kind]
                if (block == null && value.isEmpty()) continue
                val index = block?.index ?: nextIndex++
                val prefix = block?.text?.toString().orEmpty()
                val replace = !value.startsWith(prefix)
                if (!replace) append(kind, value.substring(prefix.length), index)
                emit(ProviderEvent.BlockEnd(kind, index, content = value, replaceContent = replace))
            }
            val calls = message.optJSONArray("tool_calls") ?: return
            for (i in 0 until calls.length()) {
                val call = calls.getJSONObject(i)
                val function = call.getJSONObject("function")
                val index = nextIndex++
                val id = call.getString("id")
                val name = function.getString("name")
                val args = function.getString("arguments")
                val kind = AssistantBlockKind.TOOL_CALL
                emit(ProviderEvent.BlockStart(kind, index, id, name))
                emit(ProviderEvent.BlockDelta(kind, index, args))
                emit(ProviderEvent.BlockEnd(kind, index, id, name, args))
            }
        }
    }

    private fun usage(raw: JSONObject): AgentTokenUsage {
        fun count(key: String): Int? = (raw.opt(key) as? Number)?.toLong()?.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
        val read = count("cacheReadTokens")
        val write = count("cacheWriteTokens")
        // dsh reports uncached input, whereas Chat Completions includes cache reads and writes.
        val input = count("inputTokens")?.let { it.toLong() + (read ?: 0) + (write ?: 0) }
        val output = count("outputTokens")
        val total = if (input != null && output != null) input + output else null
        return AgentTokenUsage(
            contextTokens = total?.takeIf { it <= Int.MAX_VALUE }?.toInt(),
            inputTokens = input?.takeIf { it <= Int.MAX_VALUE }?.toInt(),
            outputTokens = output,
            cachedTokens = read,
            cacheWriteTokens = write,
        )
    }

    private val textTypes = setOf("text", "input_text", "output_text")

    private fun unsupported(type: String): Nothing = throw AgentModelFailure(
        "PLUGIN_MODEL_TEXT_ONLY", false,
        AppStrings.get(R.string.model_err_with_cause, "%1\$s（%2\$s）",
            AppStrings.get(R.string.maple_inference_unsupported, "模型服务不支持此操作。"), type),
    )

    private fun invalid(): Nothing = throw AgentModelFailure(
        "PLUGIN_MODEL_PROTOCOL", false,
        AppStrings.get(R.string.maple_plugin_process_protocol, "插件返回的协议消息无效。"),
    )
}
