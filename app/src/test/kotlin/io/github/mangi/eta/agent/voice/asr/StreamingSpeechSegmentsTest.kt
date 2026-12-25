package io.github.mangi.eta.agent.voice.asr

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StreamingSpeechSegmentsTest {
    @Test fun qwenOnlyDeliversEachCompletedItemOnceAndKeepsListening() {
        val transcript = QwenTranscript()
        val segments = mutableListOf<String>()
        transcript.accept(qwen("one", "text", "打开"), segments::add)
        assertTrue(segments.isEmpty())
        transcript.accept(qwen("one", "completed", "打开设置"), segments::add)
        transcript.accept(qwen("one", "completed", "打开设置"), segments::add)
        transcript.accept(qwen("one", "text", "迟到的草稿"), segments::add)
        assertEquals("返回", transcript.accept(qwen("two", "text", "返回"), segments::add))
        assertEquals(listOf("打开设置"), segments)
        transcript.accept(qwen("two", "completed", "打开设置"), segments::add)
        assertEquals(listOf("打开设置", "打开设置"), segments)
        assertEquals("打开设置打开设置", transcript.result())
    }

    @Test fun doubaoCumulativeSnapshotsDoNotReplayPreviousUtterances() {
        val transcript = DoubaoTranscript()
        val segments = mutableListOf<String>()
        val first = utterance(0, "打开设置", false)
        transcript.accept(doubao(first), false, segments::add)
        assertTrue(segments.isEmpty())
        first.put("definite", true)
        transcript.accept(doubao(first), false, segments::add)
        val second = utterance(1_000, "返回", false)
        assertEquals("返回", transcript.accept(doubao(first, second), false, segments::add))
        assertEquals(listOf("打开设置"), segments)
        second.put("definite", true)
        transcript.accept(doubao(first, second), false, segments::add)
        transcript.accept(doubao(first, second), true, segments::add)
        assertEquals(listOf("打开设置", "返回"), segments)
    }

    @Test fun doubaoFinalResponseFlushesLastUtteranceAndAllowsRepeatedInstructions() {
        val transcript = DoubaoTranscript()
        val segments = mutableListOf<String>()
        val first = utterance(0, "返回", true)
        val second = utterance(1_000, "返回", false)
        transcript.accept(doubao(first), false, segments::add)
        transcript.accept(doubao(first, second), true, segments::add)
        assertEquals(listOf("返回", "返回"), segments)
    }

    @Test fun doubaoFinalCumulativeTextCanContainANewTailWithoutUtterances() {
        val transcript = DoubaoTranscript()
        val segments = mutableListOf<String>()
        transcript.accept(doubao(utterance(0, "打开设置。", true)), false, segments::add)
        val tail = JSONObject().put("text", "打开设置。返回。")
        assertEquals("返回。", transcript.accept(tail, false, segments::add))
        transcript.accept(tail, true, segments::add)
        transcript.accept(tail, true, segments::add)
        assertEquals(listOf("打开设置。", "返回。"), segments)
    }

    private fun qwen(id: String, type: String, text: String) = JSONObject()
        .put("type", "conversation.item.input_audio_transcription.$type")
        .put("item_id", id).put("text", text).put("transcript", text)

    private fun utterance(start: Int, text: String, definite: Boolean) = JSONObject()
        .put("start_time", start).put("text", text).put("definite", definite)

    private fun doubao(vararg utterances: JSONObject) = JSONObject()
        .put("utterances", JSONArray().apply { utterances.forEach(::put) })
}
