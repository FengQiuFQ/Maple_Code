package io.github.mangi.eta.agent.runtime.archive

import io.github.mangi.eta.agent.imagegen.GeneratedImageActivityPayload
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.data.db.EtaDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DirectImagePersistenceTest {
    private val context = RuntimeEnvironment.getApplication()
    private val payload = GeneratedImageActivityPayload(
        prompt = "一片枫叶",
        model = "gpt-image-fixture",
        backend = "openai_compatible",
        images = listOf(
            GeneratedImageActivityPayload.GeneratedImageItem(
                id = "img_persisted_fixture",
                filePath = "/fixture/generated_images/img_persisted_fixture.png",
                width = 1024,
                height = 1024,
            ),
        ),
    )

    @Before
    fun setUp() {
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
    }

    @After
    fun tearDown() {
        EtaDatabase.closeForTests()
    }

    @Test
    fun completedResultRestoresImageModeAfterDatabaseReopenAndHeaderLoadsFullResultByOwner() {
        val runId = "direct-image-result-${System.nanoTime()}"
        val handoff = AgentRuntimeWire.EntryHandoff(runId, AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE, "conversation-$runId")
        val result = result(runId)
        assertTrue(result.isImageGeneration)
        assertTrue(AgentRuntimeResultStore.add(context, AgentRuntimeWire.CompletedRun(handoff, result, 1L)))
        EtaDatabase.closeForTests()

        val full = AgentRuntimeResultStore.list(context).single().result
        assertEquals(result, full)
        assertTrue(full.isImageGeneration)
        assertTrue(full.transcript.first().directImageGeneration)
        val header = AgentRuntimeResultStore.pendingPage(context).single().result
        assertEquals(runId, header.contextSnapshotRef)
        assertTrue(header.transcript.isEmpty())
        val loaded = AgentRuntimeResultStore.readOwned(context, header.contextSnapshotRef, handoff.payload)!!.result
        assertEquals(result, loaded)
        assertTrue(loaded.isImageGeneration)
        assertFalse(AgentConversationCodec.encodeTranscriptForStorage(loaded.transcript).contains(payload.images.single().filePath))
    }

    @Test
    fun archiveRestoresImageMarkerAndStructuredCardWithoutDatabaseMigration() {
        val runId = "direct-image-archive-${System.nanoTime()}"
        val events = listOf(
            AgentEvent.ToolStarted(
                round = 1,
                toolCallId = "image-call",
                name = "generate_image",
                argsPreview = "生成图片",
                command = payload.copy(images = emptyList()).encode(),
            ),
            AgentEvent.ToolFinished(
                round = 1,
                toolCallId = "image-call",
                name = "generate_image",
                resultSummary = "已生成 1 张图片",
                imageCount = 0,
                imageBytes = 0,
                success = true,
                command = payload.encode(),
            ),
            AgentEvent.RunFinished(round = 1, contentChars = "图片生成完成".length),
        )
        val archived = AgentRunArchiveStore.ArchivedRun(
            handoff = AgentRuntimeWire.EntryHandoff(
                runId,
                "external-image-fixture",
                AgentExternalArchivePayload("一片枫叶", "conversation-$runId", "Image fixture").toJson(),
            ),
            events = events,
            result = result(runId),
            createdAt = 1L,
        )
        AgentRunArchiveStore.add(context, archived)
        EtaDatabase.closeForTests()

        val restored = AgentRunArchiveStore.list(context).single()
        assertEquals(archived, restored)
        assertTrue(restored.result.isImageGeneration)
        assertEquals(payload, GeneratedImageActivityPayload.decode(restored.events.filterIsInstance<AgentEvent.ToolFinished>().single().command))
        assertEquals(listOf("assistant", "tool", "assistant"), restored.result.transcript.map { it.role })
    }

    @Test
    fun oldTextResultsWithoutMarkerRemainTextAfterBothStoresReopen() {
        val runId = "text-result-${System.nanoTime()}"
        val handoff = AgentRuntimeWire.EntryHandoff(runId, "external-text-fixture", "conversation-text")
        val result = AgentRuntimeWire.RunResult(
            runId = runId,
            ok = true,
            content = "普通文本",
            transcript = listOf(AgentModelClient.ConversationMessage("assistant", "普通文本")),
        )
        AgentRuntimeResultStore.add(context, AgentRuntimeWire.CompletedRun(handoff, result, 1L))
        AgentRunArchiveStore.add(context, AgentRunArchiveStore.ArchivedRun(handoff, emptyList(), result, 1L))
        EtaDatabase.closeForTests()

        assertFalse(AgentRuntimeResultStore.list(context).single().result.isImageGeneration)
        assertFalse(AgentRunArchiveStore.list(context).single().result.isImageGeneration)
    }

    private fun result(runId: String): AgentRuntimeWire.RunResult = AgentRuntimeWire.RunResult(
        runId = runId,
        ok = true,
        content = "图片生成完成",
        transcript = listOf(
            AgentModelClient.ConversationMessage(
                role = "assistant",
                toolCallsJson = """[{"id":"image-call","type":"function","function":{"name":"generate_image","arguments":"{\"prompt\":\"一片枫叶\",\"count\":1}"}}]""",
                directImageGeneration = true,
            ),
            AgentModelClient.ConversationMessage(
                role = "tool",
                toolCallId = "image-call",
                content = """{"ok":true,"count":1,"images":[{"id":"img_persisted_fixture","width":1024,"height":1024,"mime_type":"image/png"}]}""",
            ),
            AgentModelClient.ConversationMessage("assistant", "图片生成完成", directImageGeneration = true),
        ),
    )
}
