package io.github.mangi.eta.agent.goal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentTaskCodecTest {
    @Test
    fun goalAndPlanRoundTrip() {
        val state = ConversationTaskState(
            maxContinuations = 120,
            goal = AgentGoal(
                id = "goal-1",
                objective = "让 CI 全绿",
                status = AgentGoalStatus.BLOCKED,
                createdAtMs = 10L,
                updatedAtMs = 20L,
                revision = 3,
                continuationTurns = 7,
                turnsSinceActivation = 4,
                statusNote = "需要签名密钥",
            ),
            plan = AgentTaskPlan(
                steps = listOf(
                    AgentPlanStep("定位失败用例", AgentPlanStepStatus.COMPLETED),
                    AgentPlanStep("修复", AgentPlanStepStatus.IN_PROGRESS),
                    AgentPlanStep("回归", AgentPlanStepStatus.PENDING),
                ),
                explanation = "按失败顺序处理",
                updatedAtMs = 30L,
            ),
        )

        assertEquals(state, AgentTaskCodec.decode(AgentTaskCodec.encode(state)))
    }

    @Test
    fun decodingSkipsUnknownStatusesAndEmptyInput() {
        assertEquals(ConversationTaskState.EMPTY, AgentTaskCodec.decode(null))
        assertEquals(ConversationTaskState.EMPTY, AgentTaskCodec.decode(""))

        val decoded = AgentTaskCodec.decode(
            """
            {"version":1,
             "goal":{"id":"g","objective":"x","status":"archived"},
             "plan":{"steps":[{"step":"a","status":"done"},{"step":"b","status":"pending"},{"step":"","status":"pending"}]}}
            """.trimIndent(),
        )

        assertNull(decoded.goal)
        assertEquals(listOf(AgentPlanStep("b", AgentPlanStepStatus.PENDING)), decoded.plan?.steps)
    }

    @Test
    fun olderGoalWithoutCountersGetsDefaults() {
        val decoded = AgentTaskCodec.decode("""{"goal":{"id":"g","objective":"x","status":"active"}}""")

        val goal = decoded.goal!!
        assertEquals(1, goal.revision)
        assertEquals(0, goal.continuationTurns)
        assertEquals(0, goal.turnsSinceActivation)
        assertEquals("", goal.statusNote)
        assertEquals(40, decoded.maxContinuations)
    }

    @Test
    fun continuationLimitPersistsBeforeAnyGoalExists() {
        val state = ConversationTaskState(maxContinuations = 17)

        assertEquals(state, AgentTaskCodec.decode(AgentTaskCodec.encode(state)))
        assertNull(AgentTaskCodec.decode(AgentTaskCodec.encode(state)).goal)
    }

    @Test
    fun missingOrInvalidContinuationLimitsUseTheExistingDefault() {
        val invalidValues = listOf("0", "-1", "2147483648", "1.5", "null", "true", "\"abc\"", "\"+1\"", "\"\"")
        invalidValues.forEach { value ->
            assertEquals(value, 40, AgentTaskCodec.decode("""{"max_continuations":$value}""").maxContinuations)
        }
        assertEquals(40, AgentTaskCodec.decode("{}").maxContinuations)
    }

    @Test
    fun continuationLimitSupportsItsEntirePositiveIntegerRange() {
        listOf(1, 40, 1_000, Int.MAX_VALUE).forEach { limit ->
            val state = ConversationTaskState(maxContinuations = limit)
            assertEquals(state, AgentTaskCodec.decode(AgentTaskCodec.encode(state)))
        }
    }

    @Test
    fun continuationLimitInputRejectsFractionsSignsAndOverflow() {
        assertEquals(1, parseGoalContinuationLimit("1"))
        assertEquals(42, parseGoalContinuationLimit(" 042 "))
        assertEquals(Int.MAX_VALUE, parseGoalContinuationLimit(Int.MAX_VALUE.toString()))
        listOf("", " ", "0", "-1", "+1", "1.5", "1e2", "1 2", "2147483648", "四十").forEach { value ->
            assertNull(value, parseGoalContinuationLimit(value))
        }
    }
}
