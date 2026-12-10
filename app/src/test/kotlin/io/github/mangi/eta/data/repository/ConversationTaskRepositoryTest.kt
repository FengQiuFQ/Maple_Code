package io.github.mangi.eta.data.repository

import android.app.Application
import android.content.Context
import io.github.mangi.eta.agent.goal.AgentGoalStatus
import io.github.mangi.eta.agent.goal.AgentTaskCodec
import io.github.mangi.eta.agent.goal.ConversationTaskState
import io.github.mangi.eta.data.lore.AndroidAtomicFileRenameShadow
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], shadows = [AndroidAtomicFileRenameShadow::class])
class ConversationTaskRepositoryTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val conversationIds = mutableListOf<String>()

    @After
    fun tearDown() {
        conversationIds.forEach { ConversationTaskRepository.delete(context, it) }
    }

    @Test
    fun continuationPreferencePersistsWithoutAnActiveGoal() {
        val id = newConversationId()
        val state = ConversationTaskRepository.setMaxContinuations(context, id, 75)

        assertEquals(75, state.maxContinuations)
        assertNull(state.goal)
        assertEquals(state, AgentTaskCodec.decode(stateFile(id).readText()))
        assertEquals(state, ConversationTaskRepository.get(context, id))
    }

    @Test
    fun continuationPreferenceIsLoadedFromDiskForANewConversation() {
        val id = newConversationId()
        val stored = ConversationTaskState(maxContinuations = Int.MAX_VALUE)
        stateFile(id).apply {
            parentFile?.mkdirs()
            writeText(AgentTaskCodec.encode(stored))
        }

        assertEquals(stored, ConversationTaskRepository.get(context, id))
    }

    @Test
    fun goalLifecyclePreservesTheConversationLimit() {
        val id = newConversationId()
        ConversationTaskRepository.setMaxContinuations(context, id, 5)
        val goal = ConversationTaskRepository.startGoal(context, id, "完成测试")
        val configured = ConversationTaskRepository.setMaxContinuations(context, id, 7)
        assertEquals(goal, configured.goal)

        ConversationTaskRepository.pauseGoal(context, id)
        val resumed = ConversationTaskRepository.resumeGoal(context, id)
        assertEquals(7, resumed.maxContinuations)
        assertEquals(AgentGoalStatus.ACTIVE, resumed.goal?.status)
        assertEquals(0, resumed.goal?.turnsSinceActivation)
        ConversationTaskRepository.editGoal(context, id, "完成全部测试")
        assertEquals(7, ConversationTaskRepository.get(context, id).maxContinuations)
        ConversationTaskRepository.clearGoal(context, id)
        assertNull(ConversationTaskRepository.get(context, id).goal)
        assertEquals(7, AgentTaskCodec.decode(stateFile(id).readText()).maxContinuations)

        ConversationTaskRepository.startGoal(context, id, "下一项目标")
        assertEquals(7, ConversationTaskRepository.get(context, id).maxContinuations)
    }

    @Test
    fun invalidLimitsLeaveTheExistingConfigurationAndGoalUntouched() {
        val id = newConversationId()
        ConversationTaskRepository.startGoal(context, id, "保留目标")
        val previous = ConversationTaskRepository.get(context, id)
        val persisted = stateFile(id).readText()

        listOf(0, -1, Int.MIN_VALUE).forEach { invalid ->
            val failure = runCatching { ConversationTaskRepository.setMaxContinuations(context, id, invalid) }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
            assertEquals(previous, ConversationTaskRepository.get(context, id))
            assertEquals(persisted, stateFile(id).readText())
        }
    }

    @Test
    fun continuationPreferencesAreScopedToEachConversation() {
        val first = newConversationId()
        val second = newConversationId()
        ConversationTaskRepository.setMaxContinuations(context, first, 9)
        ConversationTaskRepository.startGoal(context, second, "另一个目标")

        assertEquals(9, ConversationTaskRepository.get(context, first).maxContinuations)
        assertEquals(40, ConversationTaskRepository.get(context, second).maxContinuations)
        assertNotNull(ConversationTaskRepository.get(context, second).goal)
    }

    private fun newConversationId(): String = "goal-rounds-${UUID.randomUUID()}".also(conversationIds::add)

    private fun stateFile(conversationId: String): File {
        val name = MessageDigest.getInstance("SHA-256")
            .digest(conversationId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(context.filesDir, "conversation_tasks/$name.json")
    }
}
