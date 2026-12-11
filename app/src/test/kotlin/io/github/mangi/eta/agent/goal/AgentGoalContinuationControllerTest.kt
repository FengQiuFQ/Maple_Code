package io.github.mangi.eta.agent.goal

import io.github.mangi.eta.agent.model.AgentGoalContinuationStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentGoalContinuationControllerTest {
    private val work = listOf("terminal")
    private val bookkeepingOnly = listOf(AgentTaskToolCatalog.UPDATE_PLAN)

    private fun activeGoal(objective: String = "修复 <登录> & 注册") = AgentGoal(
        id = "goal-1",
        objective = objective,
        status = AgentGoalStatus.ACTIVE,
        createdAtMs = 1L,
        updatedAtMs = 1L,
    )

    @Test
    fun noGoalOrInactiveGoalDoesNotContinue() {
        assertNull(AgentGoalContinuationController(InMemoryTaskStore()).next(work))

        AgentGoalStatus.entries.filter { it != AgentGoalStatus.ACTIVE }.forEach { status ->
            val store = InMemoryTaskStore(ConversationTaskState(goal = activeGoal().copy(status = status)))
            val controller = AgentGoalContinuationController(store)
            controller.onRunStart()
            assertNull(status.name, controller.next(work))
            assertEquals(0, store.state.goal?.turnsSinceActivation)
        }
    }

    @Test
    fun activeGoalContinuesWithEscapedObjectiveAndCountsTurns() {
        val store = InMemoryTaskStore(ConversationTaskState(goal = activeGoal()))
        val controller = AgentGoalContinuationController(store, clock = { 5L })

        val started = controller.onRunStart()
        assertEquals(1, started?.turnsSinceActivation)

        val step = controller.next(work)!!
        assertEquals(1, step.turn)
        assertTrue(step.prompt.contains("修复 &lt;登录&gt; &amp; 注册"))
        assertFalse(step.prompt.contains("<登录>"))
        assertFalse(step.prompt.contains("用户刚修改了会话目标"))
        val goal = store.state.goal!!
        assertEquals(1, goal.continuationTurns)
        assertEquals(2, goal.turnsSinceActivation)

        assertEquals(2, controller.next(work)?.turn)
        assertEquals(2, store.state.goal?.continuationTurns)
    }

    @Test
    fun consecutiveRoundsWithoutRealWorkStopTheRunButKeepTheGoal() {
        val store = InMemoryTaskStore(ConversationTaskState(goal = activeGoal()))
        val controller = AgentGoalContinuationController(store, maxIdleTurns = 3)
        controller.onRunStart()

        assertNotNull(controller.next(emptyList()))
        assertNotNull(controller.next(bookkeepingOnly))
        // 中间有一轮实际工作，空转计数重新开始。
        assertNotNull(controller.next(work))
        assertNotNull(controller.next(emptyList()))
        assertNotNull(controller.next(bookkeepingOnly))
        assertNull(controller.next(listOf(AgentTaskToolCatalog.GET_GOAL)))
        assertEquals(AgentGoalStatus.ACTIVE, store.state.goal?.status)
    }

    @Test
    fun continuationsAreCappedPerRun() {
        val store = InMemoryTaskStore(ConversationTaskState(goal = activeGoal()))
        val controller = AgentGoalContinuationController(store, maxContinuations = 2)
        controller.onRunStart()

        assertNotNull(controller.next(work))
        assertNotNull(controller.next(work))
        assertNull(controller.next(work))
    }

    @Test
    fun defaultConfigurationStillAllowsFortyAutomaticRounds() {
        val store = InMemoryTaskStore(ConversationTaskState(goal = activeGoal()))
        val controller = AgentGoalContinuationController(store)
        controller.onRunStart()

        repeat(40) { assertEquals(it + 1, controller.next(work)?.turn) }
        assertNull(controller.next(work))
        assertEquals(41, store.state.goal?.turnsSinceActivation)
    }

    @Test
    fun customConversationLimitExcludesTheUserTriggeredRound() {
        val store = InMemoryTaskStore(ConversationTaskState(goal = activeGoal(), maxContinuations = 1))
        val controller = AgentGoalContinuationController(store)
        controller.onRunStart()

        assertEquals(1, controller.next(work)?.turn)
        assertNull(controller.next(work))
        assertEquals(2, store.state.goal?.turnsSinceActivation)
        assertEquals(AgentGoalStatus.ACTIVE, store.state.goal?.status)
    }

    @Test
    fun increasingTheLimitDuringARunAppliesOnlyToTheNextRun() {
        val store = InMemoryTaskStore(ConversationTaskState(goal = activeGoal(), maxContinuations = 1))
        val currentRun = AgentGoalContinuationController(store)
        currentRun.onRunStart()
        store.update { it.copy(maxContinuations = 3) }

        assertNotNull(currentRun.next(work))
        assertNull(currentRun.next(work))

        val nextRun = AgentGoalContinuationController(store)
        nextRun.onRunStart()
        repeat(3) { assertNotNull(nextRun.next(work)) }
        assertNull(nextRun.next(work))
    }

    @Test
    fun decreasingTheLimitDoesNotCutShortTheCurrentRun() {
        val store = InMemoryTaskStore(ConversationTaskState(goal = activeGoal(), maxContinuations = 3))
        val controller = AgentGoalContinuationController(store)
        controller.onRunStart()
        store.update { it.copy(maxContinuations = 1) }

        repeat(3) { assertNotNull(controller.next(work)) }
        assertNull(controller.next(work))
    }

    @Test
    fun limitIsFrozenEvenWhenTheGoalIsCreatedAfterRunStart() {
        val store = InMemoryTaskStore(ConversationTaskState(maxContinuations = 1))
        val controller = AgentGoalContinuationController(store)
        assertNull(controller.onRunStart())
        store.update { it.copy(goal = activeGoal(), maxContinuations = 3) }

        assertNotNull(controller.next(work))
        assertNull(controller.next(work))
    }

    @Test
    fun cumulativeCountersSaturateInsteadOfOverflowing() {
        val store = InMemoryTaskStore(
            ConversationTaskState(
                goal = activeGoal().copy(
                    continuationTurns = Int.MAX_VALUE - 1,
                    turnsSinceActivation = Int.MAX_VALUE - 1,
                ),
                maxContinuations = Int.MAX_VALUE,
            ),
        )
        val controller = AgentGoalContinuationController(store)
        controller.onRunStart()
        repeat(2) { assertNotNull(controller.next(work)) }

        assertEquals(Int.MAX_VALUE, store.state.goal?.continuationTurns)
        assertEquals(Int.MAX_VALUE, store.state.goal?.turnsSinceActivation)
    }

    @Test
    fun pauseOrCompletionDuringTheRunStopsAtTheNextCheck() {
        val store = InMemoryTaskStore(ConversationTaskState(goal = activeGoal()))
        val controller = AgentGoalContinuationController(store)
        controller.onRunStart()
        assertNotNull(controller.next(work))

        store.update { it.copy(goal = it.goal!!.copy(status = AgentGoalStatus.PAUSED)) }
        assertNull(controller.next(work))

        store.update { it.copy(goal = it.goal!!.copy(status = AgentGoalStatus.COMPLETE)) }
        assertNull(controller.next(work))
    }

    @Test
    fun editedObjectiveIsAnnouncedOnce() {
        val store = InMemoryTaskStore(ConversationTaskState(goal = activeGoal()))
        val controller = AgentGoalContinuationController(store)
        controller.onRunStart()

        store.update { it.copy(goal = it.goal!!.copy(objective = "只修复登录", revision = 2)) }
        val changed = controller.next(work)!!
        assertTrue(changed.prompt.contains("用户刚修改了会话目标"))
        assertTrue(changed.prompt.contains("只修复登录"))

        val following = controller.next(work)!!
        assertFalse(following.prompt.contains("用户刚修改了会话目标"))
    }

    @Test
    fun goalCreatedDuringTheRunIsNotReportedAsChanged() {
        val store = InMemoryTaskStore()
        val controller = AgentGoalContinuationController(store)
        assertNull(controller.onRunStart())

        store.update { it.copy(goal = activeGoal("写完文档").copy(turnsSinceActivation = 1)) }
        val step = controller.next(listOf(AgentTaskToolCatalog.CREATE_GOAL))!!
        assertFalse(step.prompt.contains("用户刚修改了会话目标"))
        assertEquals(2, store.state.goal?.turnsSinceActivation)
    }

    @Test
    fun continuationMessageIdsAreRecognisable() {
        val id = AgentGoalContinuationStep.messageId("run-abc", 3)
        assertEquals("user-run-abc-goal-3", id)
        assertTrue(AgentGoalContinuationStep.isMessageId(id))
        assertFalse(AgentGoalContinuationStep.isMessageId("user-run-abc"))
        assertFalse(AgentGoalContinuationStep.isMessageId("user-run-abc-supplement-2"))
    }
}
