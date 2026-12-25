package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ModelSource
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.ReasoningEffort
import org.json.JSONObject

/** A live projection for the picker, never a persisted HTTP provider. */
internal object PluginModelCatalog {
    const val AUTH_MODE = "plugin_adapter"
    private const val MODEL_PREFIX = "plugin-model:"

    private data class Adapter(val packageName: String, val version: String, val provider: String) {
        val providerId = "plugin-provider:$provider"
        val modelPrefix = "$MODEL_PREFIX$provider:"

        fun active(entries: List<PluginEntry>): PluginEntry? =
            entries.singleOrNull { it.name == packageName }?.takeIf {
                it.version == version && it.installedFrom == "" && it.enabled && it.generation > 0 &&
                    it.error == null && !it.needsConfig
            }

        fun rows(entry: PluginEntry): Map<String, JSONObject> {
            if (entry.modelRoutes.size > 1024) return emptyMap()
            val rows = entry.modelRoutes.filter { it.opt("provider") == provider }
            return rows.groupBy { it.text("id") }.mapNotNull { (id, matches) ->
                if (id == null || matches.size != 1) return@mapNotNull null
                if (provider == "chatdemo" && id != "chatdemo-flash" && id != "chatdemo-flash-nosearch") {
                    return@mapNotNull null
                }
                id to matches.single()
            }.toMap()
        }
    }

    private val adapters = listOf(
        Adapter("dsh-chatdemo-preset", "0.1.1", "chatdemo"),
        Adapter("dsh-go-tokenworks", "0.4.0", "tokenworks"),
        Adapter("dsh-modelscope-pool", "0.11.1", "modelscope-pool"),
        Adapter("dsh-go-plugin-skymoni", "0.1.1", "skymoni-go"),
        Adapter("dsh-opencode-go", "0.7.0", "dsh-opencode-go"),
        Adapter("dsh-local-ai", "0.2.44", "ollama"),
        Adapter("dsh-go-workbuddy", "1.9.22", "workbuddy"),
        Adapter("dsh-go-workbuddy-optimize", "1.9.26", "workbuddy-optimize"),
        Adapter("dsh-go-workbuddy-zft", "1.9.23", "workbuddy-zft"),
    )

    fun supports(entry: PluginEntry) = entry.installedFrom == "" &&
        adapters.any { it.packageName == entry.name && it.version == entry.version }

    // Even retired adapters must never fall through to the user's default HTTP provider.
    fun isModelId(id: String?): Boolean = id?.startsWith(MODEL_PREFIX) == true

    fun providers(entries: List<PluginEntry>): List<ProviderSetting> = adapters.mapNotNull { adapter ->
        val entry = adapter.active(entries) ?: return@mapNotNull null
        val rows = adapter.rows(entry)
        if (rows.isEmpty()) return@mapNotNull null
        OpenAiCompatibleProviderSetting(
            id = adapter.providerId,
            name = rows.values.first().text("providerName") ?: adapter.provider,
            authMode = AUTH_MODE,
            baseUrl = "",
            apiKey = "",
            createdAt = 0L,
            models = rows.entries.mapIndexed { index, (remoteId, row) ->
                val window = (row.opt("contextWindow") as? Number)?.toString()?.toIntOrNull()?.takeIf { it > 0 }
                val reasoning = row.reasoning()
                Model(
                    id = adapter.modelPrefix + remoteId,
                    modelId = remoteId,
                    displayName = row.text("name") ?: remoteId,
                    sortOrder = index,
                    contextWindow = window,
                    contextWindowOverride = window,
                    reasoning = reasoning != null,
                    reasoningCapabilities = reasoning,
                    source = ModelSource.REMOTE,
                    createdAt = 0L,
                )
            },
        )
    }

    fun route(entries: List<PluginEntry>, providerId: String, model: String): Pair<PluginEntry, String>? {
        val adapter = adapters.singleOrNull { it.providerId == providerId } ?: return null
        val entry = adapter.active(entries) ?: return null
        return if (model in adapter.rows(entry)) entry to adapter.provider else null
    }

    private fun JSONObject.text(key: String): String? = (opt(key) as? String)?.takeIf {
        it.length in 1..256 && it == it.trim() && it.none(Char::isISOControl)
    }

    private fun JSONObject.reasoning(): ModelReasoningCapabilities? {
        val values = optJSONArray("efforts") ?: return null
        if (values.length() > 32) return null
        val efforts = (0 until values.length()).mapNotNull {
            val id = values.opt(it) as? String
            ReasoningEffort.entries.firstOrNull { effort -> effort.wireValue == id }
        }.distinct()
        if (efforts.none { it.enablesReasoning }) return null
        val default = efforts.firstOrNull { it.wireValue == opt("defaultEffort") }
        return ModelReasoningCapabilities(
            supportedEfforts = efforts.filter { it.enablesReasoning },
            defaultEffort = default,
            defaultEnabled = default?.enablesReasoning,
            canDisable = ReasoningEffort.OFF in efforts,
        )
    }
}
