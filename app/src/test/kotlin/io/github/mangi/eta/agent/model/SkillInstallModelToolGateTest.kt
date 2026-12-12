package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.runtime.AgentRunController
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.EndpointKind
import io.github.mangi.eta.agent.model.provider.ProviderCapabilities
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderResponse

class SkillInstallModelToolGateTest {
    @Test
    fun `GitHub skill tools remain discoverable without prompt keyword gating`() {
        listOf(
            "总结这个仓库",
            "列出可安装的 Skills",
            "帮我安装 GitHub 上的 openai-docs Skill",
            "\$skill-installer linear",
            "翻译这句话：install this Skill",
        ).forEach { prompt ->
            val provider = CapturingProvider()
            complete(prompt, provider)
            assertTrue(prompt, "tool_search" in provider.toolNames)
            assertTrue(prompt, "skills_list_curated" in provider.discoveredNames)
            assertTrue(prompt, "skills_inspect_github" in provider.discoveredNames)
            assertTrue(prompt, "skills_install_from_github" in provider.discoveredNames)
        }
    }

    private fun complete(prompt: String, provider: CapturingProvider) {
        AgentModelClient.complete(
            config = AgentModelClient.ModelConfig(
                baseUrl = "https://example.invalid/v1",
                apiKey = "test-key",
                model = "test-model",
                contextWindow = 128_000,
                systemPrompt = "",
                browserTools = false,
            ),
            prompt = prompt,
            toolExecutor = AgentModelClient.ToolExecutor {
                error("不应执行工具")
            },
            provider = provider,
        )
    }

    private class CapturingProvider : AgentProviderClient {
        override val id: String = "capturing"
        override val capabilities = ProviderCapabilities(
            endpoint = EndpointKind.CHAT_COMPLETIONS,
            streamingText = false,
            streamingToolCalls = false,
            imageInput = false,
            toolResultImages = false,
            strictTools = false,
            parallelToolCalls = false,
        )
        var toolNames: Set<String> = emptySet()
        var discoveredNames: Set<String> = emptySet()

        override fun complete(
            request: ProviderRequest,
            runController: AgentRunController,
            onEvent: (ProviderEvent) -> Unit,
        ): ProviderResponse {
            if (toolNames.isEmpty()) {
                toolNames = request.tools.toolNames()
                return ProviderResponse(JSONObject().put("role", "assistant").put("finish_reason", "tool_calls")
                    .put("tool_calls", JSONArray().put(JSONObject().put("id", "find-skills").put("type", "function")
                        .put("function", JSONObject().put("name", "tool_search").put("arguments",
                            """{"names":["skills_list_curated","skills_inspect_github","skills_install_from_github"]}""")))))
            }
            val result = (0 until request.messages.length()).map(request.messages::getJSONObject)
                .first { it.optString("tool_call_id") == "find-skills" }
            val found = JSONObject(result.getString("content")).getJSONArray("tools")
            discoveredNames = (0 until found.length()).mapTo(mutableSetOf()) { found.getJSONObject(it).getString("name") }
            return ProviderResponse(
                JSONObject()
                    .put("role", "assistant")
                    .put("content", "完成")
                    .put("finish_reason", "stop"),
            )
        }

        private fun JSONArray.toolNames(): Set<String> =
            (0 until length()).mapTo(mutableSetOf()) { index ->
                getJSONObject(index).getJSONObject("function").getString("name")
            }
    }
}
