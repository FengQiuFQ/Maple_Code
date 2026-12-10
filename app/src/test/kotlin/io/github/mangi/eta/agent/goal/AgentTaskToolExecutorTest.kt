package io.github.mangi.eta.agent.goal

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class InMemoryTaskStore(initial: ConversationTaskState = ConversationTaskState.EMPTY) : ConversationTaskStore {
    var state: ConversationTaskState = initial
        private set
    var writes = 0
        private set

    override fun read(): ConversationTaskState = state

    override fun update(transform: (ConversationTaskState) -> ConversationTaskState): ConversationTaskState {
        val next = transform(state)
        if (next != state) {
            state = next
            writes += 1
        }
        return state
    }
}

class AgentTaskToolExecutorTest {
    private var now = 1_000L

    private fun executor(store: InMemoryTaskStore, goalTools: Boolean = true) =
        AgentTaskToolExecutor(store, goalTools, clock = { now }, newGoalId = { "goal-$now" })

    private fun call(name: String, args: JSONObject) =
        AgentModelClient.ToolCall(id = "call-$name", name = name, argumentsJson = args.toString())

    private fun AgentModelClient.ToolResult.json() = JSONObject(content)

    private fun planArgs(vararg steps: Pair<String, String>) = JSONObject().put(
        "plan",
        JSONArray().also { array ->
            steps.forEach { (text, status) -> array.put(JSONObject().put("step", text).put("status", status)) }
        },
    )

    @Test
    fun updatePlanStoresStepsAndReportsProgress() {
        val store = InMemoryTaskStore()
        val result = executor(store).execute(
            call(
                AgentTaskToolCatalog.UPDATE_PLAN,
                planArgs("读代码" to "completed", "改实现" to "in_progress", "跑测试" to "pending")
                    .put("explanation", "先定位再修改"),
            ),
        ).json()

        assertTrue(result.getBoolean("ok"))
        assertEquals(3, result.getInt("total"))
        assertEquals(1, result.getInt("completed"))
        assertEquals("改实现", result.getString("in_progress"))
        val plan = store.state.plan!!
        assertEquals(listOf("读代码", "改实现", "跑测试"), plan.steps.map { it.text })
        assertEquals("先定位再修改", plan.explanation)
        assertEquals("改实现", plan.currentStep?.text)
        assertEquals(now, plan.updatedAtMs)
    }

    @Test
    fun updatePlanRejectsInvalidInputWithoutWriting() {
        val store = InMemoryTaskStore()
        val tool = executor(store)

        val twoActive = tool.execute(
            call(AgentTaskToolCatalog.UPDATE_PLAN, planArgs("a" to "in_progress", "b" to "in_progress")),
        ).json()
        val badStatus = tool.execute(call(AgentTaskToolCatalog.UPDATE_PLAN, planArgs("a" to "done"))).json()
        val missingPlan = tool.execute(call(AgentTaskToolCatalog.UPDATE_PLAN, JSONObject())).json()
        val malformed = tool.execute(
            AgentModelClient.ToolCall(id = "x", name = AgentTaskToolCatalog.UPDATE_PLAN, argumentsJson = "{not json"),
        ).json()
        val tooMany = tool.execute(
            call(
                AgentTaskToolCatalog.UPDATE_PLAN,
                planArgs(*Array(AgentTaskToolCatalog.MAX_PLAN_STEPS + 1) { "step $it" to "pending" }),
            ),
        ).json()

        listOf(twoActive, badStatus, missingPlan, malformed, tooMany).forEach { result ->
            assertFalse(result.getBoolean("ok"))
            assertEquals("INVALID_ARGUMENTS", result.getString("code"))
        }
        assertEquals(0, store.writes)
    }

    @Test
    fun emptyPlanClearsTheTaskList() {
        val store = InMemoryTaskStore()
        val tool = executor(store)
        tool.execute(call(AgentTaskToolCatalog.UPDATE_PLAN, planArgs("a" to "pending")))

        val result = tool.execute(call(AgentTaskToolCatalog.UPDATE_PLAN, JSONObject().put("plan", JSONArray()))).json()

        assertTrue(result.getBoolean("ok"))
        assertEquals(0, result.getInt("total"))
        assertNull(store.state.plan)
    }

    @Test
    fun createGoalStartsActiveGoalAndRefusesSecondOpenGoal() {
        val store = InMemoryTaskStore()
        val tool = executor(store)

        val created = tool.execute(
            call(AgentTaskToolCatalog.CREATE_GOAL, JSONObject().put("objective", "  让全部测试通过  ")),
        ).json()
        assertTrue(created.getBoolean("ok"))
        val goal = store.state.goal!!
        assertEquals("让全部测试通过", goal.objective)
        assertEquals(AgentGoalStatus.ACTIVE, goal.status)
        assertEquals(1, goal.turnsSinceActivation)

        val second = tool.execute(call(AgentTaskToolCatalog.CREATE_GOAL, JSONObject().put("objective", "别的目标"))).json()
        assertFalse(second.getBoolean("ok"))
        assertEquals("GOAL_EXISTS", second.getString("code"))
        assertEquals("让全部测试通过", store.state.goal?.objective)
    }

    @Test
    fun completedGoalCanBeReplacedByCreateGoal() {
        val store = InMemoryTaskStore(ConversationTaskState(goal = goal(status = AgentGoalStatus.COMPLETE)))

        val result = executor(store).execute(
            call(AgentTaskToolCatalog.CREATE_GOAL, JSONObject().put("objective", "新目标")),
        ).json()

        assertTrue(result.getBoolean("ok"))
        assertEquals("新目标", store.state.goal?.objective)
        assertEquals(AgentGoalStatus.ACTIVE, store.state.goal?.status)
    }

