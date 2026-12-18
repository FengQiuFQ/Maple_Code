package io.github.mangi.eta.agent.goal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentTaskPromptsTest {
    private val goal = AgentGoal("g1", "核对 <内容> & 引用", AgentGoalStatus.ACTIVE, 1L, 1L)

    @Test
    fun planOnlyGuidanceDoesNotAdvertiseGoalTools() {
        val planOnly = AgentTaskPrompts.toolGuidance(goalTools = false)
        val all = AgentTaskPrompts.toolGuidance(goalTools = true)
        assertTrue(all.startsWith(planOnly))
        assertTrue(AgentTaskToolCatalog.UPDATE_PLAN in planOnly)
        AgentPlanStepStatus.entries.forEach { assertTrue(it.wireValue in planOnly) }
        AgentTaskToolCatalog.goalNames.forEach { name ->
            assertFalse(name in planOnly)
            assertTrue(name in all)
        }
    }

    @Test
    fun onlyActiveGoalAsksToAdvanceAndVerifyCompletion() {
        AgentGoalStatus.entries.forEach { status ->
            val prompt = AgentTaskPrompts.goalContext(goal.copy(status = status, statusNote = "需要 <文件>"))
            assertTrue("核对 &lt;内容&gt; &amp; 引用" in prompt)
            assertTrue(status.wireValue in prompt)
            assertEquals(status == AgentGoalStatus.ACTIVE, AgentTaskToolCatalog.UPDATE_GOAL in prompt)
            assertEquals(status == AgentGoalStatus.BLOCKED, "需要 &lt;文件&gt;" in prompt)
        }
    }

    @Test
    fun continuationRequiresEvidenceAndKeepsUserScope() {
        val prompt = AgentTaskPrompts.continuation(goal, objectiveChanged = false)
        assertTrue("不是新的授权" in prompt)
        assertTrue("动作结果未知时先核实" in prompt)
        assertTrue("status=complete，summary" in prompt)
        assertTrue("同一阻碍连续三轮" in prompt)
        assertTrue("status=blocked，summary" in prompt)
    }
}
