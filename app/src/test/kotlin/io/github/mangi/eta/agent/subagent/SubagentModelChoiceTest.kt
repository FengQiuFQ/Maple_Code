package io.github.mangi.eta.agent.subagent

import io.github.mangi.eta.agent.model.AgentToolDiscovery
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderModel
import io.github.mangi.eta.data.model.SubagentModelChoice
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SubagentModelChoiceTest {
    private val main = OpenAiCompatibleProviderSetting(
        id = "main", name = "Main", baseUrl = "https://provider.invalid", apiKey = "private-key",
        systemPrompt = "private-instructions", models = listOf(Model("main/chat", "chat", "Chat")),
    )
    private val other = main.copy(id = "other", name = "Other", models = listOf(Model("other/chat", "chat", "Chat")))

    @Test fun discoverableOptionsAreUsableChatModelsAndNeverIncludeConnectionSettings() {
        val extra = listOf(
            Model("disabled", "old", "Old", isEnabled = false),
            Model("image", "gpt-image-1", "Image"),
            Model("internal", "codex-auto-review", "Review"),
        )
        val models = RuntimeConfigRepository.availableSubagentModels(listOf(
            main.copy(models = main.models + extra), other, main.copy(id = "off", isEnabled = false),
            main.copy(id = "empty", apiKey = ""), main.copy(id = "incomplete", baseUrl = ""),
            main.copy(id = "signed-out", authMode = ProviderAuthModes.OPENAI_CHATGPT, apiKey = ""),
            main.copy(id = "signed-in", authMode = ProviderAuthModes.OPENAI_CHATGPT, apiKey = ""),
        )) { it.id == "signed-in" }
        assertEquals(listOf("main", "other", "signed-in"), models.map { it.provider.id })
        val page = AgentSubagentToolCatalog.modelPage(models, 0)
        assertFalse(page.toString().contains("private-"))
        assertFalse(page.toString().contains("provider.invalid"))
        val choice = AgentSubagentToolCatalog.modelChoice(page.getJSONArray("models").getJSONObject(1))
        assertEquals(SubagentModelChoice("other", "other/chat"), choice)
        val resolved = RuntimeConfigRepository.resolveSubagentModel(models, "main/chat", choice)
        assertEquals(other, resolved?.provider)
        assertEquals(main.models.single(), RuntimeConfigRepository.resolveSubagentModel(models, "main/chat", null)?.model)
        assertNull(RuntimeConfigRepository.resolveSubagentModel(models, "deleted", null))
        assertThrows(IllegalArgumentException::class.java) {
            RuntimeConfigRepository.resolveSubagentModel(models, "main/chat", SubagentModelChoice("main", "other/chat"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            RuntimeConfigRepository.resolveSubagentModel(models.take(1), "main/chat", choice)
        }
    }

    @Test fun toolDeclaresBothIdsAndDefersTheDirectoryUntilNeeded() {
        val tools = JSONArray()
        AgentSubagentToolCatalog.appendSchemas(tools, emptyList())
        val properties = tools.getJSONObject(0).getJSONObject("function").getJSONObject("parameters").getJSONObject("properties")
        assertTrue(properties.has("provider_id") && properties.has("model_id"))
        assertTrue(AgentToolDiscovery(tools).search("""{"query":"subagent_profile"}""").content.contains("list_models"))
        val models = (0..69).map { ProviderModel(main, Model("id-$it", "model-$it", "Model $it")) }
        val first = AgentSubagentToolCatalog.modelPage(models, 0)
        val offset = first.getInt("next_offset")
        val last = AgentSubagentToolCatalog.modelPage(models, offset)
        assertEquals("id-$offset", last.getJSONArray("models").getJSONObject(0).getString("model_id"))
        assertEquals(70, first.getJSONArray("models").length() + last.getJSONArray("models").length())
        assertFalse(last.has("next_offset"))
    }

    @Test fun choiceIsOptionalPairedAndBoundToTheResumableChildOnly() {
        assertNull(AgentSubagentToolCatalog.modelChoice(JSONObject()))
        val args = JSONObject().put("provider_id", "other")
        assertThrows(IllegalArgumentException::class.java) { AgentSubagentToolCatalog.modelChoice(args) }
        val choice = AgentSubagentToolCatalog.modelChoice(args.put("model_id", "other/chat"))
        val key = "model-binding"
        try {
            val entry = SubagentSessionStore.create(key, SubagentProfile.EXPLORE, choice)
            val sibling = SubagentSessionStore.create(key, SubagentProfile.EXPLORE)
            SubagentSessionStore.complete(key, entry.subagentId, emptyList())
            assertEquals(choice, SubagentSessionStore.get(key, entry.subagentId)?.modelChoice)
            assertNull(sibling.modelChoice)
            assertThrows(IllegalArgumentException::class.java) {
                AgentSubagentToolCatalog.modelChoice(args.put("resume", entry.subagentId))
            }
        } finally {
            SubagentSessionStore.clearConversation(key)
        }
    }
}