    @Test
    fun creatingAndReplacingGoalsPreservesTheUserContinuationLimit() {
        val store = InMemoryTaskStore(ConversationTaskState(maxContinuations = 2))
        val tool = executor(store)
        val first = tool.execute(call(AgentTaskToolCatalog.CREATE_GOAL, JSONObject().put("objective", "第一个目标"))).json()
        assertTrue(first.getBoolean("ok"))
        assertEquals(2, store.state.maxContinuations)

        store.update { it.copy(goal = it.goal!!.copy(status = AgentGoalStatus.COMPLETE)) }
        val replacement = tool.execute(call(AgentTaskToolCatalog.CREATE_GOAL, JSONObject().put("objective", "下一个目标"))).json()
        assertTrue(replacement.getBoolean("ok"))
        assertEquals(2, store.state.maxContinuations)

        val controller = AgentGoalContinuationController(store)
        controller.onRunStart()
        assertTrue(controller.next(listOf("terminal")) != null)
        assertTrue(controller.next(listOf("terminal")) != null)
        assertNull(controller.next(listOf("terminal")))
    }

    @Test
    fun blockedNeedsThreeGoalTurnsAndASummary() {
        val store = InMemoryTaskStore(ConversationTaskState(goal = goal(turnsSinceActivation = 2)))
        val tool = executor(store)

        val noSummary = tool.execute(call(AgentTaskToolCatalog.UPDATE_GOAL, JSONObject().put("status", "blocked"))).json()
        assertEquals("INVALID_ARGUMENTS", noSummary.getString("code"))

        val early = tool.execute(
            call(AgentTaskToolCatalog.UPDATE_GOAL, JSONObject().put("status", "blocked").put("summary", "需要密钥")),
        ).json()
        assertFalse(early.getBoolean("ok"))
        assertEquals("BLOCKED_TOO_EARLY", early.getString("code"))
        assertEquals(AgentGoalStatus.ACTIVE, store.state.goal?.status)

        store.update { it.copy(goal = it.goal!!.copy(turnsSinceActivation = 3)) }
        val blocked = tool.execute(
            call(AgentTaskToolCatalog.UPDATE_GOAL, JSONObject().put("status", "blocked").put("summary", "需要密钥")),
        ).json()
        assertTrue(blocked.getBoolean("ok"))
        assertEquals(AgentGoalStatus.BLOCKED, store.state.goal?.status)
        assertEquals("需要密钥", store.state.goal?.statusNote)
    }

    @Test
    fun completeRequiresSummaryAndIsFinal() {
        val store = InMemoryTaskStore(ConversationTaskState(goal = goal()))
        val tool = executor(store)

        val noSummary = tool.execute(call(AgentTaskToolCatalog.UPDATE_GOAL, JSONObject().put("status", "complete"))).json()
        assertEquals("INVALID_ARGUMENTS", noSummary.getString("code"))

        val done = tool.execute(
            call(AgentTaskToolCatalog.UPDATE_GOAL, JSONObject().put("status", "complete").put("summary", "测试全部通过")),
        ).json()
        assertTrue(done.getBoolean("ok"))
        assertEquals(AgentGoalStatus.COMPLETE, store.state.goal?.status)
        assertEquals("测试全部通过", store.state.goal?.statusNote)

        val again = tool.execute(call(AgentTaskToolCatalog.UPDATE_GOAL, JSONObject().put("status", "paused"))).json()
        assertEquals("GOAL_ALREADY_COMPLETE", again.getString("code"))
    }

    @Test
    fun updateGoalWithoutGoalAndUnknownStatusFail() {
        val tool = executor(InMemoryTaskStore())

        val none = tool.execute(call(AgentTaskToolCatalog.UPDATE_GOAL, JSONObject().put("status", "paused"))).json()
        val unknown = tool.execute(call(AgentTaskToolCatalog.UPDATE_GOAL, JSONObject().put("status", "active"))).json()

        assertEquals("NO_GOAL", none.getString("code"))
        assertEquals("INVALID_ARGUMENTS", unknown.getString("code"))
    }

    @Test
    fun getGoalReturnsStoredGoalOrNull() {
        val empty = executor(InMemoryTaskStore()).execute(call(AgentTaskToolCatalog.GET_GOAL, JSONObject())).json()
        assertTrue(empty.isNull("goal"))

        val stored = executor(InMemoryTaskStore(ConversationTaskState(goal = goal())))
            .execute(call(AgentTaskToolCatalog.GET_GOAL, JSONObject())).json()
        assertEquals("修复登录", stored.getJSONObject("goal").getString("objective"))
        assertEquals("active", stored.getJSONObject("goal").getString("status"))
    }

    @Test
    fun goalToolsAreUnavailableWhenDisabled() {
        val store = InMemoryTaskStore()
        val tool = executor(store, goalTools = false)

        assertTrue(tool.handles(AgentTaskToolCatalog.UPDATE_PLAN))
        assertFalse(tool.handles(AgentTaskToolCatalog.CREATE_GOAL))
        val result = tool.execute(call(AgentTaskToolCatalog.CREATE_GOAL, JSONObject().put("objective", "x"))).json()
        assertEquals("TOOL_NOT_AVAILABLE", result.getString("code"))
        assertNull(store.state.goal)
    }

    private fun goal(
        status: AgentGoalStatus = AgentGoalStatus.ACTIVE,
        turnsSinceActivation: Int = 1,
    ) = AgentGoal(
        id = "goal-1",
        objective = "修复登录",
        status = status,
        createdAtMs = 1L,
        updatedAtMs = 1L,
        turnsSinceActivation = turnsSinceActivation,
    )
}
