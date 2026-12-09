package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.agent.model.provider.openai.OpenAiChatCompletionsProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineThinkTagParserTest {
    private fun run(vararg deltas: String): Pair<String, String> {
        val parser = InlineThinkTagParser()
        val thinking = StringBuilder()
        val text = StringBuilder()
        (deltas.flatMap { parser.accept(it) } + parser.flush()).forEach { segment ->
            if (segment.thinking) thinking.append(segment.text) else text.append(segment.text)
        }
        return thinking.toString() to text.toString()
    }

    @Test
    fun leadingThinkBlockIsSplitFromTheAnswer() {
        assertEquals("先想一想" to "答案", run("<think>先想一想</think>\n\n答案"))
    }

    @Test
    fun tagsSplitAcrossChunksAreRecognised() {
        assertEquals("推理过程" to "结论", run("  <th", "ink>推理", "过程</th", "ink>", "\n", "结论"))
        assertEquals("abc" to "done", run("<thinking>a", "bc</thi", "nking>done"))
    }

    @Test
    fun aTagAfterTheAnswerStartedStaysAsText() {
        assertEquals("" to "用 <think> 标签包裹", run("用 ", "<think> 标签包裹"))
    }

    @Test
    fun plainAnswersPassThroughUnchanged() {
        assertEquals("" to "Hello <b>world</b>", run("Hello ", "<b>world</b>"))
        assertEquals("" to "<thi", run("<thi"))
    }

    @Test
    fun anUnclosedThinkBlockIsKeptAsThinking() {
        assertEquals("还没想完" to "", run("<think>还没", "想完"))
    }

    @Test
    fun reasoningRequestsAreRecognisedAcrossParameterStyles() {
        val on = listOf(
            JSONObject().put("reasoning_effort", "high"),
            JSONObject().put("reasoning", JSONObject().put("effort", "medium")),
            JSONObject().put("reasoning", JSONObject().put("max_tokens", 2048)),
            JSONObject().put("thinking", JSONObject().put("type", "enabled")),
            JSONObject().put("enable_thinking", true),
            JSONObject().put("chat_template_kwargs", JSONObject().put("enable_thinking", true)),
        )
        val off = listOf(
            JSONObject(),
            JSONObject().put("reasoning_effort", "none"),
            JSONObject().put("reasoning", JSONObject().put("enabled", false).put("effort", "high")),
            JSONObject().put("thinking", JSONObject().put("type", "disabled")),
            JSONObject().put("enable_thinking", false),
        )
        on.forEach { assertTrue(it.toString(), OpenAiChatCompletionsProvider.requestsReasoning(it)) }
        off.forEach { assertFalse(it.toString(), OpenAiChatCompletionsProvider.requestsReasoning(it)) }
    }
}
